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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
    val category: String = "",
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
internal data class LocationRequest(val action: LocationAction, val routeRevision: Int? = null)
internal enum class InitialLocation { WAITING, PERMISSION, FIXING, READY, DENIED, UNAVAILABLE }
internal enum class MapTheme(val label: String) { DAY("밝게"), SYSTEM("시스템"), NIGHT("어둡게") }
internal enum class RouteProgress(val label: String) {
    LOADING_GRAPH("서울 도보 지도를 준비하는 중…"),
    CALCULATING("도보 경로를 비교하는 중…"),
}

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
    var filters by mutableStateOf(
        mapPreferences.getStringSet("hidden_facilities", emptySet()).orEmpty().let { hidden ->
            FacilityType.entries.filterNot { it.name in hidden }.toSet()
        },
    )
        private set
    var viewport by mutableStateOf<Viewport?>(null)
    var cameraRequest by mutableStateOf<CameraRequest?>(null)
        private set
    var selectedPlace by mutableStateOf<Place?>(null)
        private set
    var savedPlaces by mutableStateOf<List<Place>>(emptyList())
        private set
    var savedPlacesLoading by mutableStateOf(false)
        private set
    var savedPlacesReady by mutableStateOf(false)
        private set
    var savedPlacesProblem by mutableStateOf<String?>(null)
        private set
    private var savingPlaces by mutableStateOf(false)
    val canEditSavedPlaces: Boolean get() = savedPlacesReady && !savingPlaces
    var userLocation by mutableStateOf<RoutePoint?>(null)
        private set
    var locationBusy by mutableStateOf(false)
    val awaitingRouteLocation: Boolean get() = routeLocationRequest?.let(::isLocationRequestCurrent) == true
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
    var routeProgress by mutableStateOf<RouteProgress?>(null)
        private set
    val routeBusy: Boolean get() = routeProgress != null
    var routeError by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var searchText by mutableStateOf("")
    var searching by mutableStateOf(false)
        private set
    var searchResults by mutableStateOf<List<Place>>(emptyList())
        private set

    private var searchJob: Job? = null
    private var facilityLoadJob: Job? = null
    private var routingJob: Job? = null
    private var graphLoad: Deferred<RouteRouter>? = null
    private var routeGeneration = 0
    private var routeLocationRevision = 0
    private var routeLocationRequest by mutableStateOf<LocationRequest?>(null)
    private var nextUpdateCheck = 0L
    private var helpReturnPanel: Panel? = null
    private var places = emptyList<Place>()
    private var namedPlaces: SeoulPlaceIndex? = null
    private var quickDestination: Place? = null
    private val savedPlacesStore = SavedPlacesStore(application.noBackupFilesDir)

    init {
        loadFacilities()
        loadSavedPlaces()
    }

    fun loadSavedPlaces() {
        if (savedPlacesLoading || savedPlacesReady) return
        savedPlacesLoading = true
        savedPlacesProblem = null
        viewModelScope.launch {
            try {
                savedPlaces = withContext(Dispatchers.IO) { savedPlacesStore.read() }
                savedPlacesReady = true
            } catch (_: IOException) {
                savedPlacesProblem = "저장한 장소를 불러오지 못했어요."
            } catch (_: IllegalArgumentException) {
                savedPlacesProblem = "저장한 장소를 읽을 수 없어요."
            } finally {
                savedPlacesLoading = false
            }
        }
    }

    fun isSavedPlace(place: Place): Boolean {
        val key = place.savedPlaceKey()
        return savedPlaces.any { it.savedPlaceKey() == key }
    }

    fun toggleSavedPlace(place: Place) {
        if (isSavedPlace(place)) removeSavedPlace(place) else savePlaces(listOf(place) + savedPlaces)
    }

    fun removeSavedPlace(place: Place) {
        val key = place.savedPlaceKey()
        val remaining = savedPlaces.filterNot { it.savedPlaceKey() == key }
        if (remaining.size != savedPlaces.size) savePlaces(remaining)
    }

    private fun savePlaces(places: List<Place>) {
        if (!canEditSavedPlaces) return
        savingPlaces = true
        savedPlacesProblem = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { savedPlacesStore.write(places) }
                savedPlaces = places
            } catch (_: IOException) {
                savedPlacesProblem = "저장한 장소를 변경하지 못했어요. 다시 시도해 주세요."
                if (panel == null) message = savedPlacesProblem
            } finally {
                savingPlaces = false
            }
        }
    }

    fun loadFacilities() {
        if (facilityLoadJob?.isActive == true) return
        datasetError = false
        facilityLoadJob = viewModelScope.launch {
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
        updateFilters(if (type in filters) filters - type else filters + type)
    }

    fun allFilters() {
        updateFilters(FacilityType.entries.toSet())
    }

    fun clearFilters() {
        updateFilters(emptySet())
    }

    private fun updateFilters(selected: Set<FacilityType>) {
        filters = selected
        val hidden = (FacilityType.entries - selected).mapTo(mutableSetOf()) { it.name }
        mapPreferences.edit().putStringSet("hidden_facilities", hidden).apply()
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
            setEndpoint(endpoint, place ?: Place("지도에서 고른 위치", point))
            picking = null
        } else if (tab == MainTab.MAP) {
            selectPlace(place ?: Place("지도에서 고른 위치", point), move = false)
        }
    }

    fun beginMapPick(endpoint: Endpoint) {
        if (endpoint == Endpoint.START) cancelRouteLocation()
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
        val tabChanged = tab != destination
        if (tabChanged) cancelRouteLocation()
        tab = destination
        if (tabChanged && destination == MainTab.ROUTE && showingRouteResults) fitRouteResults()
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
        if (routeBusy) clearResults() else showingRouteResults = false
    }

    fun reopenRouteResults() {
        showingRouteResults = routes != null || routeBusy
        if (showingRouteResults) fitRouteResults()
    }

    fun beginSearch(endpoint: Endpoint? = null) {
        if (endpoint == Endpoint.START) cancelRouteLocation()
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
        if (endpoint == Endpoint.START || routeLocationRequest?.action == LocationAction.QUICK_ROUTE) {
            cancelRouteLocation()
        } else {
            quickDestination = null
        }
        message = null
        clearResults()
        when (endpoint) {
            Endpoint.START -> start = place
            Endpoint.DESTINATION -> destination = place
        }
    }

    fun swapRouteEndpoints() {
        val origin = start
        val target = destination
        if (origin == null && target == null) return

        cancelRouteLocation()
        clearResults()
        message = null
        start = target
        destination = origin
    }

    fun beginLocationRequest(action: LocationAction): LocationRequest = when (action) {
        LocationAction.ROUTE_START, LocationAction.QUICK_ROUTE -> {
            message = null
            LocationRequest(action, ++routeLocationRevision).also { routeLocationRequest = it }
        }
        else -> LocationRequest(action)
    }

    fun isLocationRequestCurrent(request: LocationRequest): Boolean = when (request.action) {
        LocationAction.ROUTE_START -> tab == MainTab.ROUTE && request == routeLocationRequest
        LocationAction.QUICK_ROUTE -> tab == MainTab.ROUTE && request == routeLocationRequest &&
            quickDestination != null && quickDestination == destination
        else -> true
    }

    fun finishLocationRequest(request: LocationRequest) {
        if (request == routeLocationRequest) cancelRouteLocation()
    }

    private fun cancelRouteLocation() {
        routeLocationRequest = null
        quickDestination = null
    }

    fun onLocation(point: RoutePoint, request: LocationRequest, approximate: Boolean) {
        if (!isLocationRequestCurrent(request)) return
        val action = request.action
        userLocation = point
        positionIsApproximate = approximate
        initialLocation = InitialLocation.READY
        if (action == LocationAction.INITIAL) {
            if (mayCenterOnInitialLocation) moveTo(point, if (approximate) 14.4 else 16.1)
        } else if (action == LocationAction.ROUTE_START) {
            setEndpoint(Endpoint.START, Place(if (approximate) "내 위치 (대략)" else "내 위치", point))
        } else if (action == LocationAction.QUICK_ROUTE) {
            if (start == null && panel == null && picking == null) {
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
        if (awaitingRouteLocation) return
        val origin = start ?: return
        val target = destination ?: return
        val data = repository ?: return
        message = null
        if (origin.point == target.point) {
            routeError = "출발지와 목적지가 같아요. 다른 장소를 선택해 주세요."
            return
        }
        if (!data.coverageContains(origin.point.latitude, origin.point.longitude) ||
            !data.coverageContains(target.point.latitude, target.point.longitude)
        ) {
            routeError = "서울 안의 출발지와 목적지를 선택해 주세요."
            return
        }
        clearResults()
        showingRouteResults = true
        routeProgress = if (graphLoad?.isCompleted == true) RouteProgress.CALCULATING else RouteProgress.LOADING_GRAPH
        val generation = routeGeneration
        routingJob = viewModelScope.launch {
            try {
                val engine = loadRouteGraph().await()
                if (generation != routeGeneration) return@launch
                routeProgress = RouteProgress.CALCULATING
                val result = runInterruptible(Dispatchers.Default) {
                    engine.routes(origin.point, target.point, data.all.map {
                        RouteFacility(it.id, it.latitude, it.longitude)
                    })
                }
                if (generation != routeGeneration) return@launch
                routes = result
                if (result == null) {
                    routeError = "연결된 도보 경로를 찾지 못했어요. 출발지나 목적지를 가까운 보행로로 옮겨 보세요."
                } else if (tab == MainTab.ROUTE && showingRouteResults) {
                    fitRouteResults()
                }
            } catch (error: java.io.IOException) {
                if (generation == routeGeneration) routeError = "도보 데이터를 열 수 없어요. 다시 시도해 주세요."
            } catch (error: IllegalArgumentException) {
                if (generation == routeGeneration) routeError = "도보 경로를 계산할 수 없어요. 다른 출발지나 목적지를 선택해 주세요."
            } finally {
                if (generation == routeGeneration) routeProgress = null
            }
        }
    }

    private fun fitRouteResults() {
        val result = routes ?: return
        val points = if (useAlternative && result.alternative != null) result.alternative.points
            else result.standard.points + result.alternative?.points.orEmpty()
        cameraRequest = CameraRequest(points)
    }

    private fun loadRouteGraph(): Deferred<RouteRouter> = graphLoad ?: viewModelScope.async(start = CoroutineStart.LAZY) {
        try {
            runInterruptible(Dispatchers.IO) {
                getApplication<Application>().assets.open(RouteRouter.ASSET_NAME).use(RouteRouter::load)
            }
        } catch (error: IOException) {
            graphLoad = null
            throw error
        } catch (error: IllegalArgumentException) {
            graphLoad = null
            throw IOException("Invalid pedestrian graph", error)
        }
    }.also { graphLoad = it }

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
        routeProgress = null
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

private fun NamedPlace.asPlace() = Place(name, RoutePoint(latitude, longitude), address, category = type.label)

internal fun distanceMeters(a: RoutePoint, b: RoutePoint): Int {
    val dy = (a.latitude - b.latitude) * 111_195
    val dx = (a.longitude - b.longitude) * 111_195 * cos(Math.toRadians((a.latitude + b.latitude) / 2))
    return hypot(dx, dy).roundToInt()
}
