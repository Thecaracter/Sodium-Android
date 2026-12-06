package id.sodium.android.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Shows the currently selected service's WebView — and only that one.
 *
 * v0.2.0 Fase 1 (lazy): v0.1.0 composed one `AndroidView` per enabled
 * service, so all 5 WebViews were created (and loaded) at cold start. Now
 * only the current service is composed, so only its WebView is created.
 * A service's WebView is created the first time it is selected and then
 * kept alive by [WebViewManager] across switches — the `AndroidView`
 * leaving the composition only detaches the view from its parent; the
 * `onRelease` below deliberately does *not* destroy it, and the manager
 * re-attaches the same instance when the service is selected again.
 *
 * Nothing is composed until the persisted settings have loaded
 * (`uiState.isReady`): the pre-load placeholder state would otherwise
 * create the wrong (default) service's WebView before the last-used
 * service is known.
 */
@Composable
fun ServiceWebViews(
    uiState: MainUiState,
    viewModel: MainViewModel,
    visible: Boolean,
) {
    // Runs after composition, so the AndroidView factory (which creates and
    // activates the WebView) runs first. Both calls are idempotent.
    LaunchedEffect(visible, uiState.currentServiceId) {
        if (visible) {
            viewModel.resumeActiveWebView()
        } else {
            viewModel.pauseAllWebViews()
        }
    }

    if (!visible || !uiState.isReady) return
    val currentService =
        uiState.enabledServices.find { it.id == uiState.currentServiceId } ?: return
    key(currentService.id) {
        AndroidView(
            factory = { _ -> viewModel.webViewFor(currentService) },
            modifier = Modifier.fillMaxSize(),
            onRelease = {
                // Owned by WebViewManager; kept alive across switches.
                // Pausing is handled by WebViewManager.setActive / pauseAll.
            },
        )
    }
}
