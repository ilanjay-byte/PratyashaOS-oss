package com.agentos.app.ui.theme

import androidx.compose.ui.graphics.Color

/** AgentOS design system tokens — see CLAUDE.md in the design bundle. */
object AgentColors {
    val Background = Color(0xFF0A0E1A)
    val Surface = Color(0xFF112240)
    val CardBorder = Color(0x0FFFFFFF) // rgba(255,255,255,0.06)

    val TextPrimary = Color(0xFFE6F1FF)
    val TextMuted = Color(0xFF8892B0)

    val Accent = Color(0xFF00C2CB) // teal — primary
    val AccentBright = Color(0xFF64FFDA) // cyan — secondary / success
    val Warning = Color(0xFFFFB347)
    /** Body copy on cards, a step brighter than muted (CLAUDE.md architecture palette "body"). */
    val TextBody = Color(0xFFCCD6F6)
    /** Raised surfaces below a card: tiles, list groups. */
    val SurfaceLow = Color(0xFF0D1B2A)
    /** Hairline borders on cards and tiles. */
    val Hairline = Color(0xFF1A2E4A)
    /** Frequent places (pins, list icons): CLAUDE.md's violet, the one palette colour clearly
     *  apart from the teal/cyan/amber/rose the other pins use. 3.4:1 on the background, so for
     *  marks and icons only, never small text. */
    val Violet = Color(0xFF7C3AED)
    /** Outlined buttons and the input bar. */
    val Outline = Color(0xFF2E4466)
    val Error = Color(0xFFFF6B6B)
}
