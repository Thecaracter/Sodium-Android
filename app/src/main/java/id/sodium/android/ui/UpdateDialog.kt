package id.sodium.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import id.sodium.android.ui.theme.NaAccent
import id.sodium.android.ui.theme.NaBorderStrong
import id.sodium.android.ui.theme.NaMuted
import id.sodium.android.ui.theme.NaOnAccent
import id.sodium.android.ui.theme.NaPanel
import id.sodium.android.ui.theme.NaText

/**
 * In-app auto-update dialog (Obsidian Na, same style as the other
 * panels). Every state is explicit — the dialog never pretends an
 * update exists, and installing is always the user's tap: the
 * system installer asks for the final confirmation.
 */
@Composable
fun UpdateDialog(
    state: UpdateState,
    currentVersion: String,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onOpenReleasesPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(NaPanel)
                .border(1.dp, NaBorderStrong, RoundedCornerShape(16.dp))
                .padding(20.dp),
        ) {
            Text("Update Sodium-Android", color = NaText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Versi terpasang: v$currentVersion",
                color = NaMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            when (state) {
                UpdateState.Idle, UpdateState.Checking -> {
                    CircularProgressIndicator(color = NaAccent)
                    Spacer(Modifier.height(12.dp))
                    Text("Memeriksa update…", color = NaText, fontSize = 13.sp)
                }
                is UpdateState.UpToDate -> {
                    Text(
                        "Sodium-Android sudah versi terbaru (v${state.latestVersion}).",
                        color = NaText,
                        fontSize = 13.sp,
                    )
                }
                is UpdateState.Available -> {
                    val release = state.release
                    Text(
                        "Update tersedia: v${release.displayVersion}",
                        color = NaText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (release.publishedAt.length >= 10) {
                        Text(
                            "Dirilis ${release.publishedAt.substring(0, 10)}",
                            color = NaMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Text(
                        "Data dan login Anda tetap aman — update ini menimpa aplikasi yang ada, tanpa uninstall dan tanpa menghapus data.",
                        color = NaMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                is UpdateState.Failed -> {
                    Text(state.message, color = NaText, fontSize = 13.sp)
                }
                is UpdateState.NeedInstallPermission -> {
                    Text(
                        "Untuk memasang update, Android meminta izin \"Instal aplikasi tak dikenal\" untuk Sodium. " +
                            "Buka pengaturan, aktifkan izinnya, lalu kembali dan ketuk \"Unduh & pasang\" lagi.",
                        color = NaText,
                        fontSize = 13.sp,
                    )
                }
                is UpdateState.Downloading -> {
                    val release = state.release
                    Text(
                        "Mengunduh v${release.displayVersion}…",
                        color = NaText,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (state.progress != null) {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = NaAccent,
                            trackColor = NaBorderStrong,
                        )
                        Text(
                            "${formatBytes(state.downloadedBytes)} / ${formatBytes(state.totalBytes)}",
                            color = NaMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = NaAccent,
                            trackColor = NaBorderStrong,
                        )
                    }
                }
                is UpdateState.ReadyToInstall -> {
                    Text(
                        "Update v${state.release.displayVersion} sudah terunduh dan terverifikasi. " +
                            "Ketuk \"Pasang update\" — installer sistem akan meminta konfirmasi Anda.",
                        color = NaText,
                        fontSize = 13.sp,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                when (state) {
                    is UpdateState.Available -> {
                        PrimaryButton("Unduh & pasang", onClick = onDownload)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Nanti", color = NaText) }
                    }
                    is UpdateState.Failed -> {
                        PrimaryButton("Coba lagi", onClick = onCheck)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onOpenReleasesPage) { Text("Halaman rilis", color = NaAccent) }
                        TextButton(onClick = onDismiss) { Text("Tutup", color = NaText) }
                    }
                    is UpdateState.NeedInstallPermission -> {
                        PrimaryButton("Buka pengaturan", onClick = onOpenInstallSettings)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Nanti", color = NaText) }
                    }
                    is UpdateState.Downloading -> {
                        TextButton(onClick = onCancelDownload) { Text("Batalkan", color = NaText) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Tutup", color = NaAccent) }
                    }
                    is UpdateState.ReadyToInstall -> {
                        PrimaryButton("Pasang update", onClick = onInstall)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Nanti", color = NaText) }
                    }
                    else -> {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Tutup", color = NaAccent) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = NaAccent, contentColor = NaOnAccent),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 0 -> "?"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}
