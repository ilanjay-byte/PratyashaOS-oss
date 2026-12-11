package com.agentos.app.ui.profile

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.agentos.app.data.AgentDatabase
import com.agentos.app.health.FitnessProfileStore
import com.agentos.app.nutrition.NutritionRepository
import com.agentos.app.profile.UserProfileStore
import com.agentos.app.ui.theme.AgentColors
import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.PrecautionFlag
import com.agentos.core.nutrition.BodyProfile
import com.agentos.core.nutrition.EnergyTarget
import com.agentos.core.nutrition.FoodPrecautions
import com.agentos.core.nutrition.Sex
import java.text.SimpleDateFormat
import java.time.Year
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** One confirmed medicine as the profile shows it. */
data class ProfileMedicine(val generic: String, val name: String, val drugClass: String, val until: Long, val uses: String)

/** Everything "Your profile" shows, loaded from the phone's own stores. */
data class ProfileData(
    val name: String?,
    val body: BodyProfile,
    val goal: FitnessGoal,
    val goalSet: Boolean,
    val target: EnergyTarget?,
    val medicines: List<ProfileMedicine>,
)

object ProfileLoader {
    suspend fun load(context: Context): ProfileData {
        val app = context.applicationContext
        val repo = NutritionRepository(app)
        val now = System.currentTimeMillis()
        val medicines = AgentDatabase.get(app).healthPrecautionDao().active(now).map { row ->
            val workout = row.flags.split(",").mapNotNull { f -> runCatching { PrecautionFlag.valueOf(f.trim()) }.getOrNull() }
            val food = FoodPrecautions.flagsFor(row.generic, row.drugClass)
            val uses = listOfNotNull("workouts".takeIf { workout.isNotEmpty() }, "food".takeIf { food.isNotEmpty() }).joinToString(" and ")
            ProfileMedicine(row.generic, row.displayName, row.drugClass, row.expiresAt, uses)
        }
        return ProfileData(
            name = UserProfileStore.load(app), body = repo.profile(), goal = FitnessProfileStore.goal(app),
            goalSet = FitnessProfileStore.isGoalSet(app), target = repo.target(now), medicines = medicines,
        )
    }
}

/**
 * Your profile — the phone owner's details, at the user level (not inside any one feature): name
 * for the greeting, body details and fitness goal for the energy target and workout plans, and the
 * medicines workout and food suggestions account for. Saving goes through the normal pipeline
 * (set_body_profile, the same tool as saying "I weigh 72 kg"); removing a medicine is the CONFIRM-
 * gated clear_health_precautions. All of it stays on this phone.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    lastOutcome: String?,
    busy: Boolean,
    onSave: (Map<String, String>) -> Unit,
    onRemoveMedicine: (generic: String, name: String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var data by remember { mutableStateOf<ProfileData?>(null) }
    val snackbar = remember { SnackbarHostState() }
    suspend fun reload() { data = runCatching { ProfileLoader.load(context) }.getOrNull() ?: data }
    LaunchedEffect(Unit) { reload() }
    val openedWith = remember { lastOutcome }
    LaunchedEffect(lastOutcome) { lastOutcome?.takeIf { it != openedWith }?.let { snackbar.showSnackbar(it); reload() } }
    LaunchedEffect(busy) { if (!busy) reload() }
    BackHandler(onBack = onClose)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Your profile", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { if (busy) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 12.dp), strokeWidth = 2.dp) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        val d = data
        if (d == null) {
            Column(Modifier.padding(padding).fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
            return@Scaffold
        }
        val year = Year.now().value
        var name by remember(d) { mutableStateOf(d.name.orEmpty()) }
        var weight by remember(d) { mutableStateOf(d.body.weightKg?.let { fmt(it) }.orEmpty()) }
        var height by remember(d) { mutableStateOf(d.body.heightCm?.roundToInt()?.toString().orEmpty()) }
        var age by remember(d) { mutableStateOf(d.body.ageIn(year)?.toString().orEmpty()) }
        var sex by remember(d) { mutableStateOf(d.body.sex) }
        var goal by remember(d) { mutableStateOf(d.goal) }
        val changed = name.trim() != d.name.orEmpty() || weight != (d.body.weightKg?.let { fmt(it) } ?: "") ||
            height != (d.body.heightCm?.roundToInt()?.toString() ?: "") || age != (d.body.ageIn(year)?.toString() ?: "") ||
            sex != d.body.sex || goal != d.goal

        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Section("ABOUT YOU") {
                    Field("Name", name, KeyboardType.Text) { name = it.take(40) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field("Weight", weight, KeyboardType.Decimal, Modifier.weight(1f), unit = "kg") { weight = it.filter { c -> c.isDigit() || c == '.' }.take(5) }
                        Field("Height", height, KeyboardType.Number, Modifier.weight(1f), unit = "cm") { height = it.filter(Char::isDigit).take(3) }
                        Field("Age", age, KeyboardType.Number, Modifier.weight(0.7f)) { age = it.filter(Char::isDigit).take(3) }
                    }
                    Text("Sex (for the energy formula)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Sex.entries.forEach { s -> FilterChip(selected = sex == s, onClick = { sex = s }, label = { Text(s.name.lowercase().replaceFirstChar { it.uppercase() }) }) }
                    }
                    Text("Fitness goal", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FitnessGoal.entries.forEach { g -> FilterChip(selected = goal == g, onClick = { goal = g }, label = { Text(g.label.replaceFirstChar { it.uppercase() }) }) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            onSave(buildMap {
                                put("name", name.trim())
                                weight.takeIf { it.isNotBlank() }?.let { put("weightKg", it) }
                                height.takeIf { it.isNotBlank() }?.let { put("heightCm", it) }
                                age.takeIf { it.isNotBlank() }?.let { put("age", it) }
                                sex?.let { put("sex", it.name) }
                                put("goal", goal.name)
                            })
                        },
                        enabled = changed && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Save") }
                    Text(
                        "You can also say it: \"I weigh 72 kg\", \"my name is Ilan\", \"set my goal to build strength\".",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            item {
                Section("YOUR DAILY TARGET") {
                    val t = d.target
                    if (t == null) {
                        Text("Add your ${d.body.missing().joinToString(", ")} to get a daily calorie and protein target.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text("%,d kcal · %d g protein".format(t.targetKcal.roundToInt(), t.proteinTargetG.roundToInt()), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(t.breakdown() + (t.adjustmentNote?.let { "; $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Grows with today's steps and workouts.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Section("MEDICINES SUGGESTIONS ACCOUNT FOR") {
                    if (d.medicines.isEmpty()) {
                        Text("None. A medicine is added when you approve its card after scanning a prescription.", style = MaterialTheme.typography.bodyMedium)
                    }
                    d.medicines.forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, style = MaterialTheme.typography.titleSmall)
                                Text("${m.drugClass} · used for ${m.uses.ifBlank { "nothing yet" }} · until ${day(m.until)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { onRemoveMedicine(m.generic, m.name) }, enabled = !busy) { Text("Remove", color = AgentColors.Error) }
                        }
                    }
                }
            }
            item { MissedCallAutoTextSection() }
            item {
                Text(
                    "Stored only on this phone. Suggestions are general guidance, not medical advice.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** "Text unknown missed callers" switch. Off by default: see MissedCallAutoResponder. */
@Composable
private fun MissedCallAutoTextSection() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(com.agentos.app.telephony.AutoTextSettings.isEnabled(context)) }
    Section("MISSED CALLS") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Text unknown missed callers", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Sends \"${com.agentos.app.telephony.MissedCallAutoResponder.MESSAGE}\" to Indian mobile numbers that aren't saved contacts. " +
                        "Each number once, at most ${com.agentos.app.telephony.MissedCallAutoResponder.DAILY_CAP} a day.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = on,
                onCheckedChange = { on = it; com.agentos.app.telephony.AutoTextSettings.setEnabled(context, it) },
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = AgentColors.Accent, modifier = Modifier.padding(bottom = 8.dp))
            content()
        }
    }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType, modifier: Modifier = Modifier.fillMaxWidth(), unit: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, label = { Text(label, maxLines = 1) },
        suffix = unit?.let { u -> { Text(u) } },
        keyboardOptions = KeyboardOptions(keyboardType = type), modifier = modifier,
    )
}

private fun fmt(v: Double) = if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.1f".format(Locale.ROOT, v)

private fun day(millis: Long) = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(millis))
