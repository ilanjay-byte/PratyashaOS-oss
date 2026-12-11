package com.agentos.app.ui.map

import android.content.Context
import android.graphics.drawable.GradientDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.agentos.app.travel.LatLng
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

/** A pin on the map. [kind] picks its colour. */
data class MapPin(val position: LatLng, val title: String, val kind: Kind, val id: String = title) {
    enum class Kind { ME, PLACE, PARKING, FREQUENT, DESTINATION }
}

private const val MAX_TILE_ZOOM = 19.0
private const val MAX_FRAME_ZOOM = 17.0

private fun Context.initOsm() {
    Configuration.getInstance().apply {
        // OSM's tile policy asks for a real app identifier.
        userAgentValue = "AgentOS/${packageName}"
        osmdroidBasePath = File(cacheDir, "osmdroid")
        osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
    }
}

private fun pinColor(kind: MapPin.Kind): Int = when (kind) {
    MapPin.Kind.ME -> Color(0xFF64FFDA)
    MapPin.Kind.PLACE -> Color(0xFF00C2CB)
    MapPin.Kind.PARKING -> Color(0xFFFFB347)
    MapPin.Kind.FREQUENT -> com.agentos.app.ui.theme.AgentColors.Violet
    MapPin.Kind.DESTINATION -> Color(0xFFFF6B6B)
}.toArgb()

private fun dot(context: Context, color: Int, sizeDp: Int): GradientDrawable = GradientDrawable().apply {
    val px = (sizeDp * context.resources.displayMetrics.density).toInt()
    shape = GradientDrawable.OVAL
    setColor(color)
    setStroke((3 * context.resources.displayMetrics.density).toInt(), android.graphics.Color.WHITE)
    setSize(px, px)
}

/** Your position: a bright dot inside a translucent halo, distinct from place pins. */
private fun meDot(context: Context): android.graphics.drawable.Drawable {
    val d = context.resources.displayMetrics.density
    val halo = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x5564FFDA); setSize((34 * d).toInt(), (34 * d).toInt()) }
    val core = dot(context, pinColor(MapPin.Kind.ME), 16)
    return android.graphics.drawable.LayerDrawable(arrayOf(halo, core)).apply {
        val inset = ((34 - 16) / 2 * d).toInt()
        setLayerInset(1, inset, inset, inset, inset)
    }
}

/**
 * OpenStreetMap through osmdroid (Apache-2.0), in AgentOS's dark theme (tiles colour-inverted).
 * Shows [pins] and an optional [route]; frames everything on first layout and whenever the
 * content changes. [onPinTap] gets the tapped pin.
 */
@Composable
fun OsmMap(
    pins: List<MapPin>,
    modifier: Modifier = Modifier,
    route: List<LatLng> = emptyList(),
    /** Other routes, drawn thinner and grey under [route]. */
    altRoutes: List<List<LatLng>> = emptyList(),
    onPinTap: (MapPin) -> Unit = {},
    /** What to fit in view; defaults to every pin and the route. */
    frame: List<LatLng>? = null,
) {
    val context = LocalContext.current
    val mapView = remember {
        context.initOsm()
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            overlayManager.tilesOverlay.setColorFilter(DARK_TILES)
            isTilesScaledToDpi = true
            minZoomLevel = 3.0
            // OSM's standard tiles stop at zoom 19; past it osmdroid has nothing to draw and
            // shows grey "loading" squares (F34, 2026-12-04).
            maxZoomLevel = MAX_TILE_ZOOM
            controller.setZoom(14.0)
        }
    }
    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose { mapView.onPause(); mapView.onDetach() }
    }
    // osmdroid draws past its own bounds; clip so it can't cover the views around it.
    AndroidView(factory = { mapView }, modifier = modifier.then(androidx.compose.ui.Modifier.clipToBounds()), update = { map ->
        map.overlays.clear()
        altRoutes.filter { it.size >= 2 }.forEach { alt ->
            map.overlays += Polyline(map).apply {
                setPoints(alt.map { GeoPoint(it.lat, it.lng) })
                outlinePaint.color = Color(0xFF8892B0).copy(alpha = 0.75f).toArgb()
                outlinePaint.strokeWidth = 7f * context.resources.displayMetrics.density / 2
                outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
            }
        }
        if (route.size >= 2) {
            map.overlays += Polyline(map).apply {
                setPoints(route.map { GeoPoint(it.lat, it.lng) })
                outlinePaint.color = Color(0xFF00C2CB).toArgb()
                outlinePaint.strokeWidth = 12f * context.resources.displayMetrics.density / 2
                outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
            }
        }
        // "You" last, so it's never hidden under a nearby place's pin.
        pins.sortedBy { if (it.kind == MapPin.Kind.ME) 1 else 0 }.forEach { pin ->
            map.overlays += Marker(map).apply {
                position = GeoPoint(pin.position.lat, pin.position.lng)
                title = pin.title
                icon = if (pin.kind == MapPin.Kind.ME) meDot(context) else dot(context, pinColor(pin.kind), if (pin.kind == MapPin.Kind.DESTINATION) 20 else 16)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> onPinTap(pin); true }
            }
        }
        val points = (frame ?: (route + altRoutes.flatten() + pins.map { it.position })).map { GeoPoint(it.lat, it.lng) }
        map.post {
            when {
                points.size >= 2 -> runCatching {
                    map.zoomToBoundingBox(BoundingBox.fromGeoPointsSafe(points).increaseByScale(1.25f), false, (48 * context.resources.displayMetrics.density).toInt())
                    // Pins a few metres apart (you, standing at Home) would otherwise frame at
                    // street-furniture zoom: keep enough of the neighbourhood to be a map.
                    if (map.zoomLevelDouble > MAX_FRAME_ZOOM) map.controller.setZoom(MAX_FRAME_ZOOM)
                }
                points.size == 1 -> { map.controller.setZoom(15.5); map.controller.setCenter(points.first()) }
            }
        }
        map.invalidate()
    })
}

/**
 * Standard OSM tiles turned into a dark map in AgentOS's palette: greyscale, inverted, then
 * tinted toward navy (a plain invert made land brown). Text and roads stay legible as light grey.
 */
private val DARK_TILES: android.graphics.ColorMatrixColorFilter = run {
    fun row(scale: Float, offset: Float) = floatArrayOf(-0.299f * scale, -0.587f * scale, -0.114f * scale, 0f, 255f * scale + offset)
    android.graphics.ColorMatrixColorFilter(
        android.graphics.ColorMatrix(row(0.62f, 4f) + row(0.70f, 10f) + row(0.82f, 22f) + floatArrayOf(0f, 0f, 0f, 1f, 0f)),
    )
}
