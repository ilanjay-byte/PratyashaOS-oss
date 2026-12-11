package com.agentos.app.ui.health

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.core.health.ReadinessLevel
import com.agentos.core.health.RecoveryModel
import com.agentos.core.health.WorkoutType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.format.TextStyle
import kotlin.math.roundToInt
import java.util.Date
import java.util.Locale

private val TABS = listOf("Today", "Trends", "Workouts", "Food")

/**
 * The Health section (Material 3): Today / Trends / Workouts. Read-only views over AgentOS's own
 * health store; every action ([onCommand]) goes through the normal agent pipeline — the same
 * safety gates and spoken results as saying it — and [lastOutcome] (that pipeline's newest
 * result or error) comes back here as a snackbar, then the dashboard reloads.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(
    initialTab: Int,
    lastOutcome: String?,
    busy: Boolean,
    onCommand: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<HealthDashboard?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val pager = rememberPagerState(initialPage = initialTab.coerceIn(0, TABS.lastIndex)) { TABS.size }
    var logSleep by remember { mutableStateOf(false) }

    suspend fun reload() { data = runCatching { HealthDashboardLoader.load(context) }.getOrNull() ?: data }
    LaunchedEffect(Unit) { reload() }
    // An action finished: show what happened, then refresh the numbers it may have changed.
    // The outcome already showing when the screen opened (e.g. "Opening Health") is skipped.
    val openedWith = remember { lastOutcome }
    LaunchedEffect(lastOutcome) {
        lastOutcome?.takeIf { it != openedWith }?.let { snackbar.showSnackbar(it); reload() }
    }
    LaunchedEffect(busy) { if (!busy) reload() }
    BackHandler(onBack = onClose)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Health", style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        if (busy) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                        IconButton(onClick = { scope.launch { refreshing = true; reload(); refreshing = false } }) { Icon(Icons.Filled.Refresh, "Refresh") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
                PrimaryTabRow(selectedTabIndex = pager.currentPage, containerColor = MaterialTheme.colorScheme.background) {
                    TABS.forEachIndexed { i, title ->
                        Tab(selected = pager.currentPage == i, onClick = { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(title) })
                    }
                }
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; reload(); refreshing = false } },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val d = data
            if (d == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    when (page) {
                        0 -> TodayTab(d, onCommand, onLogSleep = { logSleep = true })
                        1 -> TrendsTab(d)
                        2 -> WorkoutsTab(d, onCommand)
                        else -> FoodTab(d, onCommand)
                    }
                }
            }
        }
    }

    if (logSleep) LogSleepSheet(onDismiss = { logSleep = false }, onLog = { hours ->
        logSleep = false
        onCommand("I slept ${"%.1f".format(Locale.ROOT, hours).removeSuffix(".0")} hours")
    })
}

// ---------------------------------------------------------------------------------------------
// Today

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodayTab(d: HealthDashboard, onCommand: (String) -> Unit, onLogSleep: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReadinessRing(d.plan.readiness.score, d.plan.readiness.level)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Overline("READINESS")
                        Text(levelLabel(d.plan.readiness.level), style = MaterialTheme.typography.titleMedium)
                        d.plan.readiness.reasons.firstOrNull()?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Overline(if (d.plan.isRestDay) "TODAY · REST DAY" else "TODAY'S WORKOUT")
                Text(
                    if (d.plan.isRestDay) "Gentle ${d.plan.durationMinutes}-min ${d.plan.type.label}"
                    else "${d.plan.durationMinutes}-min ${d.plan.intensity.name.lowercase()} ${d.plan.type.label}",
                    style = MaterialTheme.typography.headlineSmall,
                )
                // Why this plan — e.g. why a rest day on a day readiness is high.
                d.plan.reasons.lastOrNull()?.takeIf { it !in d.plan.readiness.reasons }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onCommand("start a ${d.plan.type.label.substringBefore(' ')}") }) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsRun, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Start")
                    }
                    FilledTonalButton(onClick = { onCommand("find time for a workout today") }) {
                        Icon(Icons.Filled.CalendarMonth, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Plan a slot")
                    }
                    OutlinedButton(onClick = { onCommand("start a ${d.plan.type.label.substringBefore(' ')} with music") }) {
                        Icon(Icons.Filled.MusicNote, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("With music")
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(
                    Modifier.weight(1f), Icons.AutoMirrored.Filled.DirectionsWalk, "Steps",
                    "%,d".format(d.stepsToday), "of %,d".format(d.stepGoal),
                    progress = (d.stepsToday.toFloat() / d.stepGoal).coerceIn(0f, 1f),
                )
                StatTile(
                    Modifier.weight(1f), Icons.Filled.Favorite, "Heart rate",
                    d.heart?.let { "${it.bpm}" } ?: "—",
                    d.heart?.let { h -> "bpm · ${time(h.atMillis)}" + (h.resting?.let { " · rest $it" } ?: "") } ?: "No reading today",
                    accent = AgentColors.Error,
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(
                    Modifier.weight(1f), Icons.Filled.Bedtime, "Sleep",
                    d.lastNight?.let { RecoveryModel.fmtHours(it.hours) } ?: "—",
                    d.lastNight?.let { n ->
                        val s = d.lastNightStages
                        listOfNotNull(
                            sourceLabel(n.source.name),
                            s?.score?.let { "score $it" },
                            s?.deepMinutes?.let { "${it / 60}h ${it % 60}m deep" },
                        ).joinToString(" · ")
                    } ?: "No data for last night",
                    onClick = onLogSleep,
                )
                StatTile(
                    Modifier.weight(1f), Icons.Filled.Whatshot, "This week",
                    "${d.weekly.cardioMinutes}", "of ${d.weekly.goal.cardioMinutes} cardio min",
                    progress = d.weekly.cardioFraction.toFloat().coerceIn(0f, 1f), accent = AgentColors.Warning,
                )
            }
        }
        item {
            SectionCard {
                Overline("WEEKLY GOAL · ${d.weekly.goal.label.uppercase()}")
                GoalBar("Cardio", d.weekly.cardioMinutes, d.weekly.goal.cardioMinutes, "min")
                GoalBar("Strength", d.weekly.strengthSessions, d.weekly.goal.strengthSessions, "sessions")
                Text("${d.weekly.daysLeft} day(s) left this week", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { WatchCard(d, onCommand) }
        item {
            Text(
                "General wellness guidance from your own activity and sleep data, not medical advice.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 24.dp), textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun WatchCard(d: HealthDashboard, onCommand: (String) -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Filled.Watch, AgentColors.Accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val w = d.watch
                Text(w?.name ?: d.strapName ?: "No watch connected", style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        w != null -> listOfNotNull(w.batteryPercent?.let { "Battery $it%" }, w.lastSyncMillis?.let { "synced ${time(it)}" }).joinToString(" · ").ifBlank { "Not synced yet" }
                        d.strapName != null -> "Heart-rate strap"
                        else -> "Connect a watch for heart rate and sleep"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (d.watch != null) FilledTonalButton(onClick = { onCommand("sync my watch") }) {
                Icon(Icons.Filled.Sync, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Sync")
            } else OutlinedButton(onClick = { onCommand("connect my watch") }) { Text("Connect") }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Trends

@Composable
private fun TrendsTab(d: HealthDashboard) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item {
            val avg = d.days.map { it.steps }.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.toInt()
            ChartCard("STEPS · LAST 7 DAYS", avg?.let { "%,d / day".format(it) } ?: "No steps recorded", "Goal %,d".format(d.stepGoal)) {
                BarChart(d.days.map { it.steps.toFloat() }, d.days.map { dayLabel(it.date) }, AgentColors.Accent, goal = d.stepGoal.toFloat())
            }
        }
        item {
            val rest = d.days.mapNotNull { it.restingHr }.lastOrNull()
            ChartCard("HEART RATE · DAILY RANGE", rest?.let { "Resting $it bpm" } ?: "Range from your watch", "bpm") {
                RangeChart(d.days.map { it.minHr?.toFloat() to it.maxHr?.toFloat() }, d.days.map { dayLabel(it.date) }, AgentColors.Error)
            }
        }
        item {
            val nights = d.days.mapNotNull { it.sleepHours }
            ChartCard("SLEEP · LAST 7 NIGHTS", nights.takeIf { it.isNotEmpty() }?.let { "Avg ${RecoveryModel.fmtHours(it.average())}" } ?: "No nights recorded", "Target 7h") {
                BarChart(d.days.map { (it.sleepHours ?: 0.0).toFloat() }, d.days.map { dayLabel(it.date) }, AgentColors.AccentBright, goal = 7f)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------------------------------------------------------------------------------------
// Food (AGENTOS_NUTRITION_PLAN.md Phase 6)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoodTab(d: HealthDashboard, onCommand: (String) -> Unit) {
    val f = d.food
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        if (f == null) {
            item { SectionCard { Text("Couldn't load today's food log.", style = MaterialTheme.typography.bodyMedium) } }
            return@LazyColumn
        }
        item {
            SectionCard {
                Overline("TODAY'S FOOD")
                val kcal = (f.eaten.kcal ?: 0.0).roundToInt()
                val t = f.target
                if (t != null) {
                    GoalBar("Energy", kcal, t.targetKcal.roundToInt(), "kcal")
                    GoalBar("Protein", (f.eaten.proteinG ?: 0.0).roundToInt(), t.proteinTargetG.roundToInt(), "g")
                } else {
                    Text("%,d kcal".format(kcal), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Add your ${f.missingProfile.joinToString(", ")} in Your profile (tap the greeting on the home screen) to get a daily target.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    listOfNotNull(
                        f.eaten.proteinG?.let { "Protein ${it.roundToInt()} g" }.takeIf { t == null },
                        f.eaten.carbsG?.let { "Carbs ${it.roundToInt()} g" },
                        f.eaten.fatG?.let { "Fat ${it.roundToInt()} g" },
                        f.eaten.sodiumMg?.let { "Sodium %,d mg".format(it.roundToInt()) },
                    ).joinToString(" · ").ifBlank { "Nothing logged yet today." },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (f.medicines.isNotEmpty()) {
                    Text("Advice accounts for: ${f.medicines.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { onCommand("what should I eat for dinner") }, label = { Text("What should I eat?") })
                AssistChip(onClick = { onCommand("take a photo of my meal") }, label = { Text("Photo my meal") })
                AssistChip(onClick = { onCommand("scan this food label") }, label = { Text("Scan a label") })
            }
        }
        if (f.advice.isNotBlank()) {
            item { SectionCard { Overline("SUGGESTIONS"); Text(f.advice, style = MaterialTheme.typography.bodyMedium) } }
        }
        item {
            val logged = f.days.filter { it.second > 0 }
            ChartCard(
                "CALORIES · LAST 7 DAYS",
                logged.takeIf { it.isNotEmpty() }?.let { "%,d / day".format(it.map { d -> d.second }.average().roundToInt()) } ?: "No meals logged",
                f.target?.let { "Target %,d".format(it.targetKcal.roundToInt()) } ?: "kcal",
            ) {
                BarChart(f.days.map { it.second.toFloat() }, f.days.map { dayLabel(it.first) }, AgentColors.Warning, goal = f.target?.targetKcal?.toFloat())
            }
        }
        item { Overline("MEALS TODAY") }
        if (f.meals.isEmpty()) {
            item { SectionCard { Text("No meals yet. Say \"I had 2 rotis and a katori of dal\", scan a label, or take a photo of your meal.", style = MaterialTheme.typography.bodyMedium) } }
        }
        items(f.meals.size) { i ->
            val m = f.meals[i]
            SectionCard {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text("${m.mealType.lowercase().replaceFirstChar { it.uppercase() }} · ${time(m.atMillis)}", style = MaterialTheme.typography.titleSmall)
                        Text(m.items, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${m.kcal.roundToInt()} kcal" + if (m.needsCheck) " · check the label reading" else "", style = MaterialTheme.typography.bodySmall, color = if (m.needsCheck) AgentColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    m.photoPath?.let { path ->
                        Spacer(Modifier.width(12.dp))
                        com.agentos.app.ui.screen.PhotoThumbnail(path) {}
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------------------------------------------------------------------------------------
// Workouts

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkoutsTab(d: HealthDashboard, onCommand: (String) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item {
            val active = d.active
            if (active != null) {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(active.startMillis) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
                val secs = ((now - active.startMillis) / 1000).coerceAtLeast(0)
                Card(colors = CardDefaults.cardColors(containerColor = AgentColors.Accent.copy(alpha = 0.16f)), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Overline("RECORDING · ${(active.type?.label ?: "workout").uppercase()}")
                        Text("%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Light)
                        Spacer(Modifier.height(12.dp))
                        // Ending a session is confirmed — a stray touch must never end someone's
                        // workout (one did, while testing this screen on 2026-11-06).
                        var confirmStop by remember { mutableStateOf(false) }
                        Button(onClick = { confirmStop = true }) { Icon(Icons.Filled.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop & save") }
                        if (confirmStop) androidx.compose.material3.AlertDialog(
                            onDismissRequest = { confirmStop = false },
                            title = { Text("End this ${active.type?.label ?: "workout"}?") },
                            text = { Text("It will be saved with its time, steps and heart rate.") },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmStop = false; onCommand("stop my workout") }) { Text("Stop & save") } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmStop = false }) { Text("Keep going") } },
                        )
                    }
                }
            } else {
                SectionCard {
                    Overline("START A WORKOUT")
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(WorkoutType.WALK, WorkoutType.RUN, WorkoutType.CYCLE, WorkoutType.STRENGTH, WorkoutType.YOGA, WorkoutType.SWIM).forEach { t ->
                            AssistChip(
                                onClick = { onCommand("start a ${t.label.substringBefore(' ')}") },
                                label = { Text(t.label.substringBefore(' ').replaceFirstChar { it.uppercase() }) },
                                leadingIcon = { Icon(iconFor(t), null, Modifier.size(AssistChipDefaults.IconSize)) },
                            )
                        }
                    }
                }
            }
        }
        item { Overline("LAST 30 DAYS · ${d.workouts.size} WORKOUT(S)") }
        if (d.workouts.isEmpty()) item {
            Text("No workouts yet — start one above, or say \"I did 30 minutes of yoga\".", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(d.workouts) { w -> WorkoutRowCard(w) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun WorkoutRowCard(w: WorkoutRow) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(iconFor(w.type), AgentColors.Accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${w.minutes}-min ${w.intensity?.name?.lowercase() ?: ""} ${w.type?.label ?: "workout"}".replace("  ", " "), style = MaterialTheme.typography.titleSmall)
                Text(
                    listOfNotNull(
                        SimpleDateFormat("EEE d MMM · h:mm a", Locale.getDefault()).format(Date(w.startMillis)),
                        w.steps?.takeIf { it > 0 }?.let { "%,d steps".format(it) },
                        w.avgHr?.let { "avg $it bpm" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(sourceLabel(w.source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Pieces

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogSleepSheet(onDismiss: () -> Unit, onLog: (Double) -> Unit) {
    var hours by remember { mutableFloatStateOf(7f) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        com.agentos.app.ui.theme.DarkSheetSystemBars()
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text("How long did you sleep?", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(RecoveryModel.fmtHours(hours.toDouble()), style = MaterialTheme.typography.displaySmall, color = AgentColors.Accent)
            Slider(value = hours, onValueChange = { hours = (it * 2).toInt() / 2f }, valueRange = 3f..12f, steps = 17)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { onLog(hours.toDouble()) }, modifier = Modifier.fillMaxWidth()) { Text("Log sleep") }
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) { content() }
    }
}

@Composable
private fun Overline(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = AgentColors.Accent, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun IconBadge(icon: ImageVector, tint: Color) {
    Box(Modifier.size(40.dp).background(tint.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun StatTile(
    modifier: Modifier, icon: ImageVector, label: String, value: String, caption: String,
    progress: Float? = null, accent: Color = AgentColors.Accent, onClick: (() -> Unit)? = null,
) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            if (progress != null) {
                Spacer(Modifier.height(10.dp))
                val p by animateFloatAsState(progress, tween(700), label = "tile")
                LinearProgressIndicator(progress = { p }, color = accent, trackColor = accent.copy(alpha = 0.15f), modifier = Modifier.fillMaxWidth().height(6.dp), strokeCap = StrokeCap.Round)
            }
        }
    }
    if (onClick != null) Card(onClick = onClick, colors = colors, modifier = modifier) { body() }
    else Card(colors = colors, modifier = modifier) { body() }
}

@Composable
private fun GoalBar(label: String, value: Int, target: Int, unit: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("$value / $target $unit", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        val p by animateFloatAsState((value.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f), tween(700), label = "goal")
        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(8.dp), strokeCap = StrokeCap.Round, trackColor = AgentColors.Accent.copy(alpha = 0.15f))
    }
}

@Composable
private fun ReadinessRing(score: Int, level: ReadinessLevel) {
    val color = when (level) { ReadinessLevel.READY -> AgentColors.Accent; ReadinessLevel.MODERATE -> AgentColors.Warning; ReadinessLevel.REST -> AgentColors.Error }
    val sweep by animateFloatAsState(score / 100f * 300f, tween(900), label = "ring")
    Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
            drawArc(color.copy(alpha = 0.15f), 120f, 300f, false, style = stroke)
            drawArc(color, 120f, sweep, false, style = stroke)
        }
        Text("$score", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ChartCard(title: String, headline: String, legend: String, chart: @Composable () -> Unit) {
    SectionCard {
        Overline(title)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(headline, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text(legend, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        chart()
    }
}

@Composable
private fun BarChart(values: List<Float>, labels: List<String>, color: Color, goal: Float? = null) {
    // Scale to the week's own data (a 7,000-step goal flattened low-step weeks to dots); the goal
    // line is drawn only when it's within reach of that scale.
    val dataMax = values.maxOrNull()?.takeIf { it > 0f }
    val max = when {
        dataMax == null -> goal ?: 1f
        goal != null && goal <= dataMax * 1.5f -> maxOf(dataMax, goal) * 1.1f
        else -> dataMax * 1.15f
    }
    val showGoal = goal != null && goal <= max
    val grow by animateFloatAsState(1f, tween(800), label = "bars")
    val goalColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val slot = size.width / values.size
            val barW = slot * 0.5f
            values.forEachIndexed { i, v ->
                val h = (v / max) * size.height * grow
                val x = slot * i + (slot - barW) / 2
                drawRoundRect(color.copy(alpha = 0.12f), Offset(x, 0f), Size(barW, size.height), CornerRadius(barW / 2))
                if (h > 0f) drawRoundRect(if (i == values.lastIndex) color else color.copy(alpha = 0.7f), Offset(x, size.height - h), Size(barW, h), CornerRadius(barW / 2))
            }
            goal?.takeIf { showGoal }?.let { g ->
                val y = size.height - (g / max) * size.height
                drawLine(goalColor.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
            }
        }
        DayLabels(labels)
    }
}

@Composable
private fun RangeChart(ranges: List<Pair<Float?, Float?>>, labels: List<String>, color: Color) {
    val all = ranges.flatMap { listOfNotNull(it.first, it.second) }
    if (all.isEmpty()) {
        Text("Wear your watch to see your daily heart-rate range here.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val lo = (all.min() - 10f).coerceAtLeast(30f)
    val hi = all.max() + 10f
    Column {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val slot = size.width / ranges.size
            val w = slot * 0.36f
            ranges.forEachIndexed { i, (a, b) ->
                if (a == null || b == null) return@forEachIndexed
                val x = slot * i + (slot - w) / 2
                val top = size.height - (b - lo) / (hi - lo) * size.height
                val bottom = size.height - (a - lo) / (hi - lo) * size.height
                drawRoundRect(color.copy(alpha = if (i == ranges.lastIndex) 1f else 0.7f), Offset(x, top), Size(w, (bottom - top).coerceAtLeast(w)), CornerRadius(w / 2))
            }
        }
        DayLabels(labels)
    }
}

@Composable
private fun DayLabels(labels: List<String>) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        labels.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
    }
}

private fun iconFor(t: WorkoutType?): ImageVector = when (t) {
    WorkoutType.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    WorkoutType.RUN, WorkoutType.HIIT -> Icons.AutoMirrored.Filled.DirectionsRun
    WorkoutType.CYCLE -> Icons.Filled.DirectionsBike
    WorkoutType.SWIM -> Icons.Filled.Pool
    WorkoutType.STRENGTH -> Icons.Filled.FitnessCenter
    WorkoutType.YOGA -> Icons.Filled.SelfImprovement
    else -> Icons.Filled.Whatshot
}

private fun levelLabel(l: ReadinessLevel) = when (l) {
    ReadinessLevel.READY -> "Ready to train"
    ReadinessLevel.MODERATE -> "Take it moderate"
    ReadinessLevel.REST -> "Rest & recover"
}

private fun sourceLabel(source: String) = when (source.uppercase()) {
    "TRACKER" -> "From your watch"
    "LOGGED" -> "Logged by you"
    "ESTIMATED" -> "Estimated from phone use"
    "RECORDED" -> "Recorded"
    "MANUAL" -> "Logged"
    else -> source.lowercase().replaceFirstChar { it.uppercase() }
}

private fun time(millis: Long) = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))
private fun dayLabel(date: java.time.LocalDate) = date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
