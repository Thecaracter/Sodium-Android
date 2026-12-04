package id.sodium.android.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun ServiceWebViews(
    uiState: MainUiState,
    viewModel: MainViewModel,
    visible: Boolean,
) {
    for (service in uiState.enabledServices) {
        key(service.id) {
            AndroidView(
                factory = { _ -> viewModel.webViewFor(service) },
                modifier = if (visible && uiState.currentServiceId == service.id) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.size(0.dp)
                },
            )
        }
    }
}
