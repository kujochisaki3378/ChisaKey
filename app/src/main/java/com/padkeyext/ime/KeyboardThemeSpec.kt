package com.padkeyext.ime

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.padkeyext.data.prefs.ThemeSettingsSource

data class KeyboardThemePreset(
    val id: String,
    val label: String,
    val bgArgb: Int,
    val keyArgb: Int,
    val fnArgb: Int,
    val accentArgb: Int,
    val textArgb: Int
)

@Immutable
data class ResolvedKeyboardPalette(
    val isDark: Boolean,
    val panelBg: Color,
    val keyBg: Color,
    val keyPressed: Color,
    val keyShadow: Color,
    val keyText: Color,
    val fnBg: Color,
    val fnPressed: Color,
    val fnText: Color,
    val enterBg: Color,
    val enterPressed: Color,
    val enterText: Color,
    val subText: Color,
    val barText: Color,
    val pillBg: Color,
    val pillText: Color,
    val accentBg: Color,
    val accentText: Color,
    val dangerBg: Color,
    val dangerText: Color,
    val borderColor: Color,
    val keyCornerDp: Dp
)

object KeyboardThemePresets {
    const val ID_SYSTEM = "system"
    const val ID_CHISA_DARK = "chisa_dark"
    const val ID_CHISA_PINK = "chisa_pink"
    const val ID_DARK = "dark"
    const val ID_LIGHT = "light"
    const val ID_OCEAN = "ocean"
    const val ID_MATCHA = "matcha"
    const val ID_SAKURA = "sakura"
    const val ID_PAPER = "paper"
    const val ID_CUSTOM = "custom"

    val CHISA_DARK = KeyboardThemePreset(
        id = ID_CHISA_DARK,
        label = "千纱炭灰",
        bgArgb = 0xFF281F26.toInt(),
        keyArgb = 0xFF3E313B.toInt(),
        fnArgb = 0xFF322730.toInt(),
        accentArgb = 0xFFF29BB3.toInt(),
        textArgb = 0xFFFBF3F6.toInt()
    )

    val CHISA_PINK = KeyboardThemePreset(
        id = ID_CHISA_PINK,
        label = "千纱柔粉",
        bgArgb = 0xFFFAEBF0.toInt(),
        keyArgb = 0xFFFFFBFD.toInt(),
        fnArgb = 0xFFF2DAE4.toInt(),
        accentArgb = 0xFFE26D8A.toInt(),
        textArgb = 0xFF4A3544.toInt()
    )

    val DARK = KeyboardThemePreset(
        id = ID_DARK,
        label = "极夜黑",
        bgArgb = 0xFF14161B.toInt(),
        keyArgb = 0xFF2D3038.toInt(),
        fnArgb = 0xFF22252D.toInt(),
        accentArgb = 0xFF3B82F6.toInt(),
        textArgb = 0xFFF2F4F8.toInt()
    )

    val LIGHT = KeyboardThemePreset(
        id = ID_LIGHT,
        label = "云雾白",
        bgArgb = 0xFFECEEF3.toInt(),
        keyArgb = 0xFFFFFFFF.toInt(),
        fnArgb = 0xFFDCE1EA.toInt(),
        accentArgb = 0xFF1A73E8.toInt(),
        textArgb = 0xFF1C1F26.toInt()
    )

    val OCEAN = KeyboardThemePreset(
        id = ID_OCEAN,
        label = "深海蓝",
        bgArgb = 0xFF0F1B2D.toInt(),
        keyArgb = 0xFF1C2E4A.toInt(),
        fnArgb = 0xFF15243B.toInt(),
        accentArgb = 0xFF38BDF8.toInt(),
        textArgb = 0xFFE6F1FF.toInt()
    )

    val MATCHA = KeyboardThemePreset(
        id = ID_MATCHA,
        label = "莫兰迪绿",
        bgArgb = 0xFF18211D.toInt(),
        keyArgb = 0xFF27352E.toInt(),
        fnArgb = 0xFF1F2B25.toInt(),
        accentArgb = 0xFF34D399.toInt(),
        textArgb = 0xFFECFDF5.toInt()
    )

    val SAKURA = KeyboardThemePreset(
        id = ID_SAKURA,
        label = "柔樱粉",
        bgArgb = 0xFFF7EEF2.toInt(),
        keyArgb = 0xFFFFFFFF.toInt(),
        fnArgb = 0xFFEEDCE4.toInt(),
        accentArgb = 0xFFEC4899.toInt(),
        textArgb = 0xFF3B2230.toInt()
    )

    val PAPER = KeyboardThemePreset(
        id = ID_PAPER,
        label = "暖纸米",
        bgArgb = 0xFFF3EFE6.toInt(),
        keyArgb = 0xFFFFFDF8.toInt(),
        fnArgb = 0xFFE6DFD0.toInt(),
        accentArgb = 0xFFD97706.toInt(),
        textArgb = 0xFF2C241B.toInt()
    )

    val selectablePresets: List<KeyboardThemePreset> = listOf(
        CHISA_DARK, CHISA_PINK, DARK, LIGHT, OCEAN, MATCHA, SAKURA, PAPER
    )

    fun presetById(id: String): KeyboardThemePreset? = selectablePresets.firstOrNull { it.id == id }

    fun resolve(
        themeId: String,
        bgArgb: Int,
        keyArgb: Int,
        fnArgb: Int,
        accentArgb: Int,
        textArgb: Int,
        cornerDp: Int,
        systemDark: Boolean
    ): ResolvedKeyboardPalette {
        val base = when {
            themeId == ID_SYSTEM -> if (systemDark) DARK else LIGHT
            themeId == ID_CUSTOM || themeId.startsWith("user_") -> KeyboardThemePreset(
                id = themeId,
                label = "自定义",
                bgArgb = bgArgb,
                keyArgb = keyArgb,
                fnArgb = fnArgb,
                accentArgb = accentArgb,
                textArgb = textArgb
            )
            else -> presetById(themeId) ?: if (systemDark) DARK else LIGHT
        }

        val panelBg = Color(base.bgArgb)
        val keyBg = Color(base.keyArgb)
        val fnBg = Color(base.fnArgb)
        val accent = Color(base.accentArgb)
        val text = Color(base.textArgb)
        val dark = panelBg.luminance() < 0.45f

        val keyPressed = if (dark) lerp(keyBg, Color.White, 0.14f) else lerp(keyBg, Color.Black, 0.08f)
        val fnPressed = if (dark) lerp(fnBg, Color.White, 0.14f) else lerp(fnBg, Color.Black, 0.08f)
        val enterPressed = lerp(accent, Color.Black, 0.18f)
        val keyShadow = if (dark) lerp(panelBg, Color.Black, 0.55f) else lerp(panelBg, Color.Black, 0.14f)
        val subText = text.copy(alpha = if (dark) 0.58f else 0.55f)
        val fnText = text.copy(alpha = if (dark) 0.84f else 0.85f)
        val accentBg = if (dark) lerp(panelBg, accent, 0.28f) else lerp(Color.White, accent, 0.18f)
        val accentText = if (dark) lerp(accent, Color.White, 0.42f) else lerp(accent, Color.Black, 0.15f)
        val enterText = if (accent.luminance() > 0.62f) Color(0xFF111827) else Color.White
        val dangerBg = if (dark) Color(0xFF4C1D24) else Color(0xFFFEE2E2)
        val dangerText = if (dark) Color(0xFFFCA5A5) else Color(0xFFB91C1C)
        val borderColor = if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f)

        return ResolvedKeyboardPalette(
            isDark = dark,
            panelBg = panelBg,
            keyBg = keyBg,
            keyPressed = keyPressed,
            keyShadow = keyShadow,
            keyText = text,
            fnBg = fnBg,
            fnPressed = fnPressed,
            fnText = fnText,
            enterBg = accent,
            enterPressed = enterPressed,
            enterText = enterText,
            subText = subText,
            barText = fnText,
            pillBg = fnBg,
            pillText = text.copy(alpha = 0.90f),
            accentBg = accentBg,
            accentText = accentText,
            dangerBg = dangerBg,
            dangerText = dangerText,
            borderColor = borderColor,
            keyCornerDp = cornerDp.coerceIn(4, 14).dp
        )
    }

    fun resolve(settings: ThemeSettingsSource, systemDark: Boolean): ResolvedKeyboardPalette {
        if (settings.kbThemeId == ID_SYSTEM) {
            val pairedId = if (systemDark) settings.kbSystemDarkThemeId else settings.kbSystemLightThemeId
            val customMatch = settings.customThemePresets.firstOrNull { it.id == pairedId }
            if (customMatch != null) {
                return resolve(
                    themeId = customMatch.id,
                    bgArgb = customMatch.bgColor,
                    keyArgb = customMatch.keyColor,
                    fnArgb = customMatch.fnColor,
                    accentArgb = customMatch.accentColor,
                    textArgb = customMatch.textColor,
                    cornerDp = customMatch.keyCornerDp,
                    systemDark = systemDark
                )
            }
            val builtIn = presetById(pairedId) ?: if (systemDark) DARK else LIGHT
            return resolve(
                themeId = builtIn.id,
                bgArgb = builtIn.bgArgb,
                keyArgb = builtIn.keyArgb,
                fnArgb = builtIn.fnArgb,
                accentArgb = builtIn.accentArgb,
                textArgb = builtIn.textArgb,
                cornerDp = settings.kbKeyCornerDp,
                systemDark = systemDark
            )
        }
        return resolve(
            themeId = settings.kbThemeId,
            bgArgb = settings.kbThemeBgColor,
            keyArgb = settings.kbThemeKeyColor,
            fnArgb = settings.kbThemeFnColor,
            accentArgb = settings.kbThemeAccentColor,
            textArgb = settings.kbThemeTextColor,
            cornerDp = settings.kbKeyCornerDp,
            systemDark = systemDark
        )
    }
}
