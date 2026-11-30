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
internal enum class LocationAction(val setsRouteOrigin: Boolean = false) {
    INITIAL, CENTER, AUTO_ROUTE_START(true), ROUTE_START(true), QUICK_ROUTE(true), SHARE,
}
internal data class LocationRequest(val action: LocationAction, val routeRevision: Int? = null) {
    fun isCurrent(activeRouteRequest: LocationRequest?, inRoute: Boolean): Boolean =
        !action.setsRouteOrigin || (inRoute && this == activeRouteRequest)
}
internal const val CURRENT_ORIGIN_MAX_AGE_NANOS = 60_000_000_000L

internal fun isRecentLocationFix(fixTimeNanos: Long, nowNanos: Long, maxAgeNanos: Long): Boolean =
    fixTimeNanos > 0 && fixTimeNanos <= nowNanos && nowNanos - fixTimeNanos <= maxAgeNanos

internal enum class LocationFailure(val hint: String) {
    PERMISSION("위치 권한을 허용하거나 지도에서 위치를 선택해 주세요."),
    UNAVAILABLE("현재 위치를 찾지 못했어요. 위치 설정을 확인하거나 지도에서 골라 주세요."),
}
internal sealed interface RouteOrigin {
    data object Default : RouteOrigin
    data object Manual : RouteOrigin
    data class Current(val fixTimeNanos: Long) : RouteOrigin
    data class Unavailable(val reason: LocationFailure) : RouteOrigin

    fun isOutdated(nowNanos: Long): Boolean =
        this is Current && !isRecentLocationFix(fixTimeNanos, nowNanos, CURRENT_ORIGIN_MAX_AGE_NANOS)
}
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
    var savedPlaces by mutableStateOf<List<SavedPlace>>(emptyList())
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
    val needsAutomaticRouteOrigin: Boolean get() = tab == MainTab.ROUTE && !showingRouteResults &&
        routeOrigin == RouteOrigin.Default && !awaitingRouteLocation &&
        picking != Endpoint.START && !(panel == Panel.SEARCH && searchEndpoint == Endpoint.START)
    val currentOriginPending: Boolean get() = awaitingRouteLocation || needsAutomaticRouteOrigin
    val originFailure: LocationFailure? get() = (routeOrigin as? RouteOrigin.Unavailable)?.reason
    val usesCurrentOrigin: Boolean get() = routeOrigin != RouteOrigin.Manual || awaitingRouteLocation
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
    private var searchDataLoading by mutableStateOf(false)
    private var placeDataAvailable by mutableStateOf(false)
    val searchDataAvailable: Boolean get() = repository != null || placeDataAvailable

    private var searchJob: Job? = null
    private var facilityLoadJob: Job? = null
    private var routingJob: Job? = null
    private var graphLoad: Deferred<RouteRouter>? = null
    private var routeGeneration = 0
    private var routeLocationRevision = 0
    private var routeLocationRequest by mutableStateOf<LocationRequest?>(null)
    private var routeOrigin by mutableStateOf<RouteOrigin>(RouteOrigin.Default)
    private var nextUpdateCheck = 0L
    private var helpReturnPanel: Panel? = null
    private var places = emptyList<Place>()
    private var namedPlaces: SeoulPlaceIndex? = null
    private var compareAfterLocation: Place? = null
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

    fun savedPlaceFor(place: Place): SavedPlace? {
        val key = place.savedPlaceKey()
        return savedPlaces.firstOrNull { it.key == key }
    }

    fun placeDisplayName(place: Place): String = savedPlaceFor(place)?.displayName ?: place.name

    fun savePlace(place: Place, name: String = "", onSaved: (() -> Unit)? = null) {
        if (!canEditSavedPlaces || savedPlaceFor(place) != null) return
        val entry = SavedPlace(place).withName(name) ?: return
        savePlaces(listOf(entry) + savedPlaces, onSaved)
    }

    fun renameSavedPlace(place: Place, name: String, onSaved: () -> Unit) {
        if (!canEditSavedPlaces) return
        val existing = savedPlaceFor(place) ?: return
        val renamed = existing.withName(name) ?: return
        if (existing == renamed) {
            savedPlacesProblem = null
            onSaved()
            return
        }
        savePlaces(savedPlaces.map { if (it.key == existing.key) renamed else it }, onSaved)
    }

    fun removeSavedPlace(place: Place) {
        val key = place.savedPlaceKey()
        val remaining = savedPlaces.filterNot { it.key == key }
        if (remaining.size != savedPlaces.size) savePlaces(remaining)
    }

    private fun savePlaces(places: List<SavedPlace>, onSaved: (() -> Unit)? = null) {
        if (!canEditSavedPlaces) return
        savingPlaces = true
        savedPlacesProblem = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { savedPlacesStore.write(places) }
                savedPlaces = places
                onSaved?.invoke()
            } catch (_: IOException) {
                savedPlacesProblem = "저장한 장소를 변경하지 못했어요. 다시 시도해 주세요."
                if (panel == null && onSaved == null) message = savedPlacesProblem
            } finally {
                savingPlaces = false
            }
        }
    }

    fun loadFacilities() {
        if (facilityLoadJob?.isActive == true) return
        datasetError = false
        searchDataLoading = true
        facilityLoadJob = viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                repository = withContext(Dispatchers.IO) { FacilityRepository.load(app) }
            } catch (error: java.io.IOException) {
                datasetError = true
            } catch (error: org.json.JSONException) {
                datasetError = true
            } catch (error: IllegalArgumentException) {
                datasetError = true
            }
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
            placeDataAvailable = namedPlaces != null || places.isNotEmpty()
            searchDataLoading = false
            if (panel == Panel.SEARCH && searchText.isNotBlank()) search(searchText)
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
        if (endpoint == Endpoint.START) cancelRouteLocation() else compareAfterLocation = null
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
        if (tabChanged && destination == MainTab.ROUTE) {
            if (showingRouteResults) fitRouteResults() else prepareRouteOrigin()
        }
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
        prepareRouteOrigin()
    }

    fun reopenRouteResults() {
        showingRouteResults = routes != null || routeBusy
        if (showingRouteResults) fitRouteResults()
    }

    fun beginSearch(endpoint: Endpoint? = null) {
        if (endpoint == Endpoint.START) cancelRouteLocation()
        if (endpoint == Endpoint.DESTINATION) compareAfterLocation = null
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
        searching = query.isNotEmpty() && (searchDataLoading || searchDataAvailable)
        if (!searching || searchDataLoading) return
        val center = viewport?.center ?: CITY_CENTER
        val facilities = repository?.all.orEmpty()
        val indexedPlaces = places
        val namedIndex = namedPlaces
        val forEndpoint = searchEndpoint != null
        searchJob = viewModelScope.launch {
            delay(130)
            searchResults = withContext(Dispatchers.Default) {
                val namedMatches = namedIndex?.search(query, center.latitude, center.longitude) { ensureActive() }
                    .orEmpty().map(NamedPlace::asPlace)
                rankPlaceSearch(query, center, namedMatches, indexedPlaces, facilities, forEndpoint) { ensureActive() }
            }
            searching = false
        }
    }

    fun chooseSearch(place: Place) {
        val endpoint = searchEndpoint
        if (endpoint != null) {
            setEndpoint(endpoint, place)
            panel = null
            val points = listOfNotNull(start?.point, destination?.point).distinct()
            if (points.size == 1) moveTo(place.point, 16.2)
            else cameraRequest = CameraRequest(points)
            return
        }
        selectPlace(place, move = true)
    }

    fun routeToSelected(): Boolean {
        val place = selectedPlace ?: return false
        setEndpoint(Endpoint.DESTINATION, place)
        cancelRouteLocation()
        start = null
        routeOrigin = RouteOrigin.Default
        clearSelectedPlace()
        openTab(MainTab.ROUTE)
        compareAfterLocation = place
        return true
    }

    fun setEndpoint(endpoint: Endpoint, place: Place) {
        message = null
        clearResults()
        when (endpoint) {
            Endpoint.START -> {
                cancelRouteLocation()
                routeOrigin = RouteOrigin.Manual
                start = place
            }
            Endpoint.DESTINATION -> {
                compareAfterLocation = null
                destination = place
            }
        }
    }

    fun swapRouteEndpoints() {
        val origin = start
        val target = destination
        if (origin == null && target == null) return

        cancelRouteLocation()
        clearResults()
        message = null
        routeOrigin = RouteOrigin.Manual
        start = target
        destination = origin
    }

    fun beginLocationRequest(action: LocationAction): LocationRequest {
        if (!action.setsRouteOrigin) return LocationRequest(action)
        message = null
        refreshOutdatedRouteOrigin()
        if (start == null) routeOrigin = RouteOrigin.Default
        return LocationRequest(action, ++routeLocationRevision).also { routeLocationRequest = it }
    }

    fun isLocationRequestCurrent(request: LocationRequest): Boolean =
        request.isCurrent(routeLocationRequest, inRoute = tab == MainTab.ROUTE)

    fun finishLocationRequest(request: LocationRequest) {
        if (request == routeLocationRequest) routeLocationRequest = null
    }

    private fun cancelRouteLocation() {
        routeLocationRequest = null
        compareAfterLocation = null
    }

    fun resumeRouteOriginWithPermission() {
        if (routeOrigin == RouteOrigin.Unavailable(LocationFailure.PERMISSION)) routeOrigin = RouteOrigin.Default
    }

    fun failLocationRequest(request: LocationRequest, reason: LocationFailure) {
        if (!isLocationRequestCurrent(request) || !request.action.setsRouteOrigin) return
        if (start == null) routeOrigin = RouteOrigin.Unavailable(reason)
        compareAfterLocation = null
        finishLocationRequest(request)
    }

    private fun prepareRouteOrigin() {
        if (routeOrigin is RouteOrigin.Unavailable) routeOrigin = RouteOrigin.Default
        refreshOutdatedRouteOrigin()
    }

    private fun refreshOutdatedRouteOrigin(): Boolean {
        if (!routeOrigin.isOutdated(SystemClock.elapsedRealtimeNanos())) return false
        routeOrigin = RouteOrigin.Default
        start = null
        clearResults()
        return true
    }

    fun onLocation(point: RoutePoint, request: LocationRequest, approximate: Boolean, fixTimeNanos: Long) {
        if (!isLocationRequestCurrent(request)) return
        val action = request.action
        if (action.setsRouteOrigin &&
            !isRecentLocationFix(fixTimeNanos, SystemClock.elapsedRealtimeNanos(), CURRENT_ORIGIN_MAX_AGE_NANOS)
        ) {
            failLocationRequest(request, LocationFailure.UNAVAILABLE)
            return
        }
        userLocation = point
        positionIsApproximate = approximate
        initialLocation = InitialLocation.READY
        if (action == LocationAction.INITIAL) {
            if (mayCenterOnInitialLocation) moveTo(point, if (approximate) 14.4 else 16.1)
        } else if (action.setsRouteOrigin) {
            finishLocationRequest(request)
            val compare = compareAfterLocation != null && compareAfterLocation == destination && panel == null && picking == null
            compareAfterLocation = null
            message = null
            clearResults()
            routeOrigin = RouteOrigin.Current(fixTimeNanos)
            start = Place(if (approximate) "내 위치 (대략)" else "내 위치", point)
            if (compare) compareRoutes()
        } else if (action == LocationAction.CENTER) {
            moveTo(point, if (approximate) 14.4 else 16.6)
        }
    }

    fun cancelInitialCentering() {
        mayCenterOnInitialLocation = false
    }

    fun onManualMapMove() {
        cancelInitialCentering()
        cameraRequest = null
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

    fun showWholeRoute() = fitRouteResults(includeAll = true)

    fun compareRoutes() {
        if (awaitingRouteLocation) return
        val target = destination ?: return
        if (refreshOutdatedRouteOrigin()) {
            compareAfterLocation = target
            return
        }
        val origin = start ?: return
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

    private fun fitRouteResults(includeAll: Boolean = false) {
        val result = routes ?: return
        val points = if (!includeAll && useAlternative && result.alternative != null) result.alternative.points
            else result.overviewPoints(start?.point, destination?.point)
        cancelInitialCentering()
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

internal fun RouteOptions.overviewPoints(origin: RoutePoint?, destination: RoutePoint?): List<RoutePoint> =
    standard.points + alternative?.points.orEmpty() + listOfNotNull(origin, destination)

internal fun Facility.point() = RoutePoint(latitude, longitude)

internal fun Facility.asPlace() = Place(name, point(), address, this)

private fun NamedPlace.asPlace() = Place(name, RoutePoint(latitude, longitude), address, category = type.label)

internal fun distanceMeters(a: RoutePoint, b: RoutePoint): Int {
    val dy = (a.latitude - b.latitude) * 111_195
    val dx = (a.longitude - b.longitude) * 111_195 * cos(Math.toRadians((a.latitude + b.latitude) / 2))
    return hypot(dx, dy).roundToInt()
}
