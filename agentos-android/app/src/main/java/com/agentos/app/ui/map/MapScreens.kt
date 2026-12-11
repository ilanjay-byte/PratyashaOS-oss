package com.agentos.app.ui.map

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Warning
import com.agentos.app.travel.GoogleMapsHandoff
import com.agentos.core.travel.TripInsights
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.agentos.app.camera.SurfaceRequests
import com.agentos.app.travel.LatLng
import com.agentos.app.travel.distanceMeters
import com.agentos.app.ui.theme.AgentColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Trip preview (Material 3): full-screen map with every route (the chosen one in teal), and a
 * bottom sheet with traffic insights — drive time against usual, the slowest stretch, the route
 * options, predicted drive times for leaving later, and leave-by for a deadline. "Navigate in
 * Google Maps" hands the chosen route to Google Maps (steered with a waypoint for an
 * alternative); "Live traffic" opens Google Maps' traffic layer. Nothing leaves AgentOS before a tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripPreviewScreen(request: SurfaceRequests.TripRequest, onClose: () -> Unit) {
    val context = LocalContext.current
    val destination = LatLng(request.lat, request.lng)
    var fix by remember { mutableStateOf<MyFix?>(null) }
    val origin = fix?.position
    var locating by remember { mutableStateOf(true) }
    var plan by remember { mutableStateOf<TripPlan?>(null) }
    var failed by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(0) }
    LaunchedEffect(request.id) {
        // A fresh GPS fix, not the background service's Wi-Fi/cell estimate.
        fix = PlacesData.freshFix(context)
        locating = false
        val o = fix?.position ?: run { failed = true; return@LaunchedEffect }
        plan = TripPlanner.plan(context, o, destination, request.label.ifBlank { "Your destination" }, request.arriveByMillis)
        failed = plan == null
    }
    BackHandler(onBack = onClose)
    val sheet = rememberBottomSheetScaffoldState()
    val zone = remember { java.time.ZoneId.systemDefault() }

    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = 340.dp,
        sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetContent = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp).padding(bottom = 32.dp),
            ) {
                Text(request.label.ifBlank { "Destination" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                val p = plan
                when {
                    p != null -> {
                        val r = p.routes.getOrElse(chosen) { p.fastest }.option
                        val mins = TripInsights.minutes(r.travelSeconds)
                        Text(
                            "${TripInsights.fmt(mins)} · ${PlacesData.formatDistance(r.lengthMeters.toDouble())}" + (r.via?.let { " · via $it" } ?: ""),
                            style = MaterialTheme.typography.titleMedium, color = AgentColors.Accent,
                        )
                        fix?.let { Text("From your location · ${it.label}", style = MaterialTheme.typography.bodySmall, color = if (it.precise) MaterialTheme.colorScheme.onSurfaceVariant else AgentColors.Warning) }
                        Spacer(Modifier.height(12.dp))
                        // Traffic insight chips.
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val vs = TripInsights.vsUsualMinutes(r)
                            val heavy = (vs ?: 0) >= TripInsights.USUAL_MARGIN_MIN
                            val label = when {
                                !p.trafficAware -> "Traffic estimate"
                                vs == null -> "Live traffic"
                                heavy -> "+${TripInsights.fmt(vs)} vs usual"
                                vs <= -TripInsights.USUAL_MARGIN_MIN -> "Lighter than usual"
                                else -> "Usual traffic"
                            }
                            AssistChip(
                                onClick = {}, label = { Text(label) },
                                leadingIcon = { Icon(Icons.Filled.Traffic, null, Modifier.size(AssistChipDefaults.IconSize), tint = if (heavy) AgentColors.Warning else AgentColors.AccentBright) },
                            )
                            r.jams.filter { it.delaySeconds >= 60 }.maxByOrNull { it.delaySeconds }?.let { j ->
                                AssistChip(
                                    onClick = {}, label = { Text("${TripInsights.fmt(TripInsights.minutes(j.delaySeconds))} hold-up" + (j.road?.let { " · $it" } ?: "")) },
                                    leadingIcon = { Icon(Icons.Filled.Warning, null, Modifier.size(AssistChipDefaults.IconSize), tint = AgentColors.Warning) },
                                )
                            }
                            request.arriveByMillis?.let { arrive ->
                                val latest = TripInsights.latestDeparture(p.departures, arrive)
                                AssistChip(
                                    onClick = {},
                                    label = { Text(latest?.let { "Leave by ${TripInsights.clock(it.departMillis, zone)}" } ?: "Leave now — running late") },
                                    leadingIcon = { Icon(Icons.Filled.Schedule, null, Modifier.size(AssistChipDefaults.IconSize), tint = if (latest == null) AgentColors.Error else AgentColors.AccentBright) },
                                )
                            }
                        }
                        if (p.routes.size > 1) {
                            SheetKicker("Routes")
                            p.routes.forEachIndexed { i, route ->
                                RouteRow(route.option, fastest = p.fastest.option, selected = i == chosen) { chosen = i }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        if (p.departures.size > 1) {
                            SheetKicker("When to leave")
                            DepartureBars(p.departures, request.arriveByMillis, zone)
                        }
                    }
                    failed -> Text(
                        if (origin == null) "Waiting for your location — open AgentOS outdoors or with location on." else "Couldn't get a route right now.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                        Text(if (locating) "Getting your exact location…" else "Checking traffic and routes…")
                    }
                }
                Spacer(Modifier.height(20.dp))
                val googleMaps = remember { GoogleMapsHandoff.installed(context) }
                Button(
                    onClick = {
                        val p = plan
                        val via = if (p != null && chosen > 0) p.routes.getOrNull(chosen)?.let { TripPlanner.steerPoint(it, p.fastest) } else null
                        GoogleMapsHandoff.navigate(context, destination, request.label, via)
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Icon(Icons.Filled.Navigation, null); Spacer(Modifier.width(8.dp)); Text(if (googleMaps) "Navigate in Google Maps" else "Start navigation") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { GoogleMapsHandoff.liveTraffic(context, origin ?: destination, if (origin != null) destination else null) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Icon(Icons.Filled.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Live traffic map") }
                androidx.compose.material3.TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            val routes = plan?.routes.orEmpty()
            OsmMap(
                pins = listOfNotNull(origin?.let { MapPin(it, "You", MapPin.Kind.ME) }, MapPin(destination, request.label, MapPin.Kind.DESTINATION)),
                route = routes.getOrNull(chosen)?.points.orEmpty(),
                altRoutes = routes.filterIndexed { i, _ -> i != chosen }.map { it.points },
                modifier = Modifier.fillMaxSize(),
            )
            FilledIconButton(
                onClick = onClose,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.statusBarsPadding().padding(12.dp),
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        }
    }
}

@Composable
private fun SheetKicker(text: String) {
    Spacer(Modifier.height(20.dp))
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = AgentColors.Accent, letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp))
    Spacer(Modifier.height(10.dp))
}

/** One route option: drive time, the road it follows, distance, and how it compares. */
@Composable
private fun RouteRow(r: com.agentos.core.travel.RouteOption, fastest: com.agentos.core.travel.RouteOption, selected: Boolean, onClick: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) AgentColors.Accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (selected) 1.5.dp else 0.5.dp, if (selected) AgentColors.Accent else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.via?.let { "via $it" } ?: "Route", style = MaterialTheme.typography.titleSmall, maxLines = 1)
            val delay = TripInsights.minutes(r.delaySeconds)
            Text(
                PlacesData.formatDistance(r.lengthMeters.toDouble()) + if (delay >= 2) " · $delay min traffic delay" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(TripInsights.fmt(TripInsights.minutes(r.travelSeconds)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val d = TripInsights.minutes(r.travelSeconds - fastest.travelSeconds)
            Text(if (r === fastest || d <= 0) "Fastest" else "+$d min", style = MaterialTheme.typography.labelSmall, color = if (r === fastest || d <= 0) AgentColors.AccentBright else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Predicted drive time for each start time as a small bar chart; the best start is highlighted. */
@Composable
private fun DepartureBars(departures: List<com.agentos.core.travel.DepartureOption>, arriveBy: Long?, zone: java.time.ZoneId) {
    val best = (arriveBy?.let { TripInsights.latestDeparture(departures, it) } ?: TripInsights.bestDeparture(departures))
    val first = departures.minBy { it.departMillis }
    Text(
        when {
            arriveBy != null && best == null -> "Even leaving now you'd arrive after ${TripInsights.clock(arriveBy, zone)}."
            arriveBy != null -> "Leave by ${TripInsights.clock(best!!.departMillis, zone)} to arrive ${TripInsights.ARRIVAL_BUFFER_MIN} min before ${TripInsights.clock(arriveBy, zone)}."
            best != null && best !== first -> "Leave at ${TripInsights.clock(best.departMillis, zone)} — ${TripInsights.minutes(first.travelSeconds - best.travelSeconds)} min quicker than now."
            TripInsights.maxSavingMinutes(departures) >= 2 -> "Leave now — waiting saves ${TripInsights.maxSavingMinutes(departures)} min at most."
            else -> "Now is the quickest time to leave."
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(12.dp))
    val max = departures.maxOf { it.travelSeconds }.toFloat()
    Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        departures.sortedBy { it.departMillis }.forEach { d ->
            val isBest = d === best
            val late = arriveBy != null && d.arriveMillis > arriveBy - TripInsights.ARRIVAL_BUFFER_MIN * 60_000L
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${TripInsights.minutes(d.travelSeconds)}", style = MaterialTheme.typography.labelSmall, color = if (isBest) AgentColors.AccentBright else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                // Height from zero, so a 1-minute difference looks like one; the numbers carry detail.
                val frac = (d.travelSeconds / max).coerceIn(0.15f, 1f)
                Box(
                    Modifier.fillMaxWidth().height((60 * frac).dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        .background(
                            when {
                                isBest -> AgentColors.Accent
                                late -> AgentColors.Error.copy(alpha = 0.45f)
                                else -> MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (d === departures.minBy { it.departMillis }) "Now" else java.text.SimpleDateFormat("h:mm", Locale.getDefault()).format(Date(d.departMillis)),
                    style = MaterialTheme.typography.labelSmall, maxLines = 1,
                )
            }
        }
    }
    Text("Minutes of driving if you leave at each time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Places (Material 3): a map of saved places, the parking spot and frequently visited spots, with
 * a list underneath; tapping one opens its trip preview.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlacesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<PlaceItem>?>(null) }
    var fix by remember { mutableStateOf<MyFix?>(null) }
    var locating by remember { mutableStateOf(true) }
    var refixKey by remember { mutableStateOf(0) }
    var reloadKey by remember { mutableStateOf(0) }
    var editing by remember { mutableStateOf<PlaceItem?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reloadKey) { if (reloadKey > 0) items = runCatching { PlacesData.load(context, fix?.position) }.getOrDefault(emptyList()) }
    val me = fix?.position
    LaunchedEffect(refixKey) {
        locating = true
        fix = PlacesData.freshFix(context)
        locating = false
        items = runCatching { PlacesData.load(context, fix?.position) }.getOrDefault(emptyList())
    }
    BackHandler(onBack = onClose)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Places") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (locating) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { refixKey++ }) { Icon(Icons.Filled.MyLocation, "Update my location") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val list = items.orEmpty()
            fix?.let {
                Text(
                    "You: ${it.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (it.precise) MaterialTheme.colorScheme.onSurfaceVariant else AgentColors.Warning,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            OsmMap(
                pins = listOfNotNull(me?.let { MapPin(it, "You", MapPin.Kind.ME) }) + list.map { MapPin(it.position, it.title, it.kind) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                onPinTap = { pin -> if (pin.kind != MapPin.Kind.ME) SurfaceRequests.openTrip(pin.position.lat, pin.position.lng, pin.title) },
                // Frame where you are and what's nearby; a spot in another country (an old
                // parking pin was 8,000 km away) shouldn't zoom the map out to a continent.
                frame = me?.let { here -> listOf(here) + list.map { it.position }.filter { it.distanceMeters(here) <= 100_000.0 } },
            )
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
                when {
                    items == null -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    list.isEmpty() -> item {
                        Text(
                            "No places yet. Say \"save this place as home\" wherever you are, or \"save my parking spot\" after parking.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                items(list) { place ->
                    ListItem(
                        modifier = Modifier.clickable { editing = place },
                        headlineContent = { Text(place.title) },
                        supportingContent = { Text(place.subtitle, maxLines = 2) },
                        leadingContent = { PinBadge(iconFor(place.kind), colorFor(place.kind)) },
                        trailingContent = {
                            FilledIconButton(onClick = { SurfaceRequests.openTrip(place.position.lat, place.position.lng, place.title) }) {
                                Icon(Icons.Filled.DirectionsCar, "Route to ${place.title}")
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                    )
                }
                if (me == null) item {
                    Text("Your location isn't available yet, so distances aren't shown.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                }
            }
        }
    }

    editing?.let { place ->
        PlaceSheet(
            place = place,
            onDismiss = { editing = null },
            onSave = { name ->
                editing = null
                scope.launch {
                    PlacesData.saveName(context, place.position, name, place.label)
                    reloadKey++
                    snackbar.showSnackbar("Saved as \u201C$name\u201D — say \u201Cnavigate to ${name.lowercase()}\u201D anytime")
                }
            },
            onRemove = {
                editing = null
                scope.launch {
                    if (place.kind == MapPin.Kind.PARKING) com.agentos.app.proactive.ParkingSpotStore.clear(context)
                    else place.label?.let { PlacesData.removeName(context, it) }
                    reloadKey++
                    snackbar.showSnackbar(if (place.kind == MapPin.Kind.PARKING) "Parking spot forgotten" else "Removed \u201C${place.title}\u201D")
                }
            },
        )
    }
}

private val QUICK_NAMES = listOf("Home", "Office", "Gym", "School", "College")

/** Name a frequent spot (or rename/remove a saved one, forget the parking spot). */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PlaceSheet(place: PlaceItem, onDismiss: () -> Unit, onSave: (String) -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    var area by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf(place.label?.replaceFirstChar { it.uppercase() } ?: "") }
    LaunchedEffect(place) { area = com.agentos.app.travel.GeocodingConnector.get(context).areaName(place.position) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        com.agentos.app.ui.theme.DarkSheetSystemBars()
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text(
                when (place.kind) { MapPin.Kind.FREQUENT -> "Name this place"; MapPin.Kind.PARKING -> "Parking spot"; else -> "Edit place" },
                style = MaterialTheme.typography.titleLarge,
            )
            Text(area ?: "Looking up the area…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (place.kind != MapPin.Kind.PARKING) {
                Spacer(Modifier.height(16.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QUICK_NAMES.forEach { q ->
                        androidx.compose.material3.FilterChip(selected = name.equals(q, ignoreCase = true), onClick = { name = q }, label = { Text(q) })
                    }
                }
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it.take(30) }, singleLine = true,
                    label = { Text("Or type a name") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Save") }
            }
            if (place.kind != MapPin.Kind.FREQUENT) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onRemove, modifier = Modifier.fillMaxWidth()) {
                    Text(if (place.kind == MapPin.Kind.PARKING) "Forget parking spot" else "Remove this place", color = AgentColors.Error)
                }
            }
        }
    }
}

@Composable
private fun PinBadge(icon: ImageVector, tint: Color) {
    Box(Modifier.size(40.dp).background(tint.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

private fun iconFor(kind: MapPin.Kind) = when (kind) {
    MapPin.Kind.PARKING -> Icons.Filled.LocalParking
    MapPin.Kind.FREQUENT -> Icons.Filled.Whatshot
    MapPin.Kind.ME -> Icons.Filled.MyLocation
    else -> Icons.Filled.Place
}

private fun colorFor(kind: MapPin.Kind) = when (kind) {
    MapPin.Kind.PARKING -> AgentColors.Warning
    MapPin.Kind.FREQUENT -> AgentColors.Violet
    else -> AgentColors.Accent
}


private fun formatMinutes(m: Int) = if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
private fun clock(ms: Long) = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ms))
