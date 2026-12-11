package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.model.ClarificationOption

private val sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 44.dp, bottomEnd = 44.dp)

private val optionGradients = listOf(
    Brush.linearGradient(listOf(Color(0xFF1B3A63), Color(0xFF112240))),
    Brush.linearGradient(listOf(Color(0xFF2A4A3E), Color(0xFF112240))),
    Brush.linearGradient(listOf(Color(0xFF4A2A46), Color(0xFF112240))),
)

/** Shown when a tool can't resolve its input unambiguously — e.g. two contacts named "Priya". */
@Composable
fun ClarifySheet(prompt: String, options: List<ClarificationOption>, onPick: (String) -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.7f)
            .clip(sheetShape)
            .background(AgentColors.Surface)
            .border(1.dp, Color.White.copy(alpha = 0.09f), sheetShape)
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .padding(bottom = 12.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 24.dp)
                .size(width = 40.dp, height = 4.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.White.copy(alpha = 0.18f))
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(AgentColors.Accent))
            Text(
                "NEED TO CLARIFY",
                color = AgentColors.Accent,
                fontFamily = AgentFonts.Mono,
                fontSize = 11.sp,
                letterSpacing = 1.76.sp,
            )
        }

        Text(
            prompt,
            color = AgentColors.TextPrimary,
            fontFamily = AgentFonts.Georgia,
            fontSize = 24.sp,
            lineHeight = 31.sp,
            modifier = Modifier.padding(top = 14.dp, bottom = 26.dp),
        )

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            options.forEachIndexed { index, option ->
                ClarifyOption(
                    initials = initialsFor(option.label),
                    gradient = optionGradients[index % optionGradients.size],
                    name = option.label,
                    detail = option.detail,
                    onClick = { onPick(option.id) },
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Text(
            "None of these, cancel",
            color = AgentColors.TextMuted,
            fontFamily = AgentFonts.Body,
            fontSize = 14.5.sp,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clickable(onClick = onCancel)
                .padding(10.dp),
        )
    }
}

private fun initialsFor(label: String): String =
    label.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }

@Composable
private fun ClarifyOption(
    initials: String,
    gradient: Brush,
    name: String,
    detail: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(46.dp).clip(CircleShape).background(gradient).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(initials, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 19.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(name, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 18.sp)
            Text(
                detail,
                color = AgentColors.TextMuted,
                fontFamily = AgentFonts.Mono,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
    }
}
