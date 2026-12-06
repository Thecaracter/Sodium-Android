package id.sodium.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * Sodium theme: dark-only Obsidian Na. The `darkTheme` parameter is
 * intentionally ignored — Sodium desktop has no light mode (decision
 * 22 Nov 2026 in DESIGN-DIRECTION.md), and the system theme must not
 * turn the app blue or light.
 */
private val SodiumColorScheme = darkColorScheme(
    primary = NaAccent,
    onPrimary = NaOnAccent,
    primaryContainer = NaAccentDim,
    onPrimaryContainer = NaAccent,
    secondary = NaMuted,
    onSecondary = NaText,
    background = NaBg,
    onBackground = NaText,
    surface = NaChrome,
    onSurface = NaText,
    surfaceVariant = NaRaised,
    onSurfaceVariant = NaMuted,
    surfaceContainer = NaPanel,
    surfaceContainerHigh = NaRaised,
    outline = NaBorderStrong,
    outlineVariant = NaBorder,
    error = NaDangerText,
    onError = NaText,
    errorContainer = NaDangerBg,
)

@Composable
fun SodiumTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SodiumColorScheme,
        typography = Typography,
        content = content,
    )
}
