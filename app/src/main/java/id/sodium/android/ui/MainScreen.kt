package id.sodium.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController

@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onRequestNotificationPermission: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

    LaunchedEffect(
        uiState.notificationsEnabled,
        uiState.hasNotificationPermission,
        uiState.notificationPermissionAsked,
    ) {
        if (
            uiState.notificationsEnabled &&
            !uiState.hasNotificationPermission &&
            !uiState.notificationPermissionAsked
        ) {
            viewModel.markNotificationPermissionAsked()
            onRequestNotificationPermission()
        }
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            for (service in uiState.enabledServices) {
                val unreadCount = uiState.unread[service.id] ?: 0
                item(
                    selected = currentRoute == "home" && uiState.currentServiceId == service.id,
                    onClick = {
                        viewModel.selectService(service.id)
                        if (currentRoute != "home") {
                            navController.navigate("home") {
                                popUpTo("home") { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    },
                    icon = { ServiceAvatar(service, unreadCount) },
                    label = { Text(service.name) },
                    badge = if (unreadCount > 0) {
                        {
                            Badge {
                                Text(if (unreadCount > 99) "99+" else unreadCount.toString())
                            }
                        }
                    } else {
                        null
                    },
                )
            }
            item(
                selected = currentRoute == "settings",
                onClick = {
                    navController.navigate("settings") {
                        launchSingleTop = true
                    }
                },
                icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                label = { Text("Settings") },
            )
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            ServiceWebViews(
                uiState = uiState,
                viewModel = viewModel,
                visible = currentRoute == "home" || currentRoute == null,
            )
            NavHost(navController = navController, startDestination = "home") {
                composable("home") {
                    Box(Modifier.fillMaxSize())
                }
                composable("settings") {
                    SettingsScreen(
                        uiState = uiState,
                        onBack = { navController.popBackStack() },
                        onToggleService = viewModel::toggleService,
                        onNotificationsEnabledChange = viewModel::setNotificationsEnabled,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ServiceAvatar(service: id.sodium.android.model.Service, unreadCount: Int) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .background(
                color = Color(("FF" + service.colorHex.removePrefix("#")).toLong(16)),
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = service.name.first().toString(),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
