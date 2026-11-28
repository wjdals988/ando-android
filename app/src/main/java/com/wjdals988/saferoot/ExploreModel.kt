package com.wjdals988.saferoot

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityRepository
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RouteFacility
import com.wjdals988.saferoot.routing.RouteOptions
import com.wjdals988.saferoot.routing.RoutePoint
import com.wjdals988.saferoot.routing.RouteRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

internal val CITY_CENTER = RoutePoint(37.5818, 127.0556)
internal const val CITY_ZOOM = 16.0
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

internal enum class Panel { NEARBY, DETAIL, SEARCH, PLAN, RESULTS, HELP, ABOUT }
internal enum class Endpoint(val title: String) { START("출발지"), DESTINATION("목적지") }
internal enum class LocationAction { CENTER, ROUTE_START, SHARE }

internal class ExploreModel(application: Application) : AndroidViewModel(application) {
    var repository by mutableStateOf<FacilityRepository?>(null)
        private set
    var datasetError by mutableStateOf(false)
        private set
    var panel by mutableStateOf<Panel?>(null)
    var filters by mutableStateOf(FacilityType.entries.toSet())
        private set
    var viewport by mutableStateOf<Viewport?>(null)
    var cameraRequest by mutableStateOf<CameraRequest?>(null)
        private set
    var selected by mutableStateOf<Facility?>(null)
        private set
    var userLocation by mutableStateOf<RoutePoint?>(null)
        private set
    var locationBusy by mutableStateOf(false)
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
    var searchResults by mutableStateOf<List<Place>>(emptyList())
        private set

    private var searchJob: Job? = null
    private var routingJob: Job? = null
    private var router: RouteRouter? = null
    private var routeGeneration = 0
    private var helpReturnPanel: Panel? = null
    private var places = emptyList<Place>()

    init {
        loadFacilities()
    }

    fun loadFacilities() {
        datasetError = false
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                repository = withContext(Dispatchers.IO) { FacilityRepository.load(app) }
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
        selected = facility
        panel = Panel.DETAIL
        if (move) moveTo(facility.point())
    }

    fun onMapTap(point: RoutePoint, facilityId: String?) {
        val endpoint = picking
        if (endpoint != null) {
            val facility = facilityId?.let { repository?.find(it) }
            val name = if (endpoint == Endpoint.START) "지도에서 고른 출발지" else "지도에서 고른 목적지"
            val place = facility?.asPlace() ?: Place(name, point)
            setEndpoint(endpoint, place)
            picking = null
            panel = Panel.PLAN
        } else if (facilityId != null) {
            repository?.find(facilityId)?.let { select(it, move = false) }
        }
    }

    fun beginMapPick(endpoint: Endpoint) {
        panel = null
        picking = endpoint
    }

    fun cancelMapPick() {
        picking = null
        panel = Panel.PLAN
    }

    fun beginSearch(endpoint: Endpoint? = null) {
        searchEndpoint = endpoint
        searchText = ""
        searchResults = emptyList()
        searchJob?.cancel()
        panel = Panel.SEARCH
    }

    fun search(text: String) {
        searchText = text
        searchJob?.cancel()
        val query = text.trim()
        if (query.isEmpty()) {
            searchResults = emptyList()
            return
        }
        val center = viewport?.center ?: CITY_CENTER
        val facilities = repository?.all.orEmpty()
        val indexedPlaces = places
        searchJob = viewModelScope.launch {
            searchResults = withContext(Dispatchers.Default) {
                val words = query.split(Regex("\\s+"))
                fun matches(value: String) = words.all { value.contains(it, ignoreCase = true) }
                val foundPlaces = indexedPlaces.filter { matches(it.name) }
                val foundFacilities = facilities.asSequence().filter {
                    matches("${it.name} ${it.address}")
                }.map(Facility::asPlace)
                (foundPlaces.asSequence() + foundFacilities)
                    .sortedWith(
                        compareByDescending<Place> { it.name.equals(query, ignoreCase = true) }
                            .thenByDescending { it.name.startsWith(query, ignoreCase = true) }
                            .thenBy { distanceMeters(center, it.point) },
                    )
                    .take(36)
                    .toList()
            }
        }
    }

    fun chooseSearch(place: Place) {
        val endpoint = searchEndpoint
        if (endpoint != null) {
            setEndpoint(endpoint, place)
            panel = Panel.PLAN
            return
        }
        if (place.facility != null) {
            select(place.facility, move = true)
        } else {
            moveTo(place.point)
            panel = null
        }
    }

    fun routeToSelected() {
        selected?.let { setEndpoint(Endpoint.DESTINATION, it.asPlace()) }
        panel = Panel.PLAN
    }

    fun setEndpoint(endpoint: Endpoint, place: Place) {
        clearResults()
        when (endpoint) {
            Endpoint.START -> start = place
            Endpoint.DESTINATION -> destination = place
        }
    }

    fun onLocation(point: RoutePoint, action: LocationAction, approximate: Boolean) {
        userLocation = point
        if (action == LocationAction.ROUTE_START) {
            setEndpoint(Endpoint.START, Place(if (approximate) "내 위치 (대략)" else "내 위치", point))
            panel = Panel.PLAN
        } else if (action == LocationAction.CENTER) {
            moveTo(point, if (approximate) 14.0 else 16.2)
        }
    }

    fun moveToCity() = moveTo(CITY_CENTER, CITY_ZOOM)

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
        panel = Panel.RESULTS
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
            panel == Panel.SEARCH && searchEndpoint != null -> Panel.PLAN
            else -> null
        }
        message = null
    }

    private fun clearResults() {
        routeGeneration++
        routingJob?.cancel()
        routeBusy = false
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

internal fun distanceMeters(a: RoutePoint, b: RoutePoint): Int {
    val dy = (a.latitude - b.latitude) * 111_195
    val dx = (a.longitude - b.longitude) * 111_195 * cos(Math.toRadians((a.latitude + b.latitude) / 2))
    return hypot(dx, dy).roundToInt()
}
