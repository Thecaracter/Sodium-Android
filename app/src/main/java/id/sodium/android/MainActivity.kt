package id.sodium.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import id.sodium.android.ui.MainScreen
import id.sodium.android.ui.MainViewModel
import id.sodium.android.ui.theme.SodiumTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            viewModel.refreshPermission()
            viewModel.markNotificationPermissionAsked()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            SodiumTheme {
                MainScreen(
                    viewModel = viewModel,
                    onRequestNotificationPermission = { requestNotificationPermission() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        // v0.2.0 Fase 1: freeze all WebViews while the activity is not
        // visible (e.g. user opened an external link). Resumed in onResume.
        viewModel.pauseAllWebViews()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermission()
        viewModel.resumeActiveWebView()
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra("service_id")?.let { serviceId ->
            viewModel.selectService(serviceId)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
