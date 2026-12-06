package id.sodium.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.sodium.android.model.Service
import id.sodium.android.ui.theme.NaAccent
import id.sodium.android.ui.theme.NaBadge
import id.sodium.android.ui.theme.NaBorder
import id.sodium.android.ui.theme.NaChrome
import id.sodium.android.ui.theme.NaMuted
import id.sodium.android.ui.theme.NaPanel
import id.sodium.android.ui.theme.NaRaised
import id.sodium.android.ui.theme.NaText

/** Zoom steps, like desktop's zoom select (50–200%). */
val ZOOM_STEPS = listOf(0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.25f, 1.5f, 2.0f)

fun zoomStep(current: Float, up: Boolean): Float {
    val sorted = ZOOM_STEPS.sorted()
    return if (up) {
        sorted.firstOrNull { it > current + 0.001f } ?: sorted.last()
    } else {
        sorted.lastOrNull { it < current - 0.001f } ?: sorted.first()
    }
}

/**
 * One service tile in the rail / bottom bar — desktop `.svc`:
 * 48px square, radius 14, raised background, brand-colour tile with
 * the service's initials, red unread badge top-right, yellow pin dot
 * top-left, yellow active pill at the leading edge.
 */
@Composable
fun ServiceTile(
    service: Service,
    unreadCount: Int,
    active: Boolean,
    showName: Boolean,
    iconSizePx: Int,
    pillHorizontal: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val size = iconSizePx.dp
    // Badge pop (desktop: scale 1 -> 1.25 -> 1 in 150ms on increase).
    val pop = remember { Animatable(1f) }
    LaunchedEffect(unreadCount) {
        if (unreadCount > 0) {
            pop.snapTo(1f)
            pop.animateTo(1.25f, tween(75))
            pop.animateTo(1f, tween(75))
        }
    }
    Box(
        modifier = Modifier
            .size(if (showName) size + 14.dp else size)
            .alpha(if (service.enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        // Active pill: 4x24 yellow, left edge on the rail, top edge on the bar.
        if (active) {
            Box(
                modifier = Modifier
                    .align(if (pillHorizontal) Alignment.TopCenter else Alignment.CenterStart)
                    .then(
                        if (pillHorizontal) {
                            Modifier.size(width = 24.dp, height = 4.dp)
                        } else {
                            Modifier.size(width = 4.dp, height = 24.dp)
                        },
                    )
                    .clip(RoundedCornerShape(2.dp))
                    .background(NaAccent),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        color = try {
                            Color(("FF" + service.colorHex.removePrefix("#")).toLong(16))
                        } catch (_: Exception) {
                            NaRaised
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = service.name.take(2).trim().ifEmpty { "?" },
                    color = Color.White,
                    fontSize = (size.value * 0.375f).sp,
                    fontWeight = FontWeight.Bold,
                )
                if (service.pinned) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(3.dp)
                            .size(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(NaAccent),
                    )
                }
                if (unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .scale(pop.value)
                            .background(NaBadge, RoundedCornerShape(9.dp))
                            .padding(horizontal = 4.dp)
                            .height(17.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (unreadCount > 999) "999" else unreadCount.toString(),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            if (showName) {
                Text(
                    text = service.name,
                    fontSize = 9.sp,
                    color = if (active) NaText else NaMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(64.dp),
                )
            }
        }
    }
}

/**
 * Desktop topbar, 44px, chrome background, bottom border:
 * reload | active service name | zoom - % + | mute | inbox | downloads
 * | Cek update | version. Every button does something real.
 */
@Composable
fun SodiumTopBar(
    uiState: MainUiState,
    onReload: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomReset: () -> Unit,
    onMuteClick: () -> Unit,
    onInboxClick: () -> Unit,
    onDownloadsClick: () -> Unit,
    onCheckUpdate: () -> Unit,
    versionName: String,
    onAgentClick: () -> Unit = {},
    agentRunning: Boolean = false,
    updateAvailable: Boolean = false,
) {
    val current = uiState.currentService
    val zoomPercent = ((current?.zoom ?: 1f) * 100f).toInt()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NaChrome)
            .border(0.dp, NaBorder)
            // Edge-to-edge: the topbar is the topmost element, so it
            // takes the status-bar inset itself (same fix family as
            // the bottom bar / 3-button nav report 2026-12-06).
            .statusBarsPadding()
            .height(44.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onReload, enabled = current != null, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Default.Refresh, contentDescription = "Muat ulang layanan aktif", tint = NaMuted)
        }
        Text(
            text = current?.name ?: "Sodium",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = NaText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp),
        )
        // Zoom control (- 100% +), like desktop .zoomCtl.
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onZoomOut, enabled = current != null, modifier = Modifier.size(30.dp, 28.dp)) {
                Text("−", color = NaText, fontSize = 14.sp)
            }
            TextButton(onClick = onZoomReset, enabled = current != null, modifier = Modifier.width(54.dp).height(28.dp)) {
                Text("$zoomPercent%", color = NaText, fontSize = 12.sp)
            }
            TextButton(onClick = onZoomIn, enabled = current != null, modifier = Modifier.size(30.dp, 28.dp)) {
                Text("+", color = NaText, fontSize = 14.sp)
            }
        }
        IconButton(onClick = onMuteClick, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Default.NotificationsOff,
                contentDescription = "Mode Senyap",
                tint = if (uiState.isMuted) NaAccent else NaMuted,
            )
        }
        Box {
            IconButton(onClick = onInboxClick, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Inbox, contentDescription = "Notifikasi semua layanan", tint = NaMuted)
            }
            if (uiState.inboxItems.isNotEmpty()) {
                InboxBadge(uiState.inboxItems.size, modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        Box {
            IconButton(onClick = onDownloadsClick, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Download, contentDescription = "Unduhan", tint = NaMuted)
            }
            if (uiState.downloadBadgeCount > 0) {
                InboxBadge(uiState.downloadBadgeCount, modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        // AI Agent (desktop: lightning button in the topbar). The
        // parity batch missed this button — it opens the agent panel.
        IconButton(onClick = onAgentClick, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Default.Bolt,
                contentDescription = "Sodium AI Agent",
                tint = if (agentRunning) NaAccent else NaMuted,
            )
        }
        Box {
            TextButton(onClick = onCheckUpdate, modifier = Modifier.height(30.dp)) {
                Text("Cek update", color = if (updateAvailable) NaAccent else NaMuted, fontSize = 12.sp)
            }
            if (updateAvailable) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(8.dp)
                        .background(NaBadge, RoundedCornerShape(4.dp)),
                )
            }
        }
        Text(text = versionName, fontSize = 12.sp, color = NaMuted)
    }
}

@Composable
fun InboxBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(NaBadge, RoundedCornerShape(9.dp))
            .padding(horizontal = 4.dp)
            .height(17.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Desktop welcome screen: yellow Na tile, "Sodium", tagline, 3 feature
 * cards (Ringan / Banyak akun / Notifikasi) with desktop's exact copy,
 * and a hint. Shown when no service is selected (first run).
 */
@Composable
fun WelcomeScreen(onAddService: (Service) -> Unit, onSkip: () -> Unit = {}) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(id.sodium.android.ui.theme.NaBg)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(NaAccent),
            contentAlignment = Alignment.Center,
        ) {
            Text("Na", color = id.sodium.android.ui.theme.NaOnAccent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.height(16.dp))
        Text("Sodium", color = NaText, fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text(
            "Semua layanan chat dan sosial Anda dalam satu jendela yang ringan.",
            color = NaMuted,
            fontSize = 16.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
        Spacer(Modifier.height(26.dp))
        FeatureCard(
            title = "Ringan",
            body = "Hanya layanan yang sedang dibuka yang berjalan. Layanan lain mati sepenuhnya, sehingga pemakaian RAM tetap rendah.",
        )
        Spacer(Modifier.height(12.dp))
        FeatureCard(
            title = "Banyak akun",
            body = "Tambahkan layanan yang sama berkali-kali untuk akun yang berbeda, masing-masing dengan sesi masuknya sendiri.",
        )
        Spacer(Modifier.height(12.dp))
        FeatureCard(
            title = "Notifikasi",
            body = "Pesan masuk tampil sebagai notifikasi dari layanannya sendiri, sama seperti saat dibuka di browser.",
        )
        Spacer(Modifier.height(22.dp))
        Text(
            "Pilih layanan di bawah untuk memulai · Ketuk + untuk menambah layanan",
            color = NaMuted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(16.dp))
        var showPicker by remember { mutableStateOf(false) }
        TextButton(onClick = { showPicker = true }) {
            Text("Pilih layanan", color = NaAccent, fontWeight = FontWeight.Bold)
        }
        if (showPicker) {
            AddServiceDialog(
                onDismiss = { showPicker = false },
                onAdd = { service ->
                    showPicker = false
                    onAddService(service)
                },
                onSkip = onSkip,
            )
        }
    }
}

@Composable
private fun FeatureCard(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NaPanel)
            .border(1.dp, NaBorder, RoundedCornerShape(14.dp))
            .padding(18.dp),
    ) {
        Text(title, color = NaText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = NaMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
