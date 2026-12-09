package ir.example.hooma.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val HoomaLight = lightColorScheme(
    primary = Color(0xFF315D70), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E8F0), onPrimaryContainer = Color(0xFF102E3A),
    secondary = Color(0xFFB77D55), onSecondary = Color.White,
    tertiary = Color(0xFF6E826D), background = Color(0xFFF4F3EF),
    surface = Color(0xFFFFFEFC), surfaceVariant = Color(0xFFE9E8E2),
    onSurface = Color(0xFF1E292E), onSurfaceVariant = Color(0xFF59666B)
)

private val HoomaDark = darkColorScheme(
    primary = Color(0xFF9BC7D8), onPrimary = Color(0xFF103542),
    primaryContainer = Color(0xFF294D5D), onPrimaryContainer = Color(0xFFD3EAF2),
    secondary = Color(0xFFE0AE87), onSecondary = Color(0xFF452914),
    tertiary = Color(0xFFB7CBB1), background = Color(0xFF11191D),
    surface = Color(0xFF172328), surfaceVariant = Color(0xFF26353B),
    onSurface = Color(0xFFE5ECEE), onSurfaceVariant = Color(0xFFBBC8CD)
)

@Composable
fun HoomaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) HoomaDark else HoomaLight, content = content)
}
