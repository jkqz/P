package app.prismo.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Neon = Color(0xFFFF3DCB)
val Cyan = Color(0xFF3DF5FF)

private val colors = darkColorScheme(
    primary = Neon,
    onPrimary = Color.Black,
    secondary = Cyan,
    onSecondary = Color.Black,
    background = Color(0xFF07070B),
    surface = Color(0xFF111118),
    surfaceVariant = Color(0xFF1C1C26),
    onSurface = Color(0xFFEDEDF5),
    onSurfaceVariant = Color(0xFFA0A0B4),
    // Sheets, dialogs and menus sit on these; keep them in the same cool near-black family.
    surfaceContainerLowest = Color(0xFF0B0B11),
    surfaceContainerLow = Color(0xFF111118),
    surfaceContainer = Color(0xFF15151E),
    surfaceContainerHigh = Color(0xFF1A1A24),
    surfaceContainerHighest = Color(0xFF20202C),
    secondaryContainer = Color(0xFF2A1F33),
    onSecondaryContainer = Color(0xFFF3D6FF),
    outline = Color(0xFF3A3A4A),
    outlineVariant = Color(0xFF26262F),
)

@Composable
fun PrismoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
