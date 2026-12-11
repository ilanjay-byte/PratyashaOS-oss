package com.agentos.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * The radii (2026-12-04 look-and-feel pass): before, screens used nine different ones. CLAUDE.md:
 * 12 for cards, 8 for inputs; buttons sit between, chips are pills.
 */
object AgentShapes {
    val Card = RoundedCornerShape(12.dp)
    val Button = RoundedCornerShape(10.dp)
    val Input = RoundedCornerShape(8.dp)
    val Pill = RoundedCornerShape(50)
}

internal val AgentMaterialShapes = Shapes(
    extraSmall = AgentShapes.Input,
    small = AgentShapes.Input,
    medium = AgentShapes.Card,
    large = AgentShapes.Card,
    extraLarge = RoundedCornerShape(16.dp),
)
