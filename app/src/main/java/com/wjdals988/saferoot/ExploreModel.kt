package com.wjdals988.saferoot

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityRepository
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.data.NamedPlace
import com.wjdals988.saferoot.data.SeoulPlaceIndex
import com.wjdals988.saferoot.routing.RouteFacility
import com.wjdals988.saferoot.routing.RouteOptions
import com.wjdals988.saferoot.routing.RoutePoint
import com.wjdals988.saferoot.routing.RouteRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

internal val CITY_CENTER = RoutePoint(37.5663, 126.9779)
internal const val CITY_ZOOM = 14.7
internal const val FACILITY_ZOOM = 11.5

internal data class Viewport(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    val center: RoutePoint,
    val zoom: Double,
)

internal data class Place(
    val name: String,
    val point: RoutePoint,
    val subtitle: String = "",
    val facility: Facility? = null,
)

internal data class CameraRequest(
    val points: List<RoutePoint>,
    val zoom: Double? = null,
    val id: Long = System.nanoTime(),
)

internal enum class MainTab(val title: String, val glyph: Glyph) {
    MAP("지도", Glyph.Map), ROUTE("경로", Glyph.Route), MORE("더보기", Glyph.More),
}

internal enum class Panel { NEARBY, DETAIL, SEARCH, HELP, FILTERS }
internal enum class Endpoint(val title: String) { START("출발지"), DESTINATION("목적지") }
internal enum class LocationAction { INITIAL, CENTER, ROUTE_START, QUICK_ROUTE, SHARE }
internal enum class InitialLocation { WAITING, PERMISSION, FIXING, READY, DENIED, UNAVAILABLE }
internal enum class MapTheme(val label: String) { DAY("밝게"), SYSTEM("시스템"), NIGHT("어둡게") }

internal class ExploreModel(application: Application) : AndroidViewModel(application) {
    private val mapPreferences = application.getSharedPreferences("map_appearance", android.content.Context.MODE_PRIVATE)
    var mapTheme by mutableStateOf(
        MapTheme.entries.firstOrNull { it.name == mapPreferences.getString("theme", null) } ?: MapTheme.DAY,
    )
        private set

    fun changeMapTheme(theme: MapTheme) {
        mapTheme = theme
        mapPreferences.edit().putString("theme", theme.name).apply()
    }

    var repository by mutableStateOf<FacilityRepository?>(null)
        private set
    var datasetError by mutableStateOf(false)
        private set
    var panel by mutableStateOf<Panel?>(null)
    var tab by mutableStateOf(MainTab.MAP)
        private set
    var appUpdate by mutableStateOf<AppUpdate?>(null)
        private set
    var showingRouteResults by mutableStateOf(false)
        private set
    var filters by mutableStateOf(FacilityType.entries.toSet())
        private set
    var viewport by mutableStateOf<Viewport?>(null)
    var cameraRequest by mutableStateOf<CameraRequest?>(null)
        private set
    var selectedPlace by mutableStateOf<Place?>(null)
        private set
    var userLocation by mutableStateOf<RoutePoint?>(null)
        private set
    var locationBusy by mutableStateOf(false)
    var initialLocation by mutableStateOf(InitialLocation.WAITING)
    private var mayCenterOnInitialLocation = true
    var positionIsApproximate by mutableStateOf(false)
        private set
    var picking by mutableStateOf<Endpoint?>(null)
        private set
    var searchEndpoint by mutableStateOf<Endpoint?>(null)
        private set
    var start by mutableStateOf<Place?>(null)
        private set
    var destination by mutableStateOf<Place?>(null)
        private set
    var routes by mutableStateOf<RouteOptions?>(null)
        private set
    var useAlternative by mutableStateOf(false)
        private set
    var routeBusy by mutableStateOf(false)
        private set
    var routeError by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var searchText by mutableStateOf("")
    var searching by mutableStateOf(false)
        private set
    var searchResults by mutableStateOf<List<Place>>(emptyList())
        private set

    private var searchJob: Job? = null
    private var routingJob: Job? = null
    private var router: RouteRouter? = null
    private var routeGeneration = 0
    private var nextUpdateCheck = 0L
    private var helpReturnPanel: Panel? = null
    private var places = emptyList<Place>()
    private var namedPlaces: SeoulPlaceIndex? = null
    private var quickDestination: Place? = null

    init {
        loadFacilities()
    }

    fun loadFacilities() {
        datasetError = false
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                repository = withContext(Dispatchers.IO) { FacilityRepository.load(app) }
                namedPlaces = withContext(Dispatchers.IO) { runCatching { SeoulPlaceIndex.load(app) }.getOrNull() }
                places = withContext(Dispatchers.IO) {
                    runCatching {
                        app.assets.open("routing_places.tsv").bufferedReader().useLines { lines ->
                            lines.mapNotNull { line ->
                                val cells = line.split('\t')
                                val latitude = cells.getOrNull(1)?.toDoubleOrNull()
                                val longitude = cells.getOrNull(2)?.toDoubleOrNull()
                                if (latitude == null || longitude == null) null
                                else Place(cells[0], RoutePoint(latitude, longitude), "장소")
                            }.toList()
                        }
                    }.getOrDefault(emptyList())
                }
                if (searchText.isNotBlank()) search(searchText)
            } catch (error: java.io.IOException) {
                datasetError = true
            } catch (error: org.json.JSONException) {
                datasetError = true
            } catch (error: IllegalArgumentException) {
                datasetError = true
            }
        }
    }

    fun toggle(type: FacilityType) {
        filters = if (type in filters) filters - type else filters + type
    }

    fun allFilters() {
        filters = FacilityType.entries.toSet()
    }

    fun select(facility: Facility, move: Boolean) {
        selectPlace(facility.asPlace(), move)
    }

    private fun selectPlace(place: Place, move: Boolean) {
        selectedPlace = place
        panel = null
        if (!move) return
        cancelInitialCentering()
        place.facility?.let { filters = filters + it.type }
        moveTo(place.point, 16.7)
    }

    fun clearSelectedPlace() {
        selectedPlace = null
    }

    fun onMapTap(point: RoutePoint, siteId: String?) {
        cancelInitialCentering()
        val endpoint = picking
        val place = siteId?.let { repository?.find(it)?.asPlace() ?: namedPlaces?.find(it)?.asPlace() }
        if (endpoint != null) {
            val name = if (endpoint == Endpoint.START) "지도에서 고른 출발지" else "지도에서 고른 목적지"
            setEndpoint(endpoint, place ?: Place(name, point))
            picking = null
        } else if (tab == MainTab.MAP) {
            selectPlace(place ?: Place("지도에서 고른 위치", point), move = false)
        }
    }

    fun beginMapPick(endpoint: Endpoint) {
        cancelInitialCentering()
        panel = null
        picking = endpoint
    }

    fun cancelMapPick() {
        picking = null
    }

    fun openTab(destination: MainTab) {
        panel = null
        message = null
        if (tab != destination) quickDestination = null
        tab = destination
        if (destination == MainTab.MORE) checkForAppUpdate()
    }

    private fun checkForAppUpdate() {
        val now = SystemClock.elapsedRealtime()
        if (now < nextUpdateCheck) return
        nextUpdateCheck = now + 15 * 60_000L
        viewModelScope.launch {
            try {
                appUpdate = withContext(Dispatchers.IO) { fetchAppUpdate(BuildConfig.VERSION_NAME) }
            } catch (_: IOException) {
                nextUpdateCheck = SystemClock.elapsedRealtime() + 60_000L
            } catch (_: JSONException) {
                nextUpdateCheck = SystemClock.elapsedRealtime() + 60_000L
            }
        }
    }

    fun editRoute() {
        showingRouteResults = false
    }

    fun reopenRouteResults() {
        showingRouteResults = routes != null || routeBusy
        if (showingRouteResults) {
            val result = routes
            if (result != null) {
                cameraRequest = CameraRequest(result.standard.points + result.alternative?.points.orEmpty())
            }
        }
    }

    fun beginSearch(endpoint: Endpoint? = null) {
        searchEndpoint = endpoint
        searchText = ""
        searchResults = emptyList()
        searchJob?.cancel()
        searching = false
        cancelInitialCentering()
        panel = Panel.SEARCH
    }

    fun search(text: String) {
        searchText = text
        searchJob?.cancel()
        val query = text.trim()
        searchResults = emptyList()
        searching = query.isNotEmpty()
        if (query.isEmpty() || repository == null) return
        val center = viewport?.center ?: CITY_CENTER
        val facilities = repository?.all.orEmpty()
        val indexedPlaces = places
        val namedIndex = namedPlaces
        searchJob = viewModelScope.launch {
            delay(130)
            searchResults = withContext(Dispatchers.Default) {
                val words = query.split(Regex("\\s+"))
                fun matches(value: String) = words.all { value.contains(it, ignoreCase = true) }
                val foundPlaces = indexedPlaces.filter { matches(it.name) }
                val namedMatches = namedIndex?.search(query, center.latitude, center.longitude).orEmpty()
                val scope = this
                val foundFacilities = facilities.asSequence().filter {
                    scope.ensureActive()
                    words.all { word ->
                        it.name.contains(word, ignoreCase = true) || it.address.contains(word, ignoreCase = true)
                    }
                }.map(Facility::asPlace)
                (foundPlaces.asSequence() + namedMatches.asSequence().map(NamedPlace::asPlace) + foundFacilities)
                    .distinctBy { Triple(it.name, it.point.latitude, it.point.longitude) }
                    .sortedWith(
                        compareByDescending<Place> { it.name.equals(query, ignoreCase = true) }
                            .thenByDescending { it.name.startsWith(query, ignoreCase = true) }
                            .thenBy { distanceMeters(center, it.point) },
                    ).take(36).toList()
            }
            searching = false
        }
    }

    fun chooseSearch(place: Place) {
        val endpoint = searchEndpoint
        if (endpoint != null) {
            setEndpoint(endpoint, place)
            panel = null
            return
        }
        selectPlace(place, move = true)
    }

    fun routeToSelected(): Boolean {
        val place = selectedPlace ?: return false
        setEndpoint(Endpoint.DESTINATION, place)
        start = null
        clearSelectedPlace()
        openTab(MainTab.ROUTE)
        quickDestination = place
        return true
    }

    fun setEndpoint(endpoint: Endpoint, place: Place) {
        quickDestination = null
        clearResults()
        when (endpoint) {
            Endpoint.START -> start = place
            Endpoint.DESTINATION -> destination = place
        }
    }

    fun onLocation(point: RoutePoint, action: LocationAction, approximate: Boolean) {
        userLocation = point
        positionIsApproximate = approximate
        initialLocation = InitialLocation.READY
        if (action == LocationAction.INITIAL) {
            if (mayCenterOnInitialLocation) moveTo(point, if (approximate) 14.4 else 16.1)
        } else if (action == LocationAction.ROUTE_START) {
            setEndpoint(Endpoint.START, Place(if (approximate) "내 위치 (대략)" else "내 위치", point))
        } else if (action == LocationAction.QUICK_ROUTE) {
            if (quickDestination != null && quickDestination == destination && start == null && panel == null && picking == null) {
                setEndpoint(Endpoint.START, Place(if (approximate) "내 위치 (대략)" else "내 위치", point))
                compareRoutes()
            }
            quickDestination = null
        } else if (action == LocationAction.CENTER) {
            moveTo(point, if (approximate) 14.4 else 16.6)
        }
    }

    fun cancelInitialCentering() {
        mayCenterOnInitialLocation = false
    }

    fun nudgeMap(vertical: Double, horizontal: Double): Boolean {
        val current = viewport ?: return false
        val point = RoutePoint(
            (current.center.latitude + (current.north - current.south) * vertical).coerceIn(-84.0, 84.0),
            (current.center.longitude + (current.east - current.west) * horizontal).coerceIn(-180.0, 180.0),
        )
        cancelInitialCentering()
        moveTo(point, current.zoom)
        return true
    }

    fun moveToCity() {
        cancelInitialCentering()
        moveTo(CITY_CENTER, CITY_ZOOM)
    }

    fun restoreViewport(current: Viewport?) {
        if (current != null) moveTo(current.center, current.zoom)
    }

    fun selectRoute(alternative: Boolean) {
        useAlternative = alternative && routes?.alternative != null
        val path = if (useAlternative) routes?.alternative else routes?.standard
        path?.let { cameraRequest = CameraRequest(it.points) }
    }

    fun compareRoutes() {
        val origin = start ?: return
        val target = destination ?: return
        val data = repository ?: return
        if (!data.coverageContains(origin.point.latitude, origin.point.longitude) ||
            !data.coverageContains(target.point.latitude, target.point.longitude)
        ) {
            routeError = "서울 안의 출발지와 목적지를 선택해 주세요."
            return
        }
        clearResults()
        showingRouteResults = true
        routeBusy = true
        val generation = routeGeneration
        routingJob = viewModelScope.launch {
            try {
                val engine = router ?: runInterruptible(Dispatchers.IO) {
                    getApplication<Application>().assets.open(RouteRouter.ASSET_NAME).use(RouteRouter::load)
                }.also { router = it }
                val result = runInterruptible(Dispatchers.Default) {
                    engine.routes(origin.point, target.point, data.all.map {
                        RouteFacility(it.id, it.latitude, it.longitude)
                    })
                }
                routes = result
                if (result == null) {
                    routeError = "연결된 도보 경로를 찾지 못했어요. 출발지나 목적지를 가까운 보행로로 옮겨 보세요."
                } else {
                    cameraRequest = CameraRequest(
                        result.standard.points + result.alternative?.points.orEmpty(),
                    )
                }
            } catch (error: java.io.IOException) {
                routeError = "도보 데이터를 열 수 없어요. 다시 시도해 주세요."
            } catch (error: IllegalArgumentException) {
                routeError = "도보 경로를 계산할 수 없어요. 다른 출발지나 목적지를 선택해 주세요."
            } finally {
                if (generation == routeGeneration) routeBusy = false
            }
        }
    }

    fun openHelp() {
        helpReturnPanel = panel
        message = null
        panel = Panel.HELP
    }

    fun backFromPanel() {
        panel = when {
            panel == Panel.HELP -> helpReturnPanel
            else -> null
        }
        message = null
    }

    private fun clearResults() {
        routeGeneration++
        routingJob?.cancel()
        routeBusy = false
        showingRouteResults = false
        routes = null
        useAlternative = false
        routeError = null
    }

    private fun moveTo(point: RoutePoint, zoom: Double = 16.0) {
        cameraRequest = CameraRequest(listOf(point), zoom)
    }
}

internal fun Facility.point() = RoutePoint(latitude, longitude)

internal fun Facility.asPlace() = Place(name, point(), address, this)

private fun NamedPlace.asPlace() = Place(name, RoutePoint(latitude, longitude), address.ifBlank { type.label })

internal fun distanceMeters(a: RoutePoint, b: RoutePoint): Int {
    val dy = (a.latitude - b.latitude) * 111_195
    val dx = (a.longitude - b.longitude) * 111_195 * cos(Math.toRadians((a.latitude + b.latitude) / 2))
    return hypot(dx, dy).roundToInt()
}
