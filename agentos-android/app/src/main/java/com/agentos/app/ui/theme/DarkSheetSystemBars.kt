package com.agentos.app.ui.theme

import android.os.Build
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * Call inside a ModalBottomSheet's content. The sheet opens its own window, which takes the
 * platform's default system bars rather than the app's: on a light-mode phone, the navigation bar
 * turned light grey under every sheet (F34, 2026-12-04). This finds that window and sets its
 * bars dark, the same as MainActivity's.
 */
@Composable
fun DarkSheetSystemBars() {
    val view = LocalView.current
    SideEffect {
        var v: Any? = view
        var window: android.view.Window? = null
        while (v != null && window == null) {
            window = (v as? DialogWindowProvider)?.window
            v = (v as? View)?.parent
        }
        window ?: return@SideEffect
        @Suppress("DEPRECATION")
        window.navigationBarColor = AgentColors.Surface.toArgb()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
    }
}
