package com.agentos.app.ui.screen.briefing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agentos.app.data.ScheduledIntentEntity
import com.agentos.app.home.ReminderAlarm
import com.agentos.app.home.ReminderEvent
import com.agentos.app.home.TodaySnapshot
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentShapes
import com.agentos.app.ui.theme.AgentType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Cards sit on a photo background too, so they're near-opaque rather than see-through. */
private val CardFill = AgentColors.Surface.copy(alpha = 0.94f)
private val TileFill = AgentColors.SurfaceLow.copy(alpha = 0.90f)

private fun BriefingCardModel.Tone.color(): Color = when (this) {
    BriefingCardModel.Tone.URGENT -> AgentColors.Warning
    BriefingCardModel.Tone.HEALTH -> AgentColors.AccentBright
    BriefingCardModel.Tone.NEUTRAL -> AgentColors.Accent
}

@Composable
fun SectionKicker(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(Locale.ENGLISH),
        style = AgentType.Kicker,
        color = AgentColors.Accent,
        modifier = modifier.padding(start = 2.dp, top = 4.dp).semantics { heading() },
    )
}

/** "NEEDS YOU · n": every pending suggestion as a full card. Nothing when there are none. */
@Composable
fun NeedsYouSection(
    suggestions: List<ScheduledIntentEntity>,
    onApprove: (ScheduledIntentEntity) -> Unit,
    onDismiss: (ScheduledIntentEntity) -> Unit,
    onAnswer: (ScheduledIntentEntity, BriefingCardModel.Answer) -> Unit,
) {
    if (suggestions.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionKicker("Needs you · ${suggestions.size}")
        suggestions.forEach { s ->
            BriefingCard(
                model = briefingCardModel(s),
                onPrimary = { onApprove(s) },
                onDismiss = { onDismiss(s) },
                onAnswer = { onAnswer(s, it) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BriefingCard(
    model: BriefingCardModel,
    onPrimary: () -> Unit,
    onDismiss: () -> Unit,
    onAnswer: (BriefingCardModel.Answer) -> Unit,
) {
    val tone = model.tone.color()
    // The tone stripe (amber time-critical, cyan health, teal otherwise) is drawn, not laid out:
    // an IntrinsicSize-measured stripe under-counted a wrapped chip row and clipped "Other…".
    Row(
        Modifier
            .fillMaxWidth()
            .clip(AgentShapes.Card)
            .background(CardFill)
            .border(0.5.dp, AgentColors.Hairline, AgentShapes.Card)
            .drawBehind { drawRect(tone, size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height)) }
            .padding(start = 4.dp),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 16.dp, top = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(model.kicker, style = AgentType.Kicker, color = tone)
            Text(model.title, style = AgentType.Title, color = AgentColors.TextPrimary)
            model.body?.let { Text(it, style = AgentType.Body, color = AgentColors.TextBody) }
            Spacer(Modifier.height(4.dp))
            if (model.answers.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    model.answers.forEach { a -> AnswerChip(a.label) { onAnswer(a) } }
                }
                TextAction("Dismiss", onDismiss)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    model.primaryLabel?.let { PrimaryButton(it, onPrimary) }
                    TextAction("Not now", onDismiss)
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(AgentShapes.Button)
            .background(AgentColors.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = AgentType.Label, color = AgentColors.Background) }
}

@Composable
private fun TextAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(AgentShapes.Button)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = AgentType.Label, color = AgentColors.TextMuted) }
}

@Composable
private fun AnswerChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(AgentShapes.Pill)
            .background(AgentColors.SurfaceLow)
            .border(0.5.dp, AgentColors.Outline, AgentShapes.Pill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = AgentType.Label, color = AgentColors.TextPrimary) }
}

// ── Today ─────────────────────────────────────────────────────────────────────────────────────

private data class Tile(val label: String, val figure: String, val caption: String?, val progress: Float?, val color: Color, val onClick: (() -> Unit)? = null)

private fun tiles(today: TodaySnapshot?, nextAlarm: ReminderAlarm?, nextEvent: ReminderEvent?, leaveBy: String?, compact: Boolean, onOpenAlarm: (ReminderAlarm) -> Unit): List<Tile> = buildList {
    leaveBy?.let { add(Tile("Leave", it.substringBefore(' '), "leave by ${it.lowercase()}", null, AgentColors.Warning)) }
    today?.let { t ->
        add(Tile("Steps", "%,d".format(t.steps), "of %,d".format(t.stepGoal), (t.steps.toFloat() / t.stepGoal.coerceAtLeast(1)).coerceIn(0f, 1f), AgentColors.Accent))
        if (!compact || leaveBy == null) {
            val eaten = t.kcalEaten
            add(
                Tile(
                    "Food",
                    eaten?.let { "%,d".format(it) } ?: "—",
                    when {
                        eaten == null -> "nothing logged yet"
                        t.kcalTarget != null -> "of %,d kcal".format(t.kcalTarget)
                        else -> "kcal so far"
                    },
                    if (eaten != null && t.kcalTarget != null) (eaten.toFloat() / t.kcalTarget).coerceIn(0f, 1f) else null,
                    AgentColors.AccentBright,
                ),
            )
        }
    }
    if (nextAlarm == null && !compact) add(Tile("Alarm", "None", "no alarm set", null, AgentColors.Accent))
    nextAlarm?.let { add(Tile("Alarm", clock(it.triggerMillis).substringBefore(' '), dayWord(it.triggerMillis) + " " + clock(it.triggerMillis).substringAfter(' ').lowercase(), null, AgentColors.Accent, onClick = { onOpenAlarm(it) })) }
    if (!compact) {
        add(
            nextEvent?.let { Tile("Calendar", clock(it.startMillis).substringBefore(' '), it.title.ifBlank { "Untitled event" }, null, AgentColors.Accent) }
                ?: Tile("Calendar", "Clear", "nothing coming up", null, AgentColors.Accent),
        )
    }
}

/** The strip above the cards: up to three small tiles. */
@Composable
fun TodayStrip(today: TodaySnapshot?, nextAlarm: ReminderAlarm?, leaveBy: String?, onOpenAlarm: (ReminderAlarm) -> Unit) {
    val items = tiles(today, nextAlarm, null, leaveBy, compact = true, onOpenAlarm).take(3)
    if (items.isEmpty()) return
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { TileView(it, Modifier.weight(1f).fillMaxHeight(), small = true) }
    }
}

/** The 2×2 grid shown when nothing needs you. */
@Composable
fun TodayGrid(today: TodaySnapshot?, nextAlarm: ReminderAlarm?, nextEvent: ReminderEvent?, onOpenAlarm: (ReminderAlarm) -> Unit) {
    val items = tiles(today, nextAlarm, nextEvent, null, compact = false, onOpenAlarm).take(4)
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionKicker("Today")
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { TileView(it, Modifier.weight(1f).fillMaxHeight(), small = false) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TileView(t: Tile, modifier: Modifier, small: Boolean) {
    Column(
        modifier
            .clip(AgentShapes.Card)
            .background(TileFill)
            .border(0.5.dp, AgentColors.Hairline, AgentShapes.Card)
            .then(t.onClick?.let { Modifier.clickable(role = Role.Button, onClickLabel = "Open in Clock", onClick = it) } ?: Modifier)
            .padding(horizontal = 12.dp, vertical = if (small) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (small) 2.dp else 6.dp),
    ) {
        Text(t.label.uppercase(Locale.ENGLISH), style = AgentType.Kicker, color = AgentColors.TextMuted, maxLines = 1)
        Text(t.figure, style = if (small) AgentType.Title else AgentType.Figure, color = if (t.color == AgentColors.Warning) t.color else AgentColors.TextPrimary, maxLines = 1)
        t.progress?.let { p ->
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(AgentColors.Hairline)) {
                Box(Modifier.fillMaxWidth(p).height(4.dp).clip(CircleShape).background(t.color))
            }
        }
        t.caption?.let { Text(it, style = AgentType.Caption, color = AgentColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

// ── You could ask ─────────────────────────────────────────────────────────────────────────────

/** Example requests: tapping runs it, or for one that needs the user's own words, starts it
 *  in the input bar. */
@Composable
fun YouCouldAsk(onTrigger: (String) -> Unit, onFill: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionKicker("You could ask")
        Column(
            Modifier.fillMaxWidth().clip(AgentShapes.Card).background(TileFill).border(0.5.dp, AgentColors.Hairline, AgentShapes.Card),
        ) {
            val rows = listOf(
                Triple("“What's on my calendar”", "What's on my calendar", false),
                Triple("“I had dosa and coffee for lunch”", "I had ", true),
                Triple("“What workout should I do today?”", "What workout should I do today", false),
            )
            rows.forEachIndexed { i, (label, phrase, fill) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { if (fill) onFill(phrase) else onTrigger(phrase) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = AgentType.BodyLarge, color = AgentColors.TextPrimary, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
                }
                if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(0.5.dp).background(AgentColors.Hairline))
            }
        }
    }
}

private fun clock(millis: Long): String = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(millis))

private fun dayWord(millis: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = millis }
    val now = Calendar.getInstance()
    return when {
        c.get(Calendar.YEAR) == now.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) -> "today"
        else -> "tomorrow".takeIf {
            now.add(Calendar.DAY_OF_YEAR, 1); c.get(Calendar.YEAR) == now.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        } ?: SimpleDateFormat("EEE", Locale.ENGLISH).format(Date(millis))
    }
}
