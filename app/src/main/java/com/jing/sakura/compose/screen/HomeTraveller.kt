package com.jing.sakura.compose.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import com.jing.sakura.R
import kotlinx.coroutines.delay
import kotlin.math.pow

internal const val FEATURED_IDLE_MS = 180_000L

@Stable
internal class HomeVisit(val moving: Boolean) {
    val entrance = Animatable(if (moving) 0f else SetupFilm.Push.durationMs.toFloat())
    val exit = Animatable(0f)
    var leaving by mutableStateOf(false)
        private set
    var take = 0
        private set
    @Volatile private var renderedTake = -1

    fun pose(film: SetupFilm, frame: Int) {
        renderedTake = film.exitTake(frame)
    }

    // Match the pose that made it to screen, even if decoding fell behind the clock.
    fun leave() {
        val rendered = renderedTake
        take = if (rendered >= 0) rendered else
            SetupFilm.Push.exitTake((entrance.value * SetupFilm.Push.fps / 1000).toInt())
        leaving = true
    }

    // Palms meet the copy at frame 16 and stop pushing at 32 in the 24 fps film.
    private val contact get() = smooth(entrance.value, 667, 667)
    val push get() = contact * (1f - smooth(exit.value, 0, 290))
    val compact by derivedStateOf { push > .32f }

    // Screen coordinates of the leading palm, just ahead of the cuff. Keep both
    // outgoing and incoming captions clear until their narrower layout settles.
    val guiding by derivedStateOf { !leaving && entrance.value < 1_180f }
    val palmEdge get() = 470f - 22f * smooth(entrance.value, 0, 420) - 126f * contact
    val copyShift get() = -12f * push

    // The baked footsteps compensate for 30 cm of travel on entry and 2.18 m on exit.
    // Keep the body moving left even after the type starts returning to the right.
    val centre get() = 462f + 87f * (1f - contact) - 634f * progress(exit.value, 61, 1099).pow(1.36f)
    val opacity get() = smooth(entrance.value, 95, 235) * (1f - .64f * smooth(exit.value, 180, 325))
}

@Composable
internal fun rememberHomeVisit(focused: Boolean, interaction: Int): HomeVisit? {
    val moving = motion() > 0
    var visit by remember { mutableStateOf<HomeVisit?>(null) }
    // Only real input and focus changes restart this timer. Carousel changes do not.
    var idle by remember(focused, interaction) { mutableStateOf(false) }
    LaunchedEffect(focused, interaction) {
        if (focused) {
            delay(FEATURED_IDLE_MS)
            idle = true
        }
    }
    LaunchedEffect(idle, moving) {
        if (idle) {
            val next = HomeVisit(moving)
            visit = next
            if (moving) {
                val ms = SetupFilm.Push.durationMs
                next.entrance.animateTo(ms.toFloat(), tween(ms, easing = LinearEasing))
            }
        } else {
            val current = visit ?: return@LaunchedEffect
            if (moving && current.moving) {
                current.leave()
                val ms = SetupFilm.RunOff.durationMs
                current.exit.animateTo(ms.toFloat(), tween(ms, easing = LinearEasing))
            }
            visit = null
        }
    }
    return visit
}

@Composable
internal fun HomeTraveller(visit: HomeVisit) {
    val leaving = visit.leaving
    SceneFilm(
        if (leaving) SetupFilm.RunOff else SetupFilm.Push,
        still = if (leaving) null else R.raw.tv_play_rest,
        time = { if (leaving) visit.exit.value else visit.entrance.value },
        height = .966f, top = .043f, moving = visit.moving,
        idle = if (leaving) null else SetupFilm.Paws, take = visit.take,
        onFrame = if (leaving) null else visit::pose,
        centre = { visit.centre }, opacity = { visit.opacity }
    )
}
