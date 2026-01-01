package com.metrolist.shared.ytsite

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.roboto_bold
import com.metrolist.shared.generated.resources.roboto_condensed_bold
import com.metrolist.shared.generated.resources.roboto_medium
import com.metrolist.shared.generated.resources.roboto_regular
import org.jetbrains.compose.resources.Font

/*
 * The look of the YouTube app on the S10 (12-26, measured on hidden-screen pictures at the iPhone 7's 375 x 668 dp):
 * pure black, Roboto as on Android, white text with grey (#AAA) second lines, round chips.
 */

internal val YtRed = Color(0xFFFF0033)
internal val YtBlack = Color(0xFF000000) // pure black like the S10's (its screen is AMOLED)
internal val YtBadge = Color(0xFFE1002D) // the S10's notification badges
internal val YtCard = Color(0xFF1A1A1A)
internal val YtChip = Color(0xFF1A1A1A) // chips, pills and the search box, as measured on the S10
internal val YtDivider = Color(0xFF1E1E1E)
internal val YtGrey = Color(0xFFAAAAAA)
internal val YtWhite = Color(0xFFF1F1F1)
internal val YtPanel = Color(0xFF1F1F1F)
internal val YtField = Color(0xFF1A1A1A)
internal val YtBlue = Color(0xFF3EA6FF)

private val YtColors =
    darkColorScheme(
        primary = YtBlue,
        onPrimary = Color(0xFF0F0F0F),
        background = YtBlack,
        onBackground = YtWhite,
        surface = YtBlack,
        onSurface = YtWhite,
        surfaceVariant = Color(0xFF272727),
        onSurfaceVariant = YtGrey,
        surfaceContainer = Color(0xFF212121),
        surfaceContainerHigh = Color(0xFF212121),
        outline = Color(0xFF3F3F3F),
    )

/** Android's text font (Apache / OFL licensed), so the iPhone reads like the S10. */
@Composable
internal fun ytFont(): FontFamily =
    FontFamily(
        Font(Res.font.roboto_regular, FontWeight.Normal),
        Font(Res.font.roboto_medium, FontWeight.Medium),
        Font(Res.font.roboto_bold, FontWeight.Bold),
    )

/** The narrow bold face of the header word, like YouTube's own wordmark. */
@Composable
internal fun ytWordFont(): FontFamily = FontFamily(Font(Res.font.roboto_condensed_bold, FontWeight.Bold))

private fun TextStyle.yt(font: FontFamily) = copy(fontFamily = font, letterSpacing = 0.sp, lineHeight = TextUnit.Unspecified)

/** The YouTube screens are always dark, like the look on the S10, whatever the app's own theme is. */
@Composable
internal fun YtTheme(content: @Composable () -> Unit) {
    val font = ytFont()
    val base = Typography()
    val typography =
        Typography(
            displayLarge = base.displayLarge.yt(font),
            displayMedium = base.displayMedium.yt(font),
            displaySmall = base.displaySmall.yt(font),
            headlineLarge = base.headlineLarge.yt(font),
            headlineMedium = base.headlineMedium.yt(font),
            headlineSmall = base.headlineSmall.yt(font),
            titleLarge = base.titleLarge.yt(font),
            titleMedium = base.titleMedium.yt(font),
            titleSmall = base.titleSmall.yt(font),
            bodyLarge = base.bodyLarge.yt(font),
            bodyMedium = base.bodyMedium.yt(font),
            bodySmall = base.bodySmall.yt(font),
            labelLarge = base.labelLarge.yt(font),
            labelMedium = base.labelMedium.yt(font),
            labelSmall = base.labelSmall.yt(font),
        )
    MaterialTheme(colorScheme = YtColors, typography = typography) {
        CompositionLocalProvider(LocalTextStyle provides typography.bodyMedium, content = content)
    }
}
