package com.wjdals988.saferoot

import android.graphics.RectF
import android.view.View
import androidx.compose.ui.graphics.toArgb
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RouteOptions
import com.wjdals988.saferoot.routing.RoutePoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.roundToInt

internal enum class BasemapState { LOADING, ONLINE, UNAVAILABLE }

internal class SafetyMap(
    val view: MapView,
    private val restoreCamera: Boolean,
    restoredRequest: Long?,
) {
    private var map: MapLibreMap? = null
    private var activeStyle: Style? = null
    private val density = view.resources.displayMetrics.density
    private var facilities: List<Facility> = emptyList()
    private var routes: RouteOptions? = null
    private var alternativeSelected = false
    private var start: RoutePoint? = null
    private var end: RoutePoint? = null
    private var position: RoutePoint? = null
    private var selection: RoutePoint? = null
    private var request: CameraRequest? = null
    var appliedCameraRequest: Long? = restoredRequest
        private set
    private var fittedSize: Pair<Int, Int>? = null
    private var requestGeneration = 0
    private var state = BasemapState.LOADING
    private var handlingFallback = false
    private var timeout: Runnable? = null

    var onViewport: (Viewport) -> Unit = {}
    var onTap: (RoutePoint, String?) -> Unit = { _, _ -> }
    var onBasemapState: (BasemapState) -> Unit = {}

    init {
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.addOnDidFailLoadingMapListener { if (!handlingFallback) loadFallback() }
        view.addOnDidFinishRenderingMapListener { fullyRendered ->
            if (fullyRendered && activeStyle != null && !handlingFallback && state == BasemapState.LOADING) {
                timeout?.let(view::removeCallbacks)
                publish(BasemapState.ONLINE)
            }
        }
        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
            if (right - left != oldR - oldL || bottom - top != oldB - oldT) {
                syncViewport()
                applyCamera()
            }
        }
        view.getMapAsync { loaded ->
            map = loaded
            with(loaded.uiSettings) {
                isAttributionEnabled = false
                isLogoEnabled = false
                isCompassEnabled = false
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
            }
            loaded.setMinZoomPreference(8.0)
            loaded.setMaxZoomPreference(19.0)
            if (!restoreCamera) {
                loaded.moveCamera(CameraUpdateFactory.newLatLngZoom(CITY_CENTER.latLng(), CITY_ZOOM))
            }
            loaded.addOnCameraIdleListener(::syncViewport)
            loaded.addOnMapClickListener(::handleTap)
            retryStyle()
        }
    }

    fun render(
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
        if (this.start != start || this.end != end || this.position != position || this.selection != selection) {
            this.start = start
            this.end = end
            this.position = position
            this.selection = selection
            updatePositions()
        }
        this.request = request
        applyCamera()
    }

    fun zoomBy(amount: Double) {
        map?.moveCamera(CameraUpdateFactory.zoomBy(amount))
    }

    fun retryStyle() {
        val current = map ?: return
        handlingFallback = false
        activeStyle = null
        val generation = ++requestGeneration
        publish(BasemapState.LOADING)
        timeout?.let(view::removeCallbacks)
        timeout = Runnable {
            if (requestGeneration == generation && state == BasemapState.LOADING) loadFallback()
        }.also { view.postDelayed(it, 10_000) }
        current.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/dark")) { style ->
            if (generation == requestGeneration) {
                configure(style)
                syncViewport()
            }
        }
    }

    fun destroy() {
        timeout?.let(view::removeCallbacks)
        timeout = null
        requestGeneration++
        activeStyle = null
        map = null
    }

    private fun loadFallback() {
        val current = map ?: return
        if (handlingFallback) return
        handlingFallback = true
        activeStyle = null
        val generation = ++requestGeneration
        timeout?.let(view::removeCallbacks)
        publish(BasemapState.UNAVAILABLE)
        val styleJson = """
            {"version":8,"sources":{},"layers":[{"id":"background","type":"background",
            "paint":{"background-color":"#182941"}}]}
        """.trimIndent()
        current.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            if (generation == requestGeneration) {
                configure(style, showClusterNumbers = false)
                syncViewport()
            }
        }
    }

    private fun publish(value: BasemapState) {
        state = value
        onBasemapState(value)
    }

    private fun configure(style: Style, showClusterNumbers: Boolean = true) {
        activeStyle = style
        style.addSource(GeoJsonSource("paths"))
        style.addLayer(LineLayer("path-outline", "paths").withProperties(
            lineColor(Navy.toArgb()), lineWidth(9f), lineCap(Property.LINE_CAP_ROUND),
            lineJoin(Property.LINE_JOIN_ROUND),
        ))
        style.addLayer(LineLayer("path-ordinary", "paths").withFilter(eq(get("selected"), literal(false)))
            .withProperties(lineColor(QuietLight.toArgb()), lineOpacity(0.76f), lineWidth(3.5f),
                lineDasharray(arrayOf(1.1f, 1.5f))))
        style.addLayer(LineLayer("path-selected", "paths").withFilter(eq(get("selected"), literal(true)))
            .withProperties(lineColor(Expression.toColor(get("color"))), lineWidth(5.5f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))

        style.addSource(GeoJsonSource(
            "sites", GeoJsonOptions().withCluster(true).withClusterRadius(29).withClusterMaxZoom(15),
        ))
        val clustered = has("point_count")
        style.addLayer(CircleLayer("site-groups", "sites").withFilter(clustered).withProperties(
            circleRadius(15f), circleColor(NavySurface.toArgb()),
            circleStrokeWidth(1.5f), circleStrokeColor(Mint.toArgb()),
        ))
        if (showClusterNumbers) {
            style.addLayer(SymbolLayer("site-group-labels", "sites").withFilter(clustered).withProperties(
                textField(Expression.toString(get("point_count"))), textFont(arrayOf("Noto Sans Regular")), textSize(11f),
                textColor(Paper.toArgb()), textAllowOverlap(true),
            ))
        }
        for (type in FacilityType.entries) {
            style.addImage("site-${type.name}", facilityBitmap(type, (36 * density).roundToInt()))
        }
        style.addLayer(SymbolLayer("site-pins", "sites").withFilter(not(clustered)).withProperties(
            iconImage(get("icon")), iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            iconAllowOverlap(false), iconIgnorePlacement(false), iconPadding(1f),
        ))

        style.addSource(GeoJsonSource("positions"))
        style.addLayer(CircleLayer("position-markers", "positions").withProperties(
            circleColor(Expression.toColor(get("color"))), circleRadius(8f),
            circleStrokeColor(Navy.toArgb()), circleStrokeWidth(3f),
        ))
        updateFacilities()
        updateRoutes()
        updatePositions()
    }

    private fun updateFacilities() {
        val source = activeStyle?.getSourceAs<GeoJsonSource>("sites") ?: return
        source.setGeoJson(FeatureCollection.fromFeatures(facilities.map { site ->
            Feature.fromGeometry(Point.fromLngLat(site.longitude, site.latitude)).apply {
                addStringProperty("key", site.id)
                addStringProperty("icon", "site-${site.type.name}")
            }
        }))
    }

    private fun updateRoutes() {
        val source = activeStyle?.getSourceAs<GeoJsonSource>("paths") ?: return
        val options = routes
        val paths = if (options == null) emptyList() else buildList {
            fun addPath(points: List<RoutePoint>, selected: Boolean, color: String) {
                if (points.size < 2) return
                add(Feature.fromGeometry(LineString.fromLngLats(points.map(RoutePoint::geoPoint))).apply {
                    addBooleanProperty("selected", selected)
                    addStringProperty("color", color)
                })
            }
            addPath(options.standard.points, !alternativeSelected, "#85C4FF")
            options.alternative?.let { addPath(it.points, alternativeSelected, "#B6F0E1") }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(paths))
    }

    private fun updatePositions() {
        val source = activeStyle?.getSourceAs<GeoJsonSource>("positions") ?: return
        val points = listOf(position to "#85C4FF", start to "#F7F9FC", end to "#FFD18B", selection to "#B6F0E1")
        source.setGeoJson(FeatureCollection.fromFeatures(points.mapNotNull { (point, color) ->
            point?.let {
                Feature.fromGeometry(it.geoPoint()).apply { addStringProperty("color", color) }
            }
        }))
    }

    private fun applyCamera() {
        val current = map ?: return
        val motion = request ?: return
        if (view.width == 0 || view.height == 0 || motion.points.isEmpty()) return
        val size = view.width to view.height
        if (motion.id == appliedCameraRequest && (fittedSize == null || fittedSize == size)) return
        appliedCameraRequest = motion.id
        fittedSize = size.takeIf { motion.points.size > 1 }
        if (motion.points.size == 1 || motion.points.distinct().size == 1) {
            current.moveCamera(CameraUpdateFactory.newLatLngZoom(motion.points.first().latLng(), motion.zoom ?: 16.0))
        } else {
            val bounds = LatLngBounds.Builder().includes(motion.points.map(RoutePoint::latLng)).build()
            val horizontal = (42 * density).roundToInt().coerceAtMost(view.width / 4)
            val vertical = (42 * density).roundToInt().coerceAtMost(view.height / 4)
            current.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, horizontal, vertical, horizontal, vertical))
        }
        syncViewport()
    }

    private fun syncViewport() {
        val current = map ?: return
        if (view.width < 2 || view.height < 2) return
        val region = current.projection.visibleRegion.latLngBounds
        val target = current.cameraPosition.target ?: return
        onViewport(Viewport(
            region.latitudeSouth, region.longitudeWest, region.latitudeNorth, region.longitudeEast,
            target.routePoint(), current.cameraPosition.zoom,
        ))
    }

    private fun handleTap(location: LatLng): Boolean {
        val current = map ?: return false
        val screen = current.projection.toScreenLocation(location)
        val radius = 11 * density
        val tap = RectF(screen.x - radius, screen.y - radius, screen.x + radius, screen.y + radius)
        val matches = current.queryRenderedFeatures(tap, "site-pins", "site-groups")
        val pin = matches.firstOrNull { it.hasProperty("key") }
        if (pin != null) {
            val point = pin.geometry() as? Point
            onTap(point?.let { RoutePoint(it.latitude(), it.longitude()) } ?: location.routePoint(),
                pin.getStringProperty("key"))
            return true
        }
        val cluster = matches.firstOrNull { it.hasProperty("cluster_id") }
        if (cluster != null) {
            val source = activeStyle?.getSourceAs<GeoJsonSource>("sites")
            val center = cluster.geometry() as? Point
            if (source != null && center != null) {
                val zoom = source.getClusterExpansionZoom(cluster).toDouble()
                current.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    LatLng(center.latitude(), center.longitude()), zoom,
                ))
                return true
            }
        }
        onTap(location.routePoint(), null)
        return true
    }
}

private fun RoutePoint.latLng() = LatLng(latitude, longitude)
private fun RoutePoint.geoPoint() = Point.fromLngLat(longitude, latitude)
private fun LatLng.routePoint() = RoutePoint(latitude, longitude)
