package com.wjdals988.saferoot

import android.graphics.RectF
import android.os.Bundle
import java.net.URI
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import org.maplibre.android.style.layers.FillLayer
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

internal class SafetyMap(
    override val view: MapView,
    private val restoreCamera: Boolean,
    restoredRequest: Long?,
    private var night: Boolean,
) : MapSurface {
    override val attribution = "OpenFreeMap · © OpenMapTiles · © OpenStreetMap"
    private val renderScope = MainScope()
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
    override var appliedCameraRequest: Long? = restoredRequest
        private set
    private var fittedSize: Pair<Int, Int>? = null
    private var requestGeneration = 0
    override var basemapState = BasemapState.LOADING
        private set
    private var handlingFallback = false
    private var resumed = false
    private var timeout: Runnable? = null

    override var onViewport: (Viewport) -> Unit = {}
    override var onTap: (RoutePoint, String?) -> Unit = { _, _ -> }
    override var onBasemapState: (BasemapState) -> Unit = {}

    override var onManualMove: () -> Unit = {}

    init {
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.addOnDidFailLoadingMapListener { if (!handlingFallback) loadFallback() }
        view.addOnStyleImageMissingListener { id ->
            if (id.startsWith("offline-group-")) {
                id.removePrefix("offline-group-").toIntOrNull()?.let { count ->
                    activeStyle?.addImage(id, clusterCountBitmap(count, density))
                }
            }
        }
        view.addOnDidFinishRenderingMapListener { fullyRendered ->
            if (fullyRendered && activeStyle != null && !handlingFallback && basemapState == BasemapState.LOADING) {
                timeout?.let(view::removeCallbacks)
                publish(BasemapState.ONLINE)
            }
        }
        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
            if (right - left != oldR - oldL || bottom - top != oldB - oldT) {
                syncViewport()
                applyCamera()
                armLoadTimeout()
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
            loaded.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onManualMove()
            }
            loaded.addOnCameraIdleListener(::syncViewport)
            loaded.addOnMapClickListener(::handleTap)
            retryStyle()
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

    override fun zoomBy(amount: Double) {
        map?.moveCamera(CameraUpdateFactory.zoomBy(amount))
    }

    override fun retryStyle() {
        val current = map ?: return
        handlingFallback = false
        activeStyle = null
        val generation = ++requestGeneration
        publish(BasemapState.LOADING)
        timeout?.let(view::removeCallbacks)
        timeout = Runnable {
            if (requestGeneration == generation && loadingWhileVisible()) loadFallback()
        }
        armLoadTimeout()
        val styleName = if (night) "dark" else "liberty"
        current.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/$styleName")) { style ->
            if (generation == requestGeneration) {
                localizeLabels(style)
                configure(style)
                syncViewport()
            }
        }
    }

    override fun setNightMode(night: Boolean) {
        if (this.night == night) return
        this.night = night
        offlineLabels = null
        if (handlingFallback) {
            handlingFallback = false
            loadFallback()
        } else {
            retryStyle()
        }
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
        timeout?.let(view::removeCallbacks)
        view.onPause()
    }

    override fun onStop() = view.onStop()
    override fun onLowMemory() = view.onLowMemory()
    override fun onSaveInstanceState(outState: Bundle) = view.onSaveInstanceState(outState)

    override fun destroy() {
        timeout?.let(view::removeCallbacks)
        timeout = null
        requestGeneration++
        activeStyle = null
        map = null
        renderScope.cancel()
        view.onDestroy()
    }

    private fun loadingWhileVisible(): Boolean = resumed && view.visibility == View.VISIBLE &&
        view.width > 0 && view.height > 0 && basemapState == BasemapState.LOADING

    private fun armLoadTimeout() {
        val pending = timeout ?: return
        view.removeCallbacks(pending)
        if (loadingWhileVisible()) view.postDelayed(pending, 10_000)
    }

    private fun loadFallback() {
        val current = map ?: return
        if (handlingFallback) return
        handlingFallback = true
        activeStyle = null
        val generation = ++requestGeneration
        timeout?.let(view::removeCallbacks)
        publish(BasemapState.UNAVAILABLE)
        val background = if (night) "#1B293B" else "#E9EEE8"
        val styleJson = """
            {"version":8,"sources":{},"layers":[{"id":"background","type":"background",
            "paint":{"background-color":"$background"}}]}
        """.trimIndent()
        current.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            if (generation == requestGeneration) {
                addOfflineBasemap(style)
                configure(style, showClusterNumbers = false)
                addOfflineLabels(style, generation)
                syncViewport()
            }
        }
    }

    private fun publish(value: BasemapState) {
        basemapState = value
        onBasemapState(value)
    }

    private fun localizeLabels(style: Style) {
        for (layer in style.layers.filterIsInstance<SymbolLayer>()) {
            if (layer.id.startsWith("place_") || layer.id.startsWith("poi_") ||
                layer.id.startsWith("water_name") || layer.id.startsWith("road_label")
            ) {
                val fallback = layer.textField.expression
                    ?: layer.textField.value?.let(Expression::literal)
                    ?: get("name")
                layer.setProperties(textField(Expression.coalesce(get("name:ko"), get("name"), fallback)))
            }
        }
    }

    private fun addOfflineBasemap(style: Style) {
        style.addSource(GeoJsonSource("local-city", URI("asset://basemap-seoul.geojson")))
        fun area(kind: String, day: String, dark: String) {
            style.addLayer(FillLayer("local-$kind", "local-city")
                .withFilter(eq(get("kind"), literal(kind)))
                .withProperties(fillColor(if (night) dark else day)))
        }
        fun road(kind: String, day: String, dark: String, width: Float) {
            style.addLayer(LineLayer("local-$kind", "local-city")
                .withFilter(eq(get("kind"), literal(kind))).withProperties(
                    lineColor(if (night) dark else day), lineWidth(width),
                    lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                ))
        }
        area("park", "#CFDFCA", "#283D38")
        area("river", "#B7D3E1", "#20425B")
        road("boundary", "#96A5A1", "#607184", 1.5f)
        style.addSource(GeoJsonSource("local-streets", URI("asset://basemap-seoul-streets.geojson")))
        val streets = eq(get("kind"), literal("local"))
        style.addLayer(LineLayer("local-street-edge", "local-streets").withFilter(streets)
            .withProperties(
                lineColor(if (night) "#263543" else "#BCC9C5"), lineWidth(3.7f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ).apply { minZoom = 14.0f })
        style.addLayer(LineLayer("local-street", "local-streets").withFilter(streets)
            .withProperties(
                lineColor(if (night) "#516070" else "#FFFCF7"), lineWidth(2.35f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ).apply { minZoom = 14.0f })
        style.addLayer(LineLayer("local-walkway", "local-streets")
            .withFilter(eq(get("kind"), literal("path"))).withProperties(
                lineColor(if (night) "#788776" else "#8CA195"), lineWidth(1.25f),
                lineDasharray(arrayOf(1.2f, 1.7f)),
            ).apply { minZoom = 15.25f })
        road("secondary", "#FFFCF6", "#435365", 1.5f)
        road("primary", "#D7AE75", "#7A694F", 2.2f)

    }

    private fun addOfflineLabels(style: Style, generation: Int) {
        val dark = night
        renderScope.launch {
            val labels = offlineLabels ?: withContext(Dispatchers.IO) { loadOfflineLabels(dark) }
            if (generation != requestGeneration || labels.features.isEmpty()) return@launch
            offlineLabels = labels
            labels.images.forEach { (id, bitmap) -> style.addImage(id, bitmap) }
            style.addSource(GeoJsonSource("local-labels", FeatureCollection.fromFeatures(labels.features)))
            style.addLayerBelow(SymbolLayer("local-neighborhood-label", "local-labels").withProperties(
                iconImage(get("icon")), iconAllowOverlap(false), iconIgnorePlacement(true), iconPadding(5f),
            ), "path-outline")
        }
    }

    private var offlineLabels: OfflineLabels? = null

    private data class OfflineLabels(
        val images: Map<String, android.graphics.Bitmap>,
        val features: List<Feature>,
    )

    private fun loadOfflineLabels(dark: Boolean): OfflineLabels {
        val images = linkedMapOf<String, android.graphics.Bitmap>()
        val points = arrayListOf<Feature>()
        val collection = view.context.assets.open("basemap-seoul.geojson").bufferedReader().use {
            FeatureCollection.fromJson(it.readText())
        }
        val tint = if (dark) Paper.toArgb() else Ink.toArgb()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 14 * density
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            color = tint
        }
        collection.features().orEmpty().asSequence().filter {
            it.geometry() is Point && it.getStringProperty("kind") == "neighborhood"
        }.take(96).forEachIndexed { index, site ->
            val name = site.getStringProperty("name")?.takeIf(String::isNotBlank) ?: return@forEachIndexed
            val imageId = "district-label-$index"
            val x = 4 * density
            val bitmap = android.graphics.Bitmap.createBitmap(
                (paint.measureText(name) + 2 * x).roundToInt().coerceAtLeast(1),
                (23 * density).roundToInt().coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            bitmap.density = (density * 160).roundToInt()
            val canvas = android.graphics.Canvas(bitmap)
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = 3 * density
            paint.color = if (dark) Navy.toArgb() else Paper.toArgb()
            canvas.drawText(name, x, 16 * density, paint)
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = tint
            canvas.drawText(name, x, 16 * density, paint)
            images[imageId] = bitmap
            points += Feature.fromGeometry(site.geometry()).apply { addStringProperty("icon", imageId) }
        }
        return OfflineLabels(images, points)
    }

    private fun configure(style: Style, showClusterNumbers: Boolean = true) {
        activeStyle = style
        style.addSource(GeoJsonSource("paths"))
        style.addLayer(LineLayer("path-outline", "paths")
            .withFilter(eq(get("selected"), literal(true))).withProperties(
                lineColor((if (night) Navy else Paper).toArgb()), lineWidth(9f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ))
        style.addLayer(LineLayer("path-ordinary", "paths").withFilter(eq(get("selected"), literal(false)))
            .withProperties(lineColor((if (night) QuietLight else NavySurface).toArgb()),
                lineOpacity(0.79f), lineWidth(3.5f), lineDasharray(arrayOf(1.1f, 1.5f))))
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
        } else {
            style.addLayer(SymbolLayer("offline-site-group-labels", "sites").withFilter(clustered)
                .withProperties(
                    iconImage(Expression.concat(literal("offline-group-"), Expression.toString(get("point_count")))),
                    iconAllowOverlap(true), iconIgnorePlacement(true),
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
        for (marker in PositionMarker.entries) {
            style.addImage("position-${marker.name}", positionMarkerBitmap(marker, (28 * density).roundToInt()))
        }
        style.addLayer(SymbolLayer("position-markers", "positions").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true),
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
            addPath(options.standard.points, !alternativeSelected, if (night) "#85C4FF" else "#2158A8")
            options.alternative?.let { addPath(it.points, alternativeSelected, if (night) "#B6F0E1" else "#08796D") }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(paths))
    }

    private fun updatePositions() {
        val source = activeStyle?.getSourceAs<GeoJsonSource>("positions") ?: return
        val points = listOf(position, start, end, selection)
        source.setGeoJson(FeatureCollection.fromFeatures(PositionMarker.entries.mapNotNull { marker ->
            points[marker.ordinal]?.let {
                Feature.fromGeometry(it.geoPoint()).apply { addStringProperty("icon", "position-${marker.name}") }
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
