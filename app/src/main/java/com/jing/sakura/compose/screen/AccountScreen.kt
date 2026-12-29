package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jing.sakura.R
import com.jing.sakura.TvAudio
import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.auth.AulamaAuthRepository
import org.koin.compose.koinInject
import com.jing.sakura.auth.AvatarTier
import com.jing.sakura.auth.GuestModeStorage
import com.jing.sakura.compose.common.AulamaAccountAvatar
import com.jing.sakura.compose.common.displayName
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.player.mac.MacPairingStore
import com.jing.sakura.player.mac.MacPairStatus
import kotlinx.coroutines.delay
import kotlin.math.ceil

private const val ACCOUNT_MANAGE_URL = "https://aulama.org/account/"

internal data class AccountTierStyle(
    val label: String,
    val accent: Color,
    val accentEnd: Color,
    val badgeText: Color,
    val borderColors: List<Color>,
    val glowLeft: Color,
    val glowRight: Color,
    val isSweep: Boolean = false
) {
    fun entryFocusedPill(): PillGradient = PillGradient(
        start = lerp(Color.White, accent, 0.28f),
        end = lerp(Color.White, accentEnd, 0.22f)
    )

    fun borderBrush(alpha: Float = 0.62f): Brush {
        val tinted = borderColors.map { it.copy(alpha = alpha) }
        return if (isSweep) Brush.sweepGradient(tinted) else Brush.linearGradient(tinted)
    }
}

internal fun accountTierStyle(tier: AvatarTier?): AccountTierStyle = when (tier) {
    AvatarTier.PRO -> AccountTierStyle(
        label = "Pro ×1",
        accent = Color(0xFF16D8CD),
        accentEnd = Color(0xFF3986FF),
        badgeText = Color(0xFF9DF7F1),
        borderColors = listOf(Color(0xFF16D8CD), Color(0xFF0899ED), Color(0xFF3986FF)),
        glowLeft = Color(0xFF16D8CD),
        glowRight = Color(0xFF0899ED)
    )
    AvatarTier.PRO_X2 -> AccountTierStyle(
        label = "Pro ×2",
        accent = Color(0xFF43ACFF),
        accentEnd = Color(0xFFA061F6),
        badgeText = Color(0xFFB5D2FF),
        borderColors = listOf(Color(0xFF43ACFF), Color(0xFF566BFF), Color(0xFFA061F6)),
        glowLeft = Color(0xFF43ACFF),
        glowRight = Color(0xFFA061F6)
    )
    AvatarTier.PRO_X5 -> AccountTierStyle(
        label = "Pro ×5",
        accent = Color(0xFF9B6BFF),
        accentEnd = Color(0xFFFF669E),
        badgeText = Color(0xFFF3B8FF),
        borderColors = listOf(Color(0xFF824BFF), Color(0xFFC55BEA), Color(0xFFFF669E)),
        glowLeft = Color(0xFF824BFF),
        glowRight = Color(0xFFFF669E)
    )
    AvatarTier.MAX -> AccountTierStyle(
        label = "Max",
        accent = Color(0xFFFFD866),
        accentEnd = Color(0xFFFF7A38),
        badgeText = Color(0xFFFFE599),
        borderColors = listOf(Color(0xFFFFDF74), Color(0xFFED9F1B), Color(0xFFFF692D)),
        glowLeft = Color(0xFFFFDF74),
        glowRight = Color(0xFFFF692D)
    )
    AvatarTier.SUPER_ADMIN -> AccountTierStyle(
        label = "Super Admin",
        accent = Color(0xFF54B6FF),
        accentEnd = Color(0xFFFF79B0),
        badgeText = Color(0xFFF2F6FF),
        borderColors = listOf(
            Color(0xFF16D7DC), Color(0xFF5495FF), Color(0xFFAA62FF),
            Color(0xFFFC4698), Color(0xFFFF8C4F), Color(0xFFFFC94E), Color(0xFF16D7DC)
        ),
        glowLeft = Color(0xFF16D7DC),
        glowRight = Color(0xFFFC4698),
        isSweep = true
    )
    null -> AccountTierStyle(
        label = "Free",
        accent = Color(0xFF7B93B8),
        accentEnd = Color(0xFF9AAEC9),
        badgeText = Color(0xFFD7E2F2),
        borderColors = listOf(Color(0xFFB4C3D9), Color(0xFF6B7B94)),
        glowLeft = Color(0xFF6888B8),
        glowRight = Color(0xFF53637E)
    )
}

@Composable
private fun accountRoleText(account: AulamaAccount): String {
    val role = account.role.trim().lowercase()
    return when {
        account.avatarTier == AvatarTier.SUPER_ADMIN || role == "super_admin" ->
            words("超級管理員", cn = "超级管理员", en = "Super admin")
        role == "admin" || role == "管理員" ->
            words("管理員", cn = "管理员", en = "Admin")
        account.avatarTier != null ->
            words("訂閱會員", cn = "订阅会员", en = "Subscriber")
        else ->
            words("一般會員", cn = "普通会员", en = "Member")
    }
}

private enum class UnpairStep { CONFIRM, REMOVING, LOCAL_ONLY }

@Composable
internal fun AccountScreen(
    account: AulamaAccount?,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    back: () -> Unit,
    reveal: () -> Float = { 1f }
) {
    val context = LocalContext.current
    val style = remember(account?.avatarTier) { accountTierStyle(account?.avatarTier) }
    val guest = account == null
    var confirmLogout by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val unpairFocus = remember { FocusRequester() }
    val email = account?.email.orEmpty()
    val app = context.applicationContext
    var pin by remember(email) { mutableStateOf(MacPairingStore.bound(app, email)) }
    var status by remember(email, pin) {
        mutableStateOf(if (pin == null) MacPairStatus.UNPAIRED else MacPairStatus.CHECKING)
    }
    var step by remember(email, pin) { mutableStateOf<UnpairStep?>(null) }
    val saved = pin
    if (saved != null) {
        val auth = koinInject<AulamaAuthRepository>()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val session by auth.session.collectAsState()
        LaunchedEffect(email, saved, session?.accessToken, lifecycle, step) {
            if (step == UnpairStep.REMOVING) {
                val removed = android.os.Build.VERSION.SDK_INT >= 34 &&
                    MacPairingStore.verify(app, auth, email, saved, remove = true) == MacPairStatus.UNPAIRED
                if (removed || MacPairingStore.bound(app, email) != saved) {
                    pin = MacPairingStore.bound(app, email)
                    first.requestFocus()
                } else {
                    status = MacPairStatus.UNVERIFIED
                    step = UnpairStep.LOCAL_ONLY
                }
                return@LaunchedEffect
            }
            if (step != null) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                status = MacPairStatus.CHECKING
                while (true) {
                    val checked = if (android.os.Build.VERSION.SDK_INT >= 34)
                        MacPairingStore.verify(app, auth, email, saved) else MacPairStatus.UNVERIFIED
                    pin = MacPairingStore.bound(app, email)
                    if (pin != saved) {
                        first.requestFocus()
                        break
                    }
                    status = checked
                    delay(10_000)
                }
            }
        }
    }
    val trialDaysLeft = remember(guest) {
        if (!guest) null else {
            val remainingMs = GuestModeStorage(context).endsAt - System.currentTimeMillis()
            if (remainingMs <= 0L) 0 else ceil(remainingMs / 86_400_000.0).toInt().coerceAtLeast(1)
        }
    }
    // Staged reveal after the Settings pill has expanded to full screen (reverses on exit).
    fun stage(start: Float, span: Float = 0.52f, slideDp: Float = 16f) = Modifier.graphicsLayer {
        val raw = ((reveal() - start) / span).coerceIn(0f, 1f)
        val p = 1f - (1f - raw) * (1f - raw) * (1f - raw)
        alpha = p
        translationY = (1f - p) * slideDp.dp.toPx()
        val s = 0.975f + 0.025f * p
        scaleX = s
        scaleY = s
    }

    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val leftGlow = Brush.radialGradient(
                    colors = listOf(style.glowLeft.copy(alpha = if (guest) 0.12f else 0.18f), Color.Transparent),
                    center = Offset(size.width * 0.24f, size.height * 0.30f),
                    radius = size.width * 0.44f
                )
                val rightGlow = Brush.radialGradient(
                    colors = listOf(style.glowRight.copy(alpha = if (guest) 0.08f else 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.62f, size.height * 0.24f),
                    radius = size.width * 0.40f
                )
                onDrawBehind {
                    val glow = (reveal() / 0.55f).coerceIn(0f, 1f)
                    if (glow > 0.004f) {
                        drawRect(leftGlow, alpha = glow)
                        drawRect(rightGlow, alpha = glow)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 68.dp)) {
            Column(stage(0f, slideDp = 12f)) {
                PageTitle(words("帳戶", cn = "账号", en = "Account"), 32)
                Spacer(Modifier.height(4.dp))
                Caption("Aulama ID", size = 14, color = Fog.copy(alpha = 0.78f))
            }
            Spacer(Modifier.height(22.dp))
            Row(
                Modifier.fillMaxWidth().height(326.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: identity, status and actions sit directly on the page (no card surface).
                Box(
                    Modifier
                        .weight(1f)
                        .then(stage(0.16f))
                        .fillMaxHeight()
                ) {
                    Column(Modifier.fillMaxHeight().widthIn(max = 470.dp)) {
                        // Identity header
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(80.dp)
                                    .drawBehind {
                                        if (!guest && account?.avatarTier != null) {
                                            drawCircle(
                                                Brush.radialGradient(
                                                    colors = listOf(style.accent.copy(alpha = 0.30f), Color.Transparent),
                                                    radius = size.minDimension * 0.78f
                                                ),
                                                radius = size.minDimension * 0.78f
                                            )
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (account != null) {
                                    AulamaAccountAvatar(
                                        account = account,
                                        modifier = Modifier.size(if (account.avatarTier != null) 74.dp else 70.dp),
                                        ringWidth = 2.6.dp,
                                        initialSize = 26.sp
                                    )
                                } else {
                                    Box(
                                        Modifier
                                            .size(70.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.10f))
                                            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Rounded.Person, null, Modifier.size(34.dp), tint = Color.White.copy(alpha = 0.85f))
                                    }
                                }
                            }
                            Spacer(Modifier.width(20.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        account?.displayName() ?: words("訪客模式", en = "Guest mode"),
                                        Modifier.weight(1f, fill = false),
                                        color = Color.White,
                                        fontSize = 25.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (account != null) TierBadge(style)
                                }
                                if (account != null && account.email.isNotBlank()) {
                                    Text(
                                        account.email,
                                        color = Fog.copy(alpha = 0.85f),
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else if (guest) {
                                    Text(
                                        localizedText(words(
                                            "登入後可跨裝置同步收藏與觀看紀錄",
                                            "登入後可以跨裝置同步收藏同觀看紀錄",
                                            "登录后可跨设备同步收藏与观看记录", en = "Sign in to sync your favorites and watch history across devices."
                                        )),
                                        color = Fog.copy(alpha = 0.80f),
                                        fontSize = 14.sp,
                                        maxLines = 2
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        // Real account status rows
                        Column(
                            Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                        ) {
                            if (account != null) {
                                AccountInfoRow(
                                    label = words("帳號類型", cn = "账号类型", en = "Account type"),
                                    value = accountRoleText(account),
                                    valueColor = if (account.avatarTier != null) style.badgeText else Color.White.copy(alpha = 0.90f)
                                )
                                AccountInfoRow(
                                    label = words("雲端同步", cn = "云端同步", en = "Cloud sync"),
                                    value = words("已開啟", cn = "已开启", en = "On"),
                                    valueColor = Color(0xFF5CE0B5)
                                )
                                AccountInfoRow(
                                    label = "Mac 4K HDR",
                                    value = when (status) {
                                        MacPairStatus.CONNECTED -> words("已配對 · 已連線", cn = "已配对 · 已连接", en = "Paired · Connected")
                                        MacPairStatus.PAIRED -> words("已配對 · 未連線", cn = "已配对 · 未连接", en = "Paired · Offline")
                                        MacPairStatus.CHECKING -> words("正在確認…", "確認緊…", "正在确认…", en = "Checking…")
                                        MacPairStatus.UNVERIFIED -> words("已配對，但無法連線", cn = "已配对，但无法连接", en = "Paired · Unreachable")
                                        MacPairStatus.UNPAIRED -> words("未配對", cn = "未配对", en = "Not paired")
                                    },
                                    valueColor = when (status) {
                                        MacPairStatus.CONNECTED -> Color(0xFF5CE0B5)
                                        MacPairStatus.PAIRED -> Color(0xFF6EC1FF)
                                        MacPairStatus.UNVERIFIED -> Color(0xFFFFD18A)
                                        else -> Fog.copy(alpha = 0.78f)
                                    }
                                )
                            } else {
                                val trialText = when {
                                    trialDaysLeft == null || trialDaysLeft <= 0 -> words("已結束", cn = "已结束", en = "Expired")
                                    else -> words("剩餘 $trialDaysLeft 天", cn = "剩余 $trialDaysLeft 天",
                                        en = if (trialDaysLeft == 1) "1 day left" else "$trialDaysLeft days left")
                                }
                                AccountInfoRow(
                                    label = words("試用期限", cn = "试用期限", en = "Guest trial"),
                                    value = trialText,
                                    valueColor = if ((trialDaysLeft ?: 0) > 0) Color(0xFF6EC1FF) else Color(0xFFFF8585)
                                )
                                AccountInfoRow(
                                    label = words("雲端同步", cn = "云端同步", en = "Cloud sync"),
                                    value = words("僅本機儲存", cn = "仅本地存储", en = "On this TV only"),
                                    valueColor = Fog.copy(alpha = 0.80f)
                                )
                            }
                        }

                        // Action pills
                        CompositionLocalProvider(InPanel provides true) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (account != null) {
                                    Action(
                                        words("返回設定", cn = "返回设置", en = "Back to settings"),
                                        Modifier.weight(1f).focusRequester(first),
                                        Icons.AutoMirrored.Rounded.ArrowBack,
                                        onClick = back
                                    )
                                    if (saved != null) {
                                        Action(
                                            words("解除配對", cn = "解除配对", en = "Unpair"),
                                            Modifier.weight(1f).focusRequester(unpairFocus),
                                            Icons.Rounded.LinkOff
                                        ) {
                                            TvAudio.effect()
                                            confirmLogout = false
                                            step = UnpairStep.CONFIRM
                                        }
                                    }
                                    Action(
                                        if (confirmLogout) words("確認登出", cn = "确认退出登录", en = "Confirm sign out") else words("登出", cn = "退出登录", en = "Sign out"),
                                        Modifier.weight(1f),
                                        Icons.Rounded.Logout,
                                        destructive = true
                                    ) {
                                        if (!confirmLogout) {
                                            TvAudio.effect()
                                            confirmLogout = true
                                        } else {
                                            onLogout()
                                        }
                                    }
                                } else {
                                    Action(
                                        words("登入 Aulama ID", cn = "登录 Aulama ID", en = "Sign in with Aulama ID"),
                                        Modifier.weight(1.25f).focusRequester(first),
                                        Icons.Rounded.Login
                                    ) {
                                        TvAudio.effect(R.raw.tv_login)
                                        onLogin()
                                    }
                                    Action(
                                        words("返回設定", cn = "返回设置", en = "Back to settings"),
                                        Modifier.weight(1f),
                                        Icons.AutoMirrored.Rounded.ArrowBack,
                                        onClick = back
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.width(40.dp))
                // Right: QR sits on the page directly.
                Box(
                    Modifier
                        .width(240.dp)
                        .graphicsLayer { alpha = if (step == null) 1f else 0f }
                        .then(stage(0.32f))
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val scanDesc = words("管理 Aulama ID", cn = "管理 Aulama ID", en = "Manage Aulama ID")
                        ScanCode(ACCOUNT_MANAGE_URL, size = 186, description = "$scanDesc QR Code")
                        Spacer(Modifier.height(18.dp))
                        Heading(scanDesc, 19)
                        Spacer(Modifier.height(6.dp))
                        Caption(
                            words("手機掃碼查看方案與裝置", "手機掃碼睇方案同裝置", "手机扫码查看方案与设备", en = "Scan for plans and devices"),
                            size = 13,
                            color = Fog.copy(alpha = 0.80f)
                        )
                    }
                }
            }
        }
    }
    TakeFocus(first)
    if (saved != null && step != null) {
        val localOnly = step == UnpairStep.LOCAL_ONLY
        val removing = step == UnpairStep.REMOVING
        val cancel = remember { FocusRequester() }
        val close: () -> Unit = {
            if (!removing) {
                step = null
                unpairFocus.requestFocus()
            }
        }
        Panel(if (localOnly) words("只在電視移除？", "只喺電視移除？", "仅在电视上移除？", en = "Remove from this TV only?")
              else words("解除與 Mac 的配對？", "解除同 Mac 嘅配對？", "解除与 Mac 的配对？", en = "Unpair this Mac?"), close, 338.dp) {
            Caption(if (localOnly) words("Mac 未確認解除。電視將停止自動連線，Mac 可能仍保留配對紀錄。",
                "未收到 Mac 確認。電視唔會再自動連線，Mac 可能仲有配對紀錄。", "Mac 未确认解除。电视将停止自动连接，Mac 可能仍保留配对记录。", en = "Your Mac did not confirm. This TV will stop connecting, but the Mac may still list it.")
                else words("電視將停止自動連線。下次使用 Mac 協作需重新配對。",
                    "呢部電視唔會再自動連線。下次用 Mac 協作要重新配對。", "这台电视将停止自动连接。下次使用 Mac 协作时需要重新配对。", en = "This TV will stop connecting automatically. Pair again to use your Mac."),
                Modifier.padding(horizontal = 7.dp, vertical = 4.dp), lines = 3)
            if (removing) {
                Caption(words("正在解除配對…", "解除配對中…", "正在解除配对…", en = "Unpairing…"), Modifier.padding(7.dp))
            } else {
                Action(words("取消", en = "Cancel"), Modifier.fillMaxWidth().focusRequester(cancel), onClick = close)
                Action(if (localOnly) words("只在電視移除", "只喺電視移除", "仅在电视上移除", en = "Remove from TV only")
                       else words("解除配對", cn = "解除配对", en = "Unpair"), Modifier.fillMaxWidth(), destructive = true) {
                    if (localOnly) {
                        if (MacPairingStore.bound(app, email) == saved) MacPairingStore.forget(app, email)
                        pin = MacPairingStore.bound(app, email)
                        first.requestFocus()
                    } else step = UnpairStep.REMOVING
                }
                TakeFocus(cancel, step)
            }
        }
    }
}

@Composable
private fun TierBadge(style: AccountTierStyle) {
    val fillBrush = remember(style) {
        Brush.horizontalGradient(
            listOf(style.glowLeft.copy(alpha = 0.22f), style.glowRight.copy(alpha = 0.16f))
        )
    }
    Box(
        Modifier
            .clip(CircleShape)
            .background(fillBrush)
            .border(1.dp, style.borderBrush(0.68f), CircleShape)
            .padding(horizontal = 11.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            style.label,
            color = style.badgeText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun AccountInfoRow(label: String, value: String, valueColor: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            localizedText(label),
            Modifier.weight(1f),
            color = Fog.copy(alpha = 0.86f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        Text(
            localizedText(value),
            color = valueColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}
