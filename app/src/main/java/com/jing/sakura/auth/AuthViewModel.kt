package com.jing.sakura.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

internal data class GuestImportPrompt(
    val historyCount: Int,
    val favoriteCount: Int,
    val progress: Int? = null,
    val interrupted: Boolean = false
)

class AuthViewModel(
    private val repository: AulamaAuthRepository,
    private val guestModeStorage: GuestModeStorage,
    private val transfer: GuestLibraryTransfer
) : ViewModel() {
    private val _state = MutableStateFlow<AuthUiState>(AuthUiState.Checking)
    val state: StateFlow<AuthUiState> = _state
    private var loginJob: Job? = null
    private var returnToGuestAfterLogin = false
    private var batch: GuestBatch? = null
    private val _guestPrompt = MutableStateFlow<GuestImportPrompt?>(null)
    internal val guestPrompt: StateFlow<GuestImportPrompt?> = _guestPrompt
    private var importing: Job? = null

    private fun showBatch(value: GuestBatch?, interrupted: Boolean = false) {
        batch = value
        _guestPrompt.value = value?.let {
            GuestImportPrompt(it.records.size, it.favorites.size, interrupted = interrupted)
        }
    }

    private suspend fun signedIn(account: AulamaAccount) {
        val session = repository.session.value ?: return
        val pending = try { transfer.pending() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        if (repository.session.value.historyKey != session.historyKey) return
        showBatch(pending)
        _state.value = AuthUiState.Authenticated(account)
    }

    internal fun decideGuestImport(move: Boolean, refresh: () -> Unit) {
        val pending = batch ?: return
        if (importing?.isActive == true || pending.owner != repository.session.value.historyKey) return
        importing = viewModelScope.launch {
            if (move) _guestPrompt.update { it?.copy(progress = 0) }
            val remaining = if (move) transfer.move(pending) { done ->
                _guestPrompt.update { it?.copy(progress = done) }
            } else if (transfer.keepSeparate(pending)) null else pending
            if (pending.owner == repository.session.value.historyKey) {
                showBatch(remaining, interrupted = remaining != null)
                if (move) refresh()
            }
        }
    }

    internal fun pauseImport(refresh: () -> Unit) {
        val job = importing ?: return
        if (_guestPrompt.value?.progress == null || !job.isActive) return
        job.cancel()
        importing = viewModelScope.launch {
            job.join()
            val pending = transfer.pending()
            if (repository.session.value != null) {
                showBatch(pending, interrupted = true)
                refresh()
            }
        }
    }

    init {
        viewModelScope.launch {
            repository.session.drop(1).collect { session ->
                if (session == null && _state.value is AuthUiState.Authenticated) {
                    importing?.cancel()
                    showBatch(null)
                    _state.value = AuthUiState.Welcome
                }
            }
        }
        bootstrap()
    }

    fun startLogin() {
        returnToGuestAfterLogin = _state.value is AuthUiState.Guest || guestModeStorage.isEnabled()
        beginLogin()
    }

    fun retryLogin() {
        beginLogin()
    }

    fun cancelLogin() {
        loginJob?.cancel()
        loginJob = null
        _state.value = if (returnToGuestAfterLogin && guestModeStorage.isEnabled()) {
            AuthUiState.Guest
        } else {
            AuthUiState.Welcome
        }
    }

    fun continueAsGuest() {
        if (!guestModeStorage.eligible()) { _state.value = AuthUiState.Welcome; return }
        loginJob?.cancel()
        loginJob = null
        returnToGuestAfterLogin = false
        guestModeStorage.setEnabled(true)
        com.jing.sakura.TvSession.checkTrial()
        _state.value = AuthUiState.Guest
    }

    fun logout() {
        importing?.cancel()
        showBatch(null)
        loginJob?.cancel()
        guestModeStorage.setEnabled(false)
        returnToGuestAfterLogin = false
        // The session observer opens Welcome as soon as the local logout is durable.
        // A delayed server response must never replace a newer login or guest mode.
        viewModelScope.launch { repository.logout() }
    }

    private fun bootstrap() {
        loginJob = viewModelScope.launch {
            val startedAtMs = System.currentTimeMillis()
            val session = repository.session.value
            if (session == null || session.isExpired()) {
                withContext(Dispatchers.IO) { repository.clearSession() }
                showEntryAfterBrandMoment(startedAtMs)
                return@launch
            }
            when (val validation = repository.validateAccount(session)) {
                is AccountValidationResult.Valid -> {
                    guestModeStorage.setEnabled(false)
                    signedIn(validation.account)
                }
                AccountValidationResult.Unauthorized -> {
                    withContext(Dispatchers.IO) { repository.clearSession() }
                    showEntryAfterBrandMoment(startedAtMs)
                }
                AccountValidationResult.RegionBlocked -> {
                    guestModeStorage.setEnabled(false)
                    _state.value = AuthUiState.Authenticated(session.account)
                }
                AccountValidationResult.Unavailable -> {
                    guestModeStorage.setEnabled(false)
                    _state.value = AuthUiState.Authenticated(session.account)
                }
            }
        }
    }

    private suspend fun showEntryAfterBrandMoment(startedAtMs: Long) {
        val remainingMs = AuthEntryPolicy.remainingBrandDisplayMs(
            startedAtMs = startedAtMs,
            nowMs = System.currentTimeMillis()
        )
        if (remainingMs > 0L) delay(remainingMs)
        _state.value = if (guestModeStorage.isEnabled()) {
            AuthUiState.Guest
        } else {
            AuthUiState.Welcome
        }
    }

    private fun beginLogin() {
        loginJob?.cancel()
        loginJob = viewModelScope.launch { requestAndPoll() }
    }

    fun resumeAfterRegionAccess() {
        when (_state.value) {
            is AuthUiState.Error,
            AuthUiState.RequestingCode -> beginLogin()
            else -> Unit
        }
    }

    private suspend fun requestAndPoll() {
        _state.value = AuthUiState.RequestingCode
        com.jing.sakura.TvSession.awaitActive()
        when (val request = repository.requestDeviceCode()) {
            is DeviceCodeRequestResult.Ready -> poll(request.code)
            is DeviceCodeRequestResult.RateLimited -> {
                for (remaining in request.retryAfterSeconds downTo 1L) {
                    _state.value = AuthUiState.RateLimited(null, 0, remaining)
                    delay(1000L)
                }
                requestAndPoll()
            }
            is DeviceCodeRequestResult.Failed -> {
                _state.value = AuthUiState.Error(request.message)
            }
        }
    }

    private suspend fun poll(code: DeviceCode) {
        var nextPollAt = System.currentTimeMillis() + code.intervalSeconds * 1000L
        var pending = false
        while (true) {
            com.jing.sakura.TvSession.awaitActive()
            val now = System.currentTimeMillis()
            val remaining = code.remainingSeconds(now)
            if (remaining == 0L) {
                _state.value = AuthUiState.Expired(code)
                return
            }
            if (now < nextPollAt) {
                if (_state.value !is AuthUiState.RateLimited) {
                    _state.value = AuthUiState.Waiting(code, remaining, pending)
                } else {
                    val current = _state.value as AuthUiState.RateLimited
                    _state.value = current.copy(
                        remainingSeconds = remaining,
                        retryAfterSeconds = ((nextPollAt - now + 999L) / 1000L).coerceAtLeast(1L)
                    )
                }
                delay(minOf(1000L, nextPollAt - now))
                continue
            }

            when (val result = repository.pollToken(code.deviceCode, now)) {
                DeviceTokenPollResult.Pending -> {
                    pending = true
                    nextPollAt = now + code.intervalSeconds * 1000L
                    _state.value = AuthUiState.Waiting(code, remaining, pending = true)
                }
                DeviceTokenPollResult.Expired -> {
                    _state.value = AuthUiState.Expired(code)
                    return
                }
                is DeviceTokenPollResult.RateLimited -> {
                    nextPollAt = now + result.retryAfterSeconds * 1000L
                    _state.value = AuthUiState.RateLimited(code, remaining, result.retryAfterSeconds)
                }
                is DeviceTokenPollResult.Authorized -> {
                    withContext(Dispatchers.IO) { repository.authorize(result, now) }
                    guestModeStorage.setEnabled(false)
                    returnToGuestAfterLogin = false
                    signedIn(result.account)
                    return
                }
                is DeviceTokenPollResult.Failed -> {
                    _state.value = AuthUiState.Error(result.message)
                    return
                }
            }
        }
    }

    override fun onCleared() {
        loginJob?.cancel(CancellationException("AuthViewModel cleared"))
        super.onCleared()
    }
}
