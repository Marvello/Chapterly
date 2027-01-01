package com.chapterly.app.ui

import androidx.compose.ui.unit.em
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import coil3.compose.SubcomposeAsyncImage
import com.chapterly.app.reader.coverHue

/** The web app's tokens (web/app/globals.css: warm paper / charcoal + amber; all text pairs ≥ 4.5:1). */
data class Tokens(
    val page: Color, val component: Color, val edge: Color, val primary: Color, val secondary: Color,
    val muted: Color, val accent: Color, val good: Color, val warn: Color, val critical: Color,
)

val LightTokens = Tokens(
    Color(0xFFFAF7F2), Color(0xFFFFFDF9), Color(0xFFE7DFD2), Color(0xFF2A2420), Color(0xFF4A4038),
    Color(0xFF6E6257), Color(0xFFB45309), Color(0xFF047857), Color(0xFFA16207), Color(0xFFB91C1C),
)
val DarkTokens = Tokens(
    Color(0xFF1C1916), Color(0xFF26221E), Color(0xFF3A332C), Color(0xFFF3ECE2), Color(0xFFD9CFC2),
    Color(0xFFA69A8B), Color(0xFFF0A04B), Color(0xFF4ADE80), Color(0xFFFBBF24), Color(0xFFF87171),
)

val LocalTokens = staticCompositionLocalOf { LightTokens }

@Composable
fun ChapterlyTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val t = if (dark) DarkTokens else LightTokens
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = t.accent, onPrimary = t.page, background = t.page, onBackground = t.primary,
        surface = t.page, onSurface = t.primary, surfaceVariant = t.component, onSurfaceVariant = t.muted,
        surfaceContainer = t.component, surfaceContainerHigh = t.component, surfaceContainerLow = t.component,
        surfaceContainerHighest = t.component, outline = t.edge, outlineVariant = t.edge, error = t.critical,
        secondary = t.accent, onSecondary = t.page, secondaryContainer = t.edge, onSecondaryContainer = t.primary,
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalTokens provides t) {
        MaterialTheme(colorScheme = scheme) {
            // Line height relative to the size: Text(fontSize = 12.sp) would otherwise keep bodyLarge's fixed 24 sp.
            // Not in the typography: text field labels animate between its styles and crash on mixed em/sp.
            ProvideTextStyle(TextStyle(lineHeight = 1.4.em), content)
        }
    }
}

/** A novel's cover, else a placeholder in a hue hashed from the title (web components/Cover.tsx). Decorative. */
@Composable
fun Cover(url: String?, title: String, modifier: Modifier, fontSize: Int = 10) {
    val placeholder = @Composable {
        Box(
            Modifier.fillMaxSize().background(Color.hsl(coverHue(title).toFloat(), 0.35f, 0.30f)).padding(4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(title, color = Color.White, fontFamily = FontFamily.Serif, fontSize = fontSize.sp, lineHeight = (fontSize + 2).sp,
                textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
    val shaped = modifier.clip(RoundedCornerShape(4.dp))
    if (url == null) {
        Box(shaped) { placeholder() }
    } else {
        SubcomposeAsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = shaped,
            error = { placeholder() }, loading = { placeholder() },
        )
    }
}
