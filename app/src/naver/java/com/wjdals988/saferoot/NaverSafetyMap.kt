package com.wjdals988.saferoot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import androidx.compose.ui.graphics.toArgb
import com.naver.maps.geometry.LatLng
import com.naver.maps.geometry.LatLngBounds
import com.naver.maps.map.CameraPosition
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMap
import com.naver.maps.map.NaverMapOptions
import com.naver.maps.map.NaverMapSdk
import com.naver.maps.map.clustering.Clusterer
import com.naver.maps.map.clustering.ClusteringKey
import com.naver.maps.map.clustering.DefaultThresholdStrategy
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.Overlay
import com.naver.maps.map.overlay.OverlayImage
import com.naver.maps.map.overlay.PathOverlay
import com.naver.maps.map.overlay.PolylineOverlay
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RouteOptions
import com.wjdals988.saferoot.routing.RoutePoint
import java.util.Locale
import kotlin.math.roundToInt

// NAVER uses 256 dp tiles at zoom zero. The app's MapLibre zoom uses 512 dp tiles.
private const val NAVER_ZOOM_OFFSET = 1.0
private const val INITIAL_LOAD_TIMEOUT_MILLIS = 15_000L

internal fun createNaverMapView(context: Context, clientId: String): MapView {
    NaverMapSdk.getInstance(context).client = NaverMapSdk.NcpKeyClient(clientId)
    return MapView(
        context,
        NaverMapOptions()
            .locale(Locale.KOREA)
            .camera(CameraPosition(CITY_CENTER.toNaverPoint(), CITY_ZOOM + NAVER_ZOOM_OFFSET))
            .mapType(NaverMap.MapType.Basic)
            .nightModeEnabled(false)
            .minZoom(8.0 + NAVER_ZOOM_OFFSET)
            .maxZoom(19.0 + NAVER_ZOOM_OFFSET)
            .indoorEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
            .compassEnabled(false)
            .zoomControlEnabled(false)
            .locationButtonEnabled(false)
            .indoorLevelPickerEnabled(false)
            .useTextureView(true),
    )
}

internal class NaverSafetyMap(
    override val view: MapView,
    private val restoreCamera: Boolean,
    restoredRequest: Long?,
    private val onProviderUnavailable: (NaverMapFailure) -> Unit,
) : MapSurface {
    override val attribution: String? = null
    override var basemapState: BasemapState = BasemapState.LOADING
        private set
    override var appliedCameraRequest: Long? = restoredRequest
        private set
    override var onViewport: (Viewport) -> Unit = {}
    override var onTap: (RoutePoint, String?) -> Unit = { _, _ -> }
    override var onBasemapState: (BasemapState) -> Unit = {}
    override var onManualMove: () -> Unit = {}

    private val density = view.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val sdk = NaverMapSdk.getInstance(view.context.applicationContext)
    private val previousAuthListener = sdk.onAuthFailedListener
    private val authListener = NaverMapSdk.OnAuthFailedListener { error ->
        val reason = when (error.errorCode) {
            "401" -> NaverMapFailure.AUTHORIZATION
            "429" -> NaverMapFailure.QUOTA_OR_SERVICE
            "800" -> NaverMapFailure.CLIENT_MISSING
            else -> NaverMapFailure.AUTH_OTHER
        }
        handler.post { unavailable(reason) }
    }
    private val loadTimeout = Runnable {
        if (loadingWhileVisible()) unavailable(NaverMapFailure.INITIAL_LOAD_TIMEOUT)
    }
    private val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
        if (right - left != oldR - oldL || bottom - top != oldB - oldT) {
            applyCamera()
            syncViewport()
            armLoadTimeout()
        }
    }

    private var map: NaverMap? = null
    private var clusterer: Clusterer<SiteKey>? = null
    private var clusteredSites = emptyMap<String, SiteKey>()
    private val clusterImages = LruCache<Int, OverlayImage>(64)
    private val facilityImages by lazy {
        FacilityType.entries.associateWith { type -> OverlayImage.fromBitmap(facilityBitmap(type, px(36f))) }
    }
    private val positionMarkers by lazy {
        PositionMarker.entries.map { marker ->
            Marker(OverlayImage.fromBitmap(positionMarkerBitmap(marker, px(28f)))).apply {
                val anchorY = if (marker == PositionMarker.CURRENT) 0.5f else 27f / 28f
                anchor = PointF(0.5f, anchorY)
                width = px(28f)
                height = width
                zIndex = 10 + marker.ordinal
                isForceShowIcon = true
            }
        }
    }
    private val routeOverlays = mutableListOf<Overlay>()
    private var facilities = emptyList<Facility>()
    private var routes: RouteOptions? = null
    private var alternativeSelected = false
    private var positions = listOf<RoutePoint?>(null, null, null, null)
    private var request: CameraRequest? = null
    private var fittedSize: Pair<Int, Int>? = null
    private var nightMode = false
    private var destroyed = false
    private var resumed = false
    private var movingByGesture = false

    fun create(savedState: Bundle?) {
        sdk.onAuthFailedListener = authListener
        view.onCreate(savedState)
        // NAVER's logo remains accessible, along with the SDK's linked map notices.
        view.addOnLayoutChangeListener(layoutListener)
        view.getMapAsync { current ->
            if (destroyed || basemapState == BasemapState.UNAVAILABLE) return@getMapAsync
            map = current
            applyMapTheme(current)
            if (!restoreCamera) {
                current.moveCamera(CameraUpdate.scrollAndZoomTo(CITY_CENTER.toNaverPoint(), CITY_ZOOM + NAVER_ZOOM_OFFSET))
            }
            current.addOnCameraChangeListener { reason, _ ->
                if (reason == CameraUpdate.REASON_GESTURE && !movingByGesture) {
                    movingByGesture = true
                    onManualMove()
                }
            }
            current.addOnCameraIdleListener {
                movingByGesture = false
                syncViewport()
            }
            current.onMapClickListener = NaverMap.OnMapClickListener { _, location -> onTap(location.toRoutePoint(), null) }
            current.addOnLoadListener { markOnline() }
            current.addOnMapRenderedListener { fullyRendered, _ ->
                if (fullyRendered && current.isLoaded) markOnline()
            }
            clusterer = createClusterer(current)
            updateFacilities()
            updateRoutes()
            updatePositions()
            applyCamera()
            syncViewport()
            if (current.isLoaded) markOnline()
        }
    }

    override fun render(
        facilities: List<Facility>,
        routes: RouteOptions?,
        alternative: Boolean,
        start: RoutePoint?,
        end: RoutePoint?,
        position: RoutePoint?,
        selection: RoutePoint?,
        request: CameraRequest?,
    ) {
        if (this.facilities !== facilities) {
            this.facilities = facilities
            updateFacilities()
        }
        if (this.routes !== routes || alternativeSelected != alternative) {
            this.routes = routes
            alternativeSelected = alternative
            updateRoutes()
        }
        val visiblePositions = listOf(position, start, end, selection)
        if (positions != visiblePositions) {
            positions = visiblePositions
            updatePositions()
        }
        this.request = request
        applyCamera()
    }

    override fun zoomBy(amount: Double) {
        map?.moveCamera(CameraUpdate.zoomBy(amount))
    }

    override fun setNightMode(night: Boolean) {
        if (nightMode == night) return
        nightMode = night
        map?.let(::applyMapTheme)
        updateRoutes()
    }

    private fun applyMapTheme(current: NaverMap) {
        current.mapType = if (nightMode) NaverMap.MapType.Navi else NaverMap.MapType.Basic
        current.isNightModeEnabled = nightMode
    }

    override fun retryStyle() {
        if (destroyed || basemapState == BasemapState.UNAVAILABLE) return
        publish(BasemapState.LOADING)
        armLoadTimeout()
        map?.forceRefresh()
    }

    override fun setPaneVisible(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.INVISIBLE
        if (view.visibility == visibility) return
        view.visibility = visibility
        armLoadTimeout()
    }

    override fun onStart() = view.onStart()

    override fun onResume() {
        view.onResume()
        resumed = true
        armLoadTimeout()
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(loadTimeout)
        view.onPause()
    }

    override fun onStop() {
        handler.removeCallbacks(loadTimeout)
        view.onStop()
    }

    override fun onLowMemory() = view.onLowMemory()

    override fun onSaveInstanceState(outState: Bundle) = view.onSaveInstanceState(outState)

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        handler.removeCallbacks(loadTimeout)
        if (sdk.onAuthFailedListener === authListener) sdk.onAuthFailedListener = previousAuthListener
        view.removeOnLayoutChangeListener(layoutListener)
        clusterer?.map = null
        clusterer = null
        clusteredSites = emptyMap()
        routeOverlays.forEach { it.map = null }
        routeOverlays.clear()
        map = null
        view.onDestroy()
    }

    private fun loadingWhileVisible(): Boolean = resumed && view.visibility == View.VISIBLE &&
        view.width > 0 && view.height > 0 && basemapState == BasemapState.LOADING

    private fun armLoadTimeout() {
        handler.removeCallbacks(loadTimeout)
        if (loadingWhileVisible()) {
            handler.postDelayed(loadTimeout, INITIAL_LOAD_TIMEOUT_MILLIS)
        }
    }

    private fun markOnline() {
        if (!destroyed && basemapState == BasemapState.LOADING) {
            handler.removeCallbacks(loadTimeout)
            publish(BasemapState.ONLINE)
        }
    }

    private fun unavailable(reason: NaverMapFailure) {
        if (destroyed || basemapState == BasemapState.UNAVAILABLE) return
        handler.removeCallbacks(loadTimeout)
        publish(BasemapState.UNAVAILABLE)
        onProviderUnavailable(reason)
    }

    private fun publish(value: BasemapState) {
        if (basemapState == value) return
        basemapState = value
        onBasemapState(value)
    }

    private fun createClusterer(current: NaverMap): Clusterer<SiteKey> = Clusterer.ComplexBuilder<SiteKey>()
        .thresholdStrategy(DefaultThresholdStrategy(53.0))
        .maxClusteringZoom(16)
        .animationDuration(0)
        .clusterMarkerUpdater { info, marker ->
            marker.position = info.position
            marker.icon = clusterImages[info.size] ?: OverlayImage.fromBitmap(circleImage(34f, NavySurface.toArgb(), info.size))
                .also { clusterImages.put(info.size, it) }
            marker.anchor = PointF(0.5f, 0.5f)
            marker.width = px(34f)
            marker.height = marker.width
            marker.isHideCollidedMarkers = false
            marker.onClickListener = Overlay.OnClickListener {
                onManualMove()
                current.moveCamera(CameraUpdate.scrollAndZoomTo(info.position, (current.cameraPosition.zoom + 1.5).coerceAtMost(current.maxZoom)))
                true
            }
        }
        .leafMarkerUpdater { info, marker ->
            val facility = info.tag as Facility
            marker.position = info.position
            marker.icon = facilityImages.getValue(facility.type)
            marker.anchor = PointF(0.5f, 1f)
            marker.width = px(36f)
            marker.height = marker.width
            marker.isHideCollidedMarkers = true
            marker.onClickListener = Overlay.OnClickListener {
                onTap(facility.point(), facility.id)
                true
            }
        }
        .build().apply { map = current }

    private fun updateFacilities() {
        val current = clusterer ?: return
        val visible = facilities.associateBy { it.id }
        val removed = clusteredSites.filterKeys { it !in visible }.values
        if (removed.isNotEmpty()) current.removeAll(removed)
        val additions = visible.filterKeys { it !in clusteredSites }.values.associateBy { site ->
            SiteKey(site.id, site.point().toNaverPoint())
        }
        if (additions.isNotEmpty()) current.addAll(additions)
        clusteredSites = clusteredSites.filterKeys { it in visible } + additions.keys.associateBy { it.id }
    }

    private fun updateRoutes() {
        val current = map ?: return
        routeOverlays.forEach { it.map = null }
        routeOverlays.clear()
        val options = routes ?: return
        val selected = if (alternativeSelected) options.alternative ?: options.standard else options.standard
        val unselected = if (selected === options.standard) options.alternative else options.standard
        unselected?.points?.takeIf { it.size >= 2 }?.let { points ->
            val previous = PolylineOverlay(points.map(RoutePoint::toNaverPoint)).apply {
                color = if (nightMode) QuietLight.toArgb() else NavySurface.toArgb()
                width = px(3.5f)
                setPattern(px(5f), px(6f))
                globalZIndex = PathOverlay.DEFAULT_GLOBAL_Z_INDEX - 1
                map = current
            }
            routeOverlays.add(previous)
        }
        if (selected.points.size >= 2) {
            val foreground = PathOverlay(selected.points.map(RoutePoint::toNaverPoint)).apply {
                val paletteColor = if (selected === options.standard) {
                    if (nightMode) StandardRoute else StandardRouteOnPaper
                } else {
                    if (nightMode) Mint else AlternateRouteOnPaper
                }
                color = paletteColor.toArgb()
                width = px(5.5f)
                outlineColor = (if (nightMode) Navy else Paper).toArgb()
                outlineWidth = px(1.6f)
                map = current
            }
            routeOverlays.add(foreground)
        }
    }

    private fun updatePositions() {
        val current = map ?: return
        for ((index, point) in positions.withIndex()) {
            val marker = positionMarkers[index]
            if (point == null) {
                marker.map = null
            } else {
                marker.position = point.toNaverPoint()
                marker.map = current
            }
        }
    }

    private fun applyCamera() {
        val current = map ?: return
        val motion = request ?: return
        if (view.width < 2 || view.height < 2 || motion.points.isEmpty()) return
        val size = view.width to view.height
        if (motion.id == appliedCameraRequest && (fittedSize == null || fittedSize == size)) return
        appliedCameraRequest = motion.id
        val hasArea = motion.points.any { it != motion.points.first() }
        fittedSize = size.takeIf { hasArea }
        if (!hasArea) {
            current.moveCamera(CameraUpdate.scrollAndZoomTo(
                motion.points.first().toNaverPoint(), (motion.zoom ?: 16.0) + NAVER_ZOOM_OFFSET,
            ))
        } else {
            val bounds = LatLngBounds.Builder().apply {
                motion.points.forEach { include(it.toNaverPoint()) }
            }.build()
            val horizontal = px(42f).coerceAtMost(view.width / 4)
            val vertical = px(42f).coerceAtMost(view.height / 4)
            current.moveCamera(CameraUpdate.fitBounds(bounds, horizontal, vertical, horizontal, vertical))
        }
        syncViewport()
    }

    private fun syncViewport() {
        val current = map ?: return
        if (view.width < 2 || view.height < 2) return
        val bounds = current.contentBounds
        if (!bounds.isValid) return
        val position = current.cameraPosition
        onViewport(Viewport(
            bounds.southWest.latitude, bounds.southWest.longitude,
            bounds.northEast.latitude, bounds.northEast.longitude,
            position.target.toRoutePoint(), position.zoom - NAVER_ZOOM_OFFSET,
        ))
    }

    private fun circleImage(size: Float, fill: Int, count: Int? = null): Bitmap {
        val pixels = px(size)
        val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = pixels / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = if (count == null) Navy.toArgb() else Mint.toArgb()
        canvas.drawCircle(center, center, center - density, paint)
        paint.color = fill
        canvas.drawCircle(center, center, center - 3 * density, paint)
        if (count != null) {
            paint.color = Paper.toArgb()
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 11f * density
            canvas.drawText(count.toString(), center, center - (paint.ascent() + paint.descent()) / 2f, paint)
        }
        return bitmap
    }

    private fun px(dp: Float): Int = (dp * density).roundToInt().coerceAtLeast(1)

    private data class SiteKey(val id: String, private val location: LatLng) : ClusteringKey {
        override fun getPosition(): LatLng = location
    }
}

private fun RoutePoint.toNaverPoint() = LatLng(latitude, longitude)

private fun LatLng.toRoutePoint() = RoutePoint(latitude, longitude)
