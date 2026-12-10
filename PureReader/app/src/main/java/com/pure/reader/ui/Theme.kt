package com.pure.reader.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * 「墨纸」设计语言
 * 暖纸底色 + 墨色文字 + 赭金点缀，标题使用衬线字体，
 * 呼应纸质阅读的质感；深色模式为暖调炭黑，避免纯黑的生硬。
 */

private val LightColors = lightColorScheme(
    primary = Color(0xFF9C6224),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF5E4CB),
    onPrimaryContainer = Color(0xFF3D2A12),
    secondary = Color(0xFF6B5B45),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFE6D8),
    onSecondaryContainer = Color(0xFF32291B),
    background = Color(0xFFF7F3EB),
    onBackground = Color(0xFF2B2620),
    surface = Color(0xFFFDFBF6),
    onSurface = Color(0xFF2B2620),
    surfaceVariant = Color(0xFFEEE8DB),
    onSurfaceVariant = Color(0xFF7A7265),
    outline = Color(0xFFA39A89),
    outlineVariant = Color(0xFFE3DCCC),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFDBA967),
    onPrimary = Color(0xFF2E1D0B),
    primaryContainer = Color(0xFF46311B),
    onPrimaryContainer = Color(0xFFF5E4CB),
    secondary = Color(0xFFC9BCA6),
    onSecondary = Color(0xFF2F2817),
    secondaryContainer = Color(0xFF3B3324),
    onSecondaryContainer = Color(0xFFEFE6D8),
    background = Color(0xFF141210),
    onBackground = Color(0xFFE9E3D9),
    surface = Color(0xFF1C1915),
    onSurface = Color(0xFFE9E3D9),
    surfaceVariant = Color(0xFF2A2620),
    onSurfaceVariant = Color(0xFFA39B8D),
    outline = Color(0xFF6E675C),
    outlineVariant = Color(0xFF3A352C),
    error = Color(0xFFE5726C),
    onError = Color(0xFF3B0A08),
    errorContainer = Color(0xFF551F1B),
    onErrorContainer = Color(0xFFF9DEDC)
)

val AppTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp, lineHeight = 34.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp, lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp, lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium,
        fontSize = 16.sp, lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp)
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    // Android 12+ 支持动态取色时跟随系统壁纸，否则沿用「墨纸」设计语言
    val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) DarkColors else LightColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        content = content
    )
}

/** 阅读器正文配色 */
data class ReaderColors(
    val bg: Color,        // 页面底色
    val text: Color,      // 正文
    val barBg: Color,     // 菜单/面板底色
    val subText: Color,   // 次级文字（页码、提示）
    val accent: Color,    // 强调色（滑杆、选中态）
    val swatch: Color     // 设置面板里的主题色块
)

/**
 * 阅读主题：0 纸白 1 米黄 2 夜间 3 墨黑 4 青瓷
 * 0/1/2 沿用旧版索引，保证老用户设置兼容。
 */
fun readerColors(theme: Int): ReaderColors = when (theme) {
    1 -> ReaderColors(
        bg = Color(0xFFF2E8CF), text = Color(0xFF453E30),
        barBg = Color(0xFFE7DCC0), subText = Color(0xFF8A8271),
        accent = Color(0xFF8A6D3B), swatch = Color(0xFFF2E8CF)
    )
    2 -> ReaderColors(
        bg = Color(0xFF1E1C18), text = Color(0xFFA8A099),
        barBg = Color(0xFF2A2721), subText = Color(0xFF6E675D),
        accent = Color(0xFFC29B6C), swatch = Color(0xFF1E1C18)
    )
    3 -> ReaderColors(
        bg = Color(0xFF0A0A0A), text = Color(0xFF7A746B),
        barBg = Color(0xFF171717), subText = Color(0xFF565349),
        accent = Color(0xFF8F887A), swatch = Color(0xFF0A0A0A)
    )
    4 -> ReaderColors(
        bg = Color(0xFFDFEAE2), text = Color(0xFF2B3A31),
        barBg = Color(0xFFD1E0D5), subText = Color(0xFF6E8177),
        accent = Color(0xFF4E7A62), swatch = Color(0xFFDFEAE2)
    )
    else -> ReaderColors(
        bg = Color(0xFFFAF7EF), text = Color(0xFF2E2A24),
        barBg = Color(0xFFF1EDE2), subText = Color(0xFF8F8778),
        accent = Color(0xFF9C6224), swatch = Color(0xFFFAF7EF)
    )
}

val readerThemeNames = listOf("纸白", "米黄", "夜间", "墨黑", "青瓷")
