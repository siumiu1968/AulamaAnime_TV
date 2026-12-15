package com.jing.sakura.auth

import com.jing.sakura.room.GUEST_HISTORY
import com.jing.sakura.room.VideoHistoryDao
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class GuestBatch(
    val owner: String,
    val records: List<VideoHistoryEntity>,
    val favorites: List<FavoritePayload>
) {
    val size: Int get() = records.size + favorites.size
}

class GuestLibraryTransfer(
    private val auth: AulamaAuthRepository,
    private val history: VideoHistoryDao,
    private val store: GuestLibraryStore
) {
    internal suspend fun pending(): GuestBatch? = withContext(Dispatchers.IO) {
        val session = auth.session.value ?: return@withContext null
        if (session.account.email.isBlank()) return@withContext null
        val owner = session.historyKey
        val historySince = store.separatedAt(owner, "history")
        val favoritesSince = store.separatedAt(owner, "favorites")
        val batch = GuestBatch(owner,
            history.queryAllHistoryRecords(GUEST_HISTORY).filter { it.updateTime > historySince }.sortedBy { it.updateTime },
            store.favorites.value.filter { CloudTimestamp.parseEpochMs(it.updatedAt) > favoritesSince })
        batch.takeIf { it.size > 0 && auth.session.value.historyKey == owner }
    }

    internal suspend fun keepSeparate(batch: GuestBatch): Boolean = withContext(Dispatchers.IO) {
        auth.session.value.historyKey == batch.owner && store.keepSeparate(batch)
    }

    // Transfer only the versions the viewer confirmed. The server resolves history by
    // client timestamp, so send older episodes first and never replace a newer bookmark.
    internal suspend fun move(batch: GuestBatch, progress: (Int) -> Unit): GuestBatch? =
        withContext(Dispatchers.IO) {
            val session = auth.session.value ?: return@withContext batch
            if (session.historyKey != batch.owner || session.account.email.isBlank()) return@withContext batch
            var moved = 0
            try {
                for (row in batch.records) {
                    currentCoroutineContext().ensureActive()
                    if (!auth.syncPlaybackHistory(row.toImportPayload(), session.account.email, requireReceipt = true)) break
                    if (auth.session.value.historyKey != batch.owner) break
                    history.finishImport(row, batch.owner)
                    progress(++moved)
                }
                if (moved == batch.records.size && batch.favorites.isNotEmpty()) {
                    val existing = auth.existingFavoriteIds(batch.owner)?.toMutableSet()
                    if (existing != null) for (favorite in batch.favorites) {
                        currentCoroutineContext().ensureActive()
                        if (favorite.id !in existing && !auth.saveFavorite(favorite, batch.owner, requireReceipt = true)) break
                        if (auth.session.value.historyKey != batch.owner || !store.removeImported(favorite)) break
                        existing.add(favorite.id)
                        progress(++moved)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A timeout can follow a successful write. Retrying the same timestamp is safe.
            }
            if (moved == batch.size) null else batch.copy(
                records = batch.records.drop(moved),
                favorites = batch.favorites.drop((moved - batch.records.size).coerceAtLeast(0))
            )
        }
}

internal fun VideoHistoryEntity.toImportPayload(): PlaybackHistoryPayload {
    val index = if (episodeIndex >= 0) episodeIndex else (favoriteEpisodeNumber(lastEpisodeName) - 1).coerceAtLeast(0)
    return PlaybackHistoryPayload(
        animeId = animeId, animeTitle = animeName, poster = coverUrl, episodeId = episodeId,
        episodeLabel = lastEpisodeName, episodeIndex = index, episodeCount = maxOf(episodeCount, index + 1),
        currentTimeSeconds = lastPlayTime / 1000.0, durationSeconds = videoDuration / 1000.0,
        completed = videoDuration > 0 && lastPlayTime >= videoDuration - 15_000L,
        sourceTypeId = sourceId, playSessionId = "", updatedAt = CloudTimestamp.formatEpochMs(updateTime)
    )
}
