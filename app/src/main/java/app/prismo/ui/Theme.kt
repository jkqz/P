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
)

@Composable
fun PrismoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
