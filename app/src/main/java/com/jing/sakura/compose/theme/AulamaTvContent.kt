package com.jing.sakura.compose.theme

import androidx.activity.ComponentActivity
import com.jing.sakura.compose.screen.LocalCardOrigin
import com.jing.sakura.compose.screen.CardOrigin
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.jing.sakura.home.TvDisplayDensityPolicy

internal fun ComponentActivity.setAulamaTvContent(content: @Composable () -> Unit) {
    setContent { AulamaTvRoot(content) }
}

/** Same density and theme as the Compose screens, for Compose hosted inside a View screen. */
internal fun ComposeView.setAulamaTvContent(content: @Composable () -> Unit) {
    setContent { AulamaTvRoot(content) }
}

@Composable
internal fun AulamaTvRoot(content: @Composable () -> Unit) {
    // A 4K panel can host a 720p/1080p app surface. Follow the measured window,
    // including resolution changes after startup, without changing the video surface.
    BoxWithConstraints(propagateMinConstraints = true) {
        val system = LocalDensity.current
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val density = remember(system, width, height) {
            Density(
                TvDisplayDensityPolicy.effectiveDensity(system.density, width, height),
                TvDisplayDensityPolicy.fontScale(system.fontScale)
            )
        }
        CompositionLocalProvider(LocalDensity provides density, LocalCardOrigin provides remember { CardOrigin() }) {
            SakuraTheme(content = content)
        }
    }
}
