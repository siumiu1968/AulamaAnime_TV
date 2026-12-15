package com.jing.sakura.compose.theme

import android.os.Build
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.activity.ComponentActivity
import com.jing.sakura.compose.screen.LocalCardOrigin
import com.jing.sakura.compose.screen.CardOrigin
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.jing.sakura.home.TvDisplayDensityPolicy

internal fun ComponentActivity.setAulamaTvContent(content: @Composable () -> Unit) {
    setContent { AulamaTvRoot(content) }
}

/** Same density and theme as the Compose screens, for Compose hosted inside a View screen. */
internal fun ComposeView.setAulamaTvContent(content: @Composable () -> Unit) {
    setContent { AulamaTvRoot(content) }
}

// Android creates a new window for a dialog and supplies the device DPI again.
// Keep the scale measured by the parent TV screen, including on resolution changes.
@Composable
internal fun TvDialog(
    onDismissRequest: () -> Unit,
    dismissOnClickOutside: Boolean = true,
    fillWindow: Boolean = true,
    content: @Composable () -> Unit
) {
    val viewport = LocalDensity.current
    Dialog(onDismissRequest, DialogProperties(
        // Compose's wrap-content path caps height at screenHeightDp, which can
        // exclude hidden system bars. Let the window measure full TV overlays.
        usePlatformDefaultWidth = fillWindow,
        decorFitsSystemWindows = !fillWindow,
        dismissOnClickOutside = dismissOnClickOutside
    )) {
        if (fillWindow) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                if (window != null) {
                    val params = window.attributes
                    if (params.width != MATCH_PARENT || params.height != MATCH_PARENT) {
                        params.width = MATCH_PARENT
                        params.height = MATCH_PARENT
                        if (Build.VERSION.SDK_INT >= 30) params.setFitInsetsTypes(0)
                        window.attributes = params
                    }
                }
            }
        }
        CompositionLocalProvider(LocalDensity provides viewport, content = content)
    }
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
