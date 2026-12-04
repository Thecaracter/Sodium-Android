package id.sodium.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColorScheme = lightColorScheme(
    primary = SodiumBlue,
    secondary = SodiumSecondary,
    tertiary = SodiumTertiary,
)

private val DarkColorScheme = darkColorScheme(
    primary = SodiumBlueDark,
    secondary = SodiumSecondary,
    tertiary = SodiumTertiary,
)

@Composable
fun SodiumTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
