package com.agentos.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The design system specifies Georgia / Calibri / Consolas. Those are licensed
 * Microsoft fonts not present on Android/AOSP, so we map to the closest generic
 * families instead of bundling font files: Georgia -> serif, Calibri -> the
 * platform's default sans-serif, Consolas -> monospace.
 */
object AgentFonts {
    val Georgia = FontFamily.Serif
    val Body = FontFamily.SansSerif
    val Mono = FontFamily.Monospace
}

/**
 * The one type scale (2026-12-04 look-and-feel pass, direction A "Briefing"). Before it, screens
 * set their own sizes — 26 different ones, half sizes included. New and restyled UI takes a style
 * from here, never a raw `fontSize`.
 */
object AgentType {
    /** The greeting. */
    val Display = TextStyle(fontFamily = AgentFonts.Georgia, fontWeight = FontWeight.Normal, fontSize = 28.sp, lineHeight = 34.sp)
    /** Screen titles (Health, Places, Your profile). */
    val Headline = TextStyle(fontFamily = AgentFonts.Georgia, fontWeight = FontWeight.Normal, fontSize = 22.sp, lineHeight = 28.sp)
    /** A card's title. */
    val Title = TextStyle(fontFamily = AgentFonts.Georgia, fontWeight = FontWeight.Normal, fontSize = 19.sp, lineHeight = 25.sp)
    /** Big numbers on tiles. */
    val Figure = TextStyle(fontFamily = AgentFonts.Georgia, fontWeight = FontWeight.Normal, fontSize = 26.sp, lineHeight = 30.sp)
    val BodyLarge = TextStyle(fontFamily = AgentFonts.Body, fontSize = 15.sp, lineHeight = 21.sp)
    val Body = TextStyle(fontFamily = AgentFonts.Body, fontSize = 14.sp, lineHeight = 20.sp)
    /** Buttons and chips. */
    val Label = TextStyle(fontFamily = AgentFonts.Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp)
    val Caption = TextStyle(fontFamily = AgentFonts.Body, fontSize = 12.sp, lineHeight = 16.sp)
    /** Section and card kickers: "NEEDS YOU", "LEAVE BY 11:12 AM". Uppercase the text yourself. */
    val Kicker = TextStyle(fontFamily = AgentFonts.Mono, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 2.sp)
}

/** Material components (Health, Maps, Profile screens) on the same scale. */
internal val AgentTypography = Typography(
    displaySmall = AgentType.Display,
    headlineSmall = AgentType.Headline,
    titleLarge = AgentType.Headline,
    titleMedium = AgentType.Title.copy(fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = AgentType.Label,
    bodyLarge = AgentType.BodyLarge,
    bodyMedium = AgentType.Body,
    bodySmall = AgentType.Caption,
    labelLarge = AgentType.Label,
    labelMedium = AgentType.Caption.copy(fontWeight = FontWeight.Medium),
    labelSmall = AgentType.Kicker,
)
