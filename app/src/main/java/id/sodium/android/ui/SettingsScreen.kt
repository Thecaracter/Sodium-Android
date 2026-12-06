package id.sodium.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.sodium.android.BuildConfig
import id.sodium.android.model.MuteLogic
import id.sodium.android.model.Service
import id.sodium.android.ui.theme.NaAccent
import id.sodium.android.ui.theme.NaAccentDim
import id.sodium.android.ui.theme.NaBg
import id.sodium.android.ui.theme.NaBorderStrong
import id.sodium.android.ui.theme.NaChrome
import id.sodium.android.ui.theme.NaDangerBg
import id.sodium.android.ui.theme.NaDangerText
import id.sodium.android.ui.theme.NaMuted
import id.sodium.android.ui.theme.NaOnAccent
import id.sodium.android.ui.theme.NaPanel
import id.sodium.android.ui.theme.NaRaised
import id.sodium.android.ui.theme.NaText

/**
 * Settings in Sodium panel style (desktop sections: Layanan, Umum,
 * Keamanan, Tampilan, Data & Tentang). Primary button = yellow with
 * dark text, ghost = raised, danger = red tint.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: MainUiState,
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
) {
    val context = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var editService by remember { mutableStateOf<Service?>(null) }
    var deleteConfirmId by remember { mutableStateOf<String?>(null) }
    var showPinSetup by remember { mutableStateOf(false) }
    var showMute by remember { mutableStateOf(false) }
    var clearAllConfirming by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pengaturan", color = NaText, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali", tint = NaMuted)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = NaChrome),
            )
        },
        containerColor = NaBg,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SectionTitle("Layanan") }
            item {
                Button(
                    onClick = { showAdd = true },
                    colors = ButtonDefaults.buttonColors(containerColor = NaAccent, contentColor = NaOnAccent),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Tambah layanan", fontWeight = FontWeight.Bold) }
            }
            items(uiState.services) { service ->
                ManageRow(
                    service = service,
                    enabled = service.enabled,
                    onToggleEnabled = { viewModel.toggleService(service.id, it) },
                    onTogglePin = { viewModel.togglePin(service.id, !service.pinned) },
                    onMoveUp = { viewModel.moveService(service.id, up = true) },
                    onMoveDown = { viewModel.moveService(service.id, up = false) },
                    onDuplicate = { viewModel.duplicateService(service.id) },
                    onEdit = { editService = service },
                    onDelete = {
                        if (deleteConfirmId == service.id) {
                            deleteConfirmId = null
                            viewModel.deleteService(service.id)
                        } else {
                            deleteConfirmId = service.id
                        }
                    },
                    deleteConfirming = deleteConfirmId == service.id,
                )
            }
            item { Divider(color = NaBorderStrong, modifier = Modifier.padding(vertical = 8.dp)) }

            // Reset to empty (user request 2026-12-06): a fresh install
            // starts with zero services, and an existing user can get
            // back to that state here. Two-step confirm, like delete.
            // This also clears cookies (all logins), see ViewModel.
            item {
                SettingRow(
                    title = "Hapus semua layanan",
                    subtitle = if (clearAllConfirming) {
                        "Ketuk sekali lagi untuk menghapus SEMUA layanan dan keluar dari semua akun."
                    } else {
                        "Kosongkan daftar layanan dan keluar dari semua akun"
                    },
                    trailing = {
                        TextButton(
                            onClick = {
                                if (clearAllConfirming) {
                                    clearAllConfirming = false
                                    viewModel.clearAllServices()
                                } else {
                                    clearAllConfirming = true
                                }
                            },
                        ) {
                            Text(
                                if (clearAllConfirming) "Ketuk lagi untuk hapus semua" else "Hapus semua",
                                color = NaDangerText,
                            )
                        }
                    },
                )
            }
            item { Divider(color = NaBorderStrong, modifier = Modifier.padding(vertical = 8.dp)) }

            item { SectionTitle("Umum") }
            item {
                SettingRow(
                    title = "Notifikasi",
                    subtitle = "Beri tahu saat jumlah belum dibaca naik ketika app di background",
                    trailing = {
                        Switch(
                            checked = uiState.notificationsEnabled,
                            onCheckedChange = {
                                viewModel.setNotificationsEnabled(it)
                                if (it && !uiState.hasNotificationPermission) {
                                    onRequestNotificationPermission()
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = NaOnAccent,
                                checkedTrackColor = NaAccent,
                                uncheckedThumbColor = NaMuted,
                                uncheckedTrackColor = NaRaised,
                            ),
                        )
                    },
                )
            }
            item {
                SettingRow(
                    title = "Mode Senyap",
                    subtitle = if (uiState.isMuted) {
                        MuteLogic.statusText(uiState.muteUntilMs, System.currentTimeMillis())
                    } else {
                        "Matikan notifikasi sementara"
                    },
                    trailing = {
                        TextButton(onClick = { showMute = true }) {
                            Text(if (uiState.isMuted) "Akhiri" else "Atur", color = NaAccent)
                        }
                    },
                )
            }
            item { Divider(color = NaBorderStrong, modifier = Modifier.padding(vertical = 8.dp)) }

            item { SectionTitle("Keamanan") }
            item {
                SettingRow(
                    title = "Kunci PIN",
                    subtitle = if (uiState.pinSet) {
                        "PIN aktif — app meminta PIN saat dibuka"
                    } else {
                        "Minta PIN saat app dibuka (opsional)"
                    },
                    trailing = {
                        if (uiState.pinSet) {
                            Row {
                                TextButton(onClick = { showPinSetup = true }) {
                                    Text("Ubah", color = NaText)
                                }
                                TextButton(onClick = { viewModel.clearPin() }) {
                                    Text("Hapus", color = NaDangerText)
                                }
                            }
                        } else {
                            TextButton(onClick = { showPinSetup = true }) {
                                Text("Atur PIN", color = NaAccent)
                            }
                        }
                    },
                )
            }
            item { Divider(color = NaBorderStrong, modifier = Modifier.padding(vertical = 8.dp)) }

            item { SectionTitle("Tampilan") }
            item {
                SettingRow(
                    title = "Tampilkan nama layanan",
                    subtitle = "Nama di bawah ikon di rail / bar",
                    trailing = {
                        Switch(
                            checked = uiState.showNames,
                            onCheckedChange = viewModel::setShowNames,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = NaOnAccent,
                                checkedTrackColor = NaAccent,
                                uncheckedThumbColor = NaMuted,
                                uncheckedTrackColor = NaRaised,
                            ),
                        )
                    },
                )
            }
            item {
                SettingRow(
                    title = "Ukuran ikon",
                    subtitle = if (uiState.iconSizePx == 48) "Normal (48px)" else "Kecil (36px)",
                    trailing = {
                        Row {
                            TextButton(onClick = { viewModel.setIconSizePx(36) }) {
                                Text("Kecil", color = if (uiState.iconSizePx == 36) NaAccent else NaText)
                            }
                            TextButton(onClick = { viewModel.setIconSizePx(48) }) {
                                Text("Normal", color = if (uiState.iconSizePx == 48) NaAccent else NaText)
                            }
                        }
                    },
                )
            }
            item { Divider(color = NaBorderStrong, modifier = Modifier.padding(vertical = 8.dp)) }

            item { SectionTitle("Data & Tentang") }
            item {
                SettingRow(
                    title = "Sodium-Android ${BuildConfig.VERSION_NAME}",
                    subtitle = "Android counterpart of Sodium desktop — semua layanan chat dan sosial dalam satu jendela yang ringan.",
                    trailing = {},
                )
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Thecaracter/Sodium-Android")).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                },
                            )
                        },
                    ) { Text("Kode sumber", color = NaAccent) }
                    TextButton(onClick = { viewModel.openReleasesPage(context) }) {
                        Text("Cek update", color = NaAccent)
                    }
                }
            }
            item {
                Text(
                    "Catatan: split view dan AI Agent belum ada di Android — lihat CHANGELOG untuk statusnya.",
                    color = NaMuted,
                    fontSize = 12.sp,
                )
            }
        }
    }

    if (showAdd) {
        AddServiceDialog(
            onDismiss = { showAdd = false },
            onAdd = { service ->
                showAdd = false
                viewModel.addService(service)
            },
            onSkip = viewModel::markOnboardingComplete,
        )
    }
    if (showMute) {
        MuteDialog(
            isMuted = uiState.isMuted,
            muteUntilMs = uiState.muteUntilMs,
            onDismiss = { showMute = false },
            onSelect = viewModel::setMuteUntil,
        )
    }
    if (showPinSetup) {
        PinSetupDialog(
            onDismiss = { showPinSetup = false },
            onSetPin = viewModel::setPin,
        )
    }
    editService?.let { service ->
        EditServiceDialog(
            service = service,
            onDismiss = { editService = null },
            onSave = {
                editService = null
                viewModel.updateService(it)
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = NaText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun SettingRow(title: String, subtitle: String, trailing: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NaRaised)
            .border(1.dp, NaBorderStrong, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = NaText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = NaMuted, fontSize = 12.sp)
        }
        trailing()
    }
}

/** Desktop Kelola row: icon, name/URL, status pill, icon actions. */
@Composable
private fun ManageRow(
    service: Service,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePin: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDuplicate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    deleteConfirming: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NaRaised)
            .border(1.dp, NaBorderStrong, RoundedCornerShape(12.dp))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServiceTileIcon(service = service, iconSizePx = 36)
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    service.name,
                    color = NaText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    service.url,
                    color = NaMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (service.pinned) {
                Text(
                    "Dipin",
                    color = NaAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(NaAccentDim)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            if (!enabled) {
                Text(
                    "Nonaktif",
                    color = NaMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(NaPanel)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            IconButton(onClick = onMoveUp, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "Naik", tint = NaMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onMoveDown, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "Turun", tint = NaMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onTogglePin, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.PushPin, contentDescription = "Pin", tint = if (service.pinned) NaAccent else NaMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDuplicate, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Duplikat", tint = NaMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = NaMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(28.dp).background(
                    if (deleteConfirming) NaDangerBg else NaRaised,
                    RoundedCornerShape(8.dp),
                ),
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = if (deleteConfirming) "Ketuk lagi untuk hapus" else "Hapus",
                    tint = if (deleteConfirming) NaDangerText else NaMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = NaOnAccent,
                    checkedTrackColor = NaAccent,
                    uncheckedThumbColor = NaMuted,
                    uncheckedTrackColor = NaPanel,
                ),
            )
        }
        if (deleteConfirming) {
            Text(
                "Ketuk ikon hapus sekali lagi untuk menghapus layanan ini.",
                color = NaDangerText,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}
