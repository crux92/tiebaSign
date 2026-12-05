package cn.crux92.tiebasign.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Brand = Color(0xFF3D6FE0)
private val BrandDark = Color(0xFF9DB7FF)

private val LightColors = lightColorScheme(
    primary = Brand,
    secondary = Color(0xFF5B6478),
    tertiary = Color(0xFF2E7D62),
)

private val DarkColors = darkColorScheme(
    primary = BrandDark,
    secondary = Color(0xFFC3C9DA),
    tertiary = Color(0xFF7FD6B4),
)

@Composable
fun SignTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}
