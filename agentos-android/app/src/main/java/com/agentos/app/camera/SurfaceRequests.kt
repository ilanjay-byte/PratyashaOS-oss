package com.agentos.app.camera

import com.agentos.app.gallery.Album
import com.agentos.core.camera.CameraMode
import com.agentos.core.camera.Lens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * AGENTOS_CAMERA_PLAN.md — how a tool (or another surface) asks AgentOSScreen to show the
 * full-screen Camera or Gallery. Same "singleton state the screen collects" shape as
 * NowPlayingRegistry; executors can't own Compose state.
 */
object SurfaceRequests {
    data class CameraRequest(val mode: CameraMode, val lens: Lens, val notice: String? = null, val id: Long = System.nanoTime())
    data class GalleryRequest(val album: Album, val id: Long = System.nanoTime())

    private val _camera = MutableStateFlow<CameraRequest?>(null)
    val camera: StateFlow<CameraRequest?> = _camera
    private val _gallery = MutableStateFlow<GalleryRequest?>(null)
    val gallery: StateFlow<GalleryRequest?> = _gallery

    fun openCamera(mode: CameraMode = CameraMode.PHOTO, lens: Lens = Lens.MAIN, notice: String? = null) {
        _camera.value = CameraRequest(mode, lens, notice)
    }

    fun closeCamera() { _camera.value = null }

    fun openGallery(album: Album = Album.ALL) { _gallery.value = GalleryRequest(album) }

    fun closeGallery() { _gallery.value = null }

    // Health section and maps (Material 3 screens, 2026-11-06).
    data class HealthRequest(val tab: Int = 0, val id: Long = System.nanoTime())
    data class PlacesRequest(val id: Long = System.nanoTime())
    data class ProfileRequest(val id: Long = System.nanoTime())
    /** A trip to preview: destination, and when the user must arrive (a leave-now card's event). */
    data class TripRequest(val lat: Double, val lng: Double, val label: String, val arriveByMillis: Long? = null, val id: Long = System.nanoTime())

    /**
     * Text to submit as if typed on the home screen — real classifier, planner and confirm
     * sheets, nothing auto-approved. Only the debug receiver's TYPE action sends it (testing
     * compounds while the browser covers the input bar).
     */
    val typed = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

    private val _health = MutableStateFlow<HealthRequest?>(null)
    val health: StateFlow<HealthRequest?> = _health
    private val _profile = MutableStateFlow<ProfileRequest?>(null)
    val profile: StateFlow<ProfileRequest?> = _profile
    private val _places = MutableStateFlow<PlacesRequest?>(null)
    val places: StateFlow<PlacesRequest?> = _places
    private val _trip = MutableStateFlow<TripRequest?>(null)
    val trip: StateFlow<TripRequest?> = _trip

    fun openHealth(tab: Int = 0) { _health.value = HealthRequest(tab) }
    fun closeHealth() { _health.value = null }
    fun openPlaces() { _places.value = PlacesRequest() }
    fun openProfile() { _profile.value = ProfileRequest() }
    fun closeProfile() { _profile.value = null }
    fun closePlaces() { _places.value = null }
    fun openTrip(lat: Double, lng: Double, label: String, arriveByMillis: Long? = null) { _trip.value = TripRequest(lat, lng, label, arriveByMillis) }
    fun closeTrip() { _trip.value = null }

    // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser. [url] null just shows it (the start
    // page, or whatever tab was open); [newTab] opens the URL beside the current page.
    data class BrowserRequest(val url: String?, val newTab: Boolean = false, val id: Long = System.nanoTime())

    private val _browser = MutableStateFlow<BrowserRequest?>(null)
    val browser: StateFlow<BrowserRequest?> = _browser
    fun openBrowser(url: String? = null, newTab: Boolean = false) { _browser.value = BrowserRequest(url, newTab) }
    fun closeBrowser() { _browser.value = null }
    val isBrowserOpen: Boolean get() = _browser.value != null
}
