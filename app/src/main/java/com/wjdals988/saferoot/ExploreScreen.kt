@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wjdals988.saferoot

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RoutePath
import com.wjdals988.saferoot.routing.RoutePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.text.NumberFormat

@Composable
internal fun ExploreScreen(
    model: ExploreModel,
    map: MapSurface,
    locate: (LocationAction) -> Unit,
    dial: () -> Unit,
    openLink: (String) -> Unit,
) {
    var basemap by remember(map) { mutableStateOf(map.basemapState) }
    val snackbar = remember { SnackbarHostState() }
    val systemDark = isSystemInDarkTheme()
    val nightMap = model.mapTheme == MapTheme.NIGHT || (model.mapTheme == MapTheme.SYSTEM && systemDark)
    val viewport = model.viewport
    val repo = model.repository
    val filters = model.filters

    val visible = produceState(emptyList<Facility>(), repo, viewport, filters) {
        value = withContext(Dispatchers.Default) {
            if (repo == null || viewport == null || viewport.zoom < FACILITY_ZOOM) emptyList() else {
                repo.query(viewport.south, viewport.west, viewport.north, viewport.east, filters)
            }
        }
    }.value
    val nearby by produceState(emptyList<Facility>(), repo, viewport?.center) {
        value = withContext(Dispatchers.Default) {
            val center = viewport?.center ?: CITY_CENTER
            repo?.query(
                center.latitude - 0.014, center.longitude - 0.017,
                center.latitude + 0.014, center.longitude + 0.017,
            ).orEmpty().asSequence()
                .map { it to distanceMeters(center, it.point()) }
                .filter { (_, meters) -> meters <= 1_500 }
                .sortedBy { it.second }
                .map { it.first }
                .toList()
        }
    }
    val routes = model.routes
    val useAlternative = model.useAlternative
    val start = model.start?.point
    val destination = model.destination?.point
    val userLocation = model.userLocation
    val selection = model.selected?.point()?.takeIf { model.panel == Panel.DETAIL }
    val cameraRequest = model.cameraRequest
    SideEffect {
        map.onViewport = { model.viewport = it }
        map.onTap = model::onMapTap
        map.onManualMove = model::cancelInitialCentering
        map.onBasemapState = { basemap = it }
        map.setNightMode(nightMap)
        map.render(
            visible, routes, useAlternative, start, destination, userLocation, selection, cameraRequest,
        )
    }

    LaunchedEffect(model.message, model.panel) {
        val message = model.message ?: return@LaunchedEffect
        if (model.panel != null && model.panel != Panel.RESULTS) return@LaunchedEffect
        snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
        if (model.message == message) model.message = null
    }

    BackHandler(model.picking != null || model.panel == Panel.RESULTS) {
        if (model.picking != null) model.cancelMapPick() else model.panel = null
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val panelMaxHeight = maxHeight * 0.78f
        val dockMaxHeight = maxHeight * 0.48f
        val wide = maxWidth >= 620.dp && maxHeight < 550.dp
        val anyPosition = viewport?.center ?: CITY_CENTER
        val outside = repo != null && !repo.coverageContains(anyPosition.latitude, anyPosition.longitude)
        val filteredCount = nearby.count { it.type in filters }
        val pane: @Composable (Modifier) -> Unit = { modifier ->
            MapPane(
                model = model, map = map, basemap = basemap, outside = outside,
                nightMap = nightMap, locate = locate,
                modifier = modifier,
            )
        }
        val dock: @Composable (Modifier) -> Unit = { modifier ->
            if (model.panel == Panel.RESULTS && model.picking == null) {
                RouteResults(model, modifier)
            } else if (model.picking == null) {
                ActionDock(
                    nearbyCount = filteredCount.takeIf { repo != null && viewport != null },
                    outside = outside,
                    onNearby = { model.panel = Panel.NEARBY },
                    onRoute = {
                        model.cancelInitialCentering()
                        model.panel = if (model.routes != null || model.routeBusy) Panel.RESULTS else Panel.PLAN
                    },
                    onShare = { locate(LocationAction.SHARE) },
                    onHelp = model::openHelp,
                    locationBusy = model.locationBusy,
                    modifier = modifier,
                )
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (model.picking == null) {
                MapHeader(onSearch = { model.beginSearch() }, onInfo = { model.panel = Panel.ABOUT })
            } else {
                LocationPickerBar(model.picking!!, model::cancelMapPick)
            }
            if (wide && model.picking == null) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    pane(Modifier.weight(1f).fillMaxHeight())
                    dock(Modifier.width(300.dp).fillMaxHeight())
                }
            } else {
                pane(Modifier.weight(1f).fillMaxWidth())
                dock(Modifier.fillMaxWidth().heightIn(max = dockMaxHeight))
            }
        }
        Box(Modifier.align(Alignment.BottomCenter)) { SnackbarHost(snackbar) }

        val panel = model.panel
        if (panel != null && panel != Panel.RESULTS) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = model::backFromPanel,
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surface,
                dragHandle = { BottomSheetDefaults.DragHandle() },
            ) {
                Box(Modifier.heightIn(max = panelMaxHeight).fillMaxWidth()) {
                    when (panel) {
                        Panel.NEARBY -> NearbySheet(nearby, anyPosition, model)
                        Panel.DETAIL -> model.selected?.let { FacilitySheet(it, model::routeToSelected) }
                        Panel.SEARCH -> SearchSheet(model)
                        Panel.PLAN -> PlanSheet(model, locate)
                        Panel.HELP -> HelpSheet(dial, model::backFromPanel, model.message)
                        Panel.ABOUT -> AboutSheet(model, openLink)
                        Panel.FILTERS -> FilterSheet(model)
                        Panel.RESULTS -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun MapPane(
    model: ExploreModel,
    map: MapSurface,
    basemap: BasemapState,
    outside: Boolean,
    nightMap: Boolean,
    locate: (LocationAction) -> Unit,
    modifier: Modifier,
) {
    val viewport = model.viewport
    val colors = MaterialTheme.colorScheme
    val filters = model.filters
    var keyboardFocus by remember { mutableStateOf(false) }
    val nudgeActions = listOf(
        CustomAccessibilityAction("지도 북쪽으로 이동") { model.nudgeMap(0.25, 0.0) },
        CustomAccessibilityAction("지도 남쪽으로 이동") { model.nudgeMap(-0.25, 0.0) },
        CustomAccessibilityAction("지도 서쪽으로 이동") { model.nudgeMap(0.0, -0.25) },
        CustomAccessibilityAction("지도 동쪽으로 이동") { model.nudgeMap(0.0, 0.25) },
    )
    Box(modifier.background(if (nightMap) MapNightPaper else MapDayPaper)) {
        AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize())
        Box(
            Modifier.matchParentSize()
                .semantics {
                    contentDescription = "안전시설 지도. 같은 시설을 주변 시설 목록에서 볼 수 있어요."
                    customActions = nudgeActions
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                        Key.DirectionUp -> model.nudgeMap(0.25, 0.0)
                        Key.DirectionDown -> model.nudgeMap(-0.25, 0.0)
                        Key.DirectionLeft -> model.nudgeMap(0.0, -0.25)
                        Key.DirectionRight -> model.nudgeMap(0.0, 0.25)
                        else -> false
                    }
                }
                .onFocusChanged { keyboardFocus = it.isFocused }
                .focusable()
                .then(if (keyboardFocus) Modifier.border(2.dp, colors.primary) else Modifier),
        )

        Column(
            Modifier.align(Alignment.TopStart).padding(start = 12.dp, end = 72.dp, top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (model.picking == null) {
                Surface(
                    onClick = { model.panel = Panel.FILTERS }, shape = CircleShape,
                    color = colors.surface, border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Mark(Glyph.Layers, colors.primary, size = 19.dp)
                        Text(
                            if (filters.size == FacilityType.entries.size) "시설 필터" else "시설 필터 ${filters.size}개",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            val initial = model.initialLocation
            when {
                initial in setOf(InitialLocation.PERMISSION, InitialLocation.FIXING) ->
                    MapMessage("현재 위치 확인 중…")
                initial == InitialLocation.DENIED && model.picking == null ->
                    MapMessage("내 위치를 표시하려면 권한이 필요해요", "내 위치 켜기") { locate(LocationAction.CENTER) }
                initial == InitialLocation.UNAVAILABLE && model.picking == null ->
                    MapMessage("현재 위치를 찾지 못했어요", "재시도") { locate(LocationAction.CENTER) }
                outside -> MapMessage("서울에서 시설과 도보 경로를 제공해요", "서울 보기", model::moveToCity)
                model.datasetError -> MapMessage("시설 정보를 열 수 없어요", "다시 시도", model::loadFacilities)
                model.repository == null -> MapMessage("시설 정보 불러오는 중…")
                viewport != null && viewport.zoom < FACILITY_ZOOM && filters.isNotEmpty() ->
                    MapMessage("확대하면 시설이 표시돼요")
            }
            when (basemap) {
                BasemapState.LOADING -> MapMessage("배경 지도 불러오는 중…")
                BasemapState.UNAVAILABLE -> MapMessage(
                    if (outside) "배경 지도 연결이 끊겼어요" else "서울 오프라인 지도", "다시 연결", map::retryStyle,
                )
                BasemapState.ONLINE -> Unit
            }
        }

        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapButton(
                if (model.positionIsApproximate) "대략적인 내 위치로 이동" else "내 위치로 이동",
                Glyph.Location, enabled = !model.locationBusy,
            ) { locate(LocationAction.CENTER) }
            Surface(
                shape = RoundedCornerShape(16.dp), color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Column {
                    GlyphButton("지도 확대", Glyph.Plus, colors.onSurface) {
                        model.cancelInitialCentering()
                        map.zoomBy(1.0)
                    }
                    HorizontalDivider(Modifier.width(48.dp), color = colors.outlineVariant)
                    GlyphButton("지도 축소", Glyph.Minus, colors.onSurface) {
                        model.cancelInitialCentering()
                        map.zoomBy(-1.0)
                    }
                }
            }
        }
        map.attribution?.let { attribution ->
            Text(
                if (basemap == BasemapState.UNAVAILABLE) "© OpenStreetMap" else attribution,
                modifier = Modifier.align(Alignment.BottomStart)
                    .background(colors.surface, RoundedCornerShape(topEnd = 8.dp))
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
            )
        }
        if (model.picking != null) {
            Box(
                modifier = Modifier.align(Alignment.Center).background(colors.surface, CircleShape).padding(6.dp),
            ) {
                Mark(Glyph.Plus, colors.primary, size = 24.dp)
            }
            Button(
                onClick = { viewport?.center?.let { model.onMapTap(it, null) } },
                enabled = viewport != null,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 42.dp),
            ) { Text("지도 중심을 선택") }
        }
    }
}

@Composable
private fun MapHeader(onSearch: () -> Unit, onInfo: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(37.dp).background(Navy, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Mark(Glyph.Brand, Mint, size = 23.dp)
        }
        if (LocalDensity.current.fontScale <= 1.3f) {
            Text("길곁", modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        Surface(
            onClick = onSearch, shape = CircleShape, color = colors.surfaceVariant,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Mark(Glyph.Search, colors.primary, size = 19.dp)
                Text("역·시설 검색", style = MaterialTheme.typography.bodyMedium)
            }
        }
        GlyphButton("지도 설정 및 앱 정보", Glyph.Info, colors.onSurfaceVariant, onClick = onInfo)
    }
}

@Composable
private fun FilterSheet(model: ExploreModel) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 20.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SheetHeading("시설 필터", "지도에 표시할 시설을 고르세요.")
                }
                TextButton(onClick = model::allFilters) { Text("전체 선택") }
            }
        }
        items(FacilityType.entries, key = { it.name }) { type ->
            val active = type in model.filters
            Surface(
                onClick = { model.toggle(type) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { selected = active },
            ) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(34.dp).background(type.tint, CircleShape), contentAlignment = Alignment.Center) {
                        Mark(type.glyph, Navy, size = 19.dp)
                    }
                    Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Checkbox(checked = active, onCheckedChange = null)
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
        item {
            Button(onClick = model::backFromPanel, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                Text("지도 보기")
            }
        }
    }
}

@Composable
private fun LocationPickerBar(endpoint: Endpoint, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(Glyph.Pin, colors.primary)
        Text("지도에서 ${endpoint.title}를 선택해 주세요", color = colors.onSurface,
            modifier = Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.bodyMedium)
        GlyphButton("위치 선택 취소", Glyph.Close, colors.onSurfaceVariant, onClick = onCancel)
    }
}

@Composable
private fun MapMessage(label: String, action: String? = null, onAction: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(label, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (action != null) {
                TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
            }
        }
    }
}

@Composable
private fun MapButton(label: String, glyph: Glyph, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = colors.surface, border = BorderStroke(1.dp, colors.outlineVariant)) {
        GlyphButton(label, glyph, colors.primary, enabled, onClick)
    }
}

@Composable
private fun GlyphButton(label: String, glyph: Glyph, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(
        onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)
            .semantics { contentDescription = label },
    ) {
        Mark(glyph, if (enabled) color else color.copy(alpha = 0.48f))
    }
}

@Composable
private fun ActionDock(
    nearbyCount: Int?,
    outside: Boolean,
    onNearby: () -> Unit,
    onRoute: () -> Unit,
    onShare: () -> Unit,
    onHelp: () -> Unit,
    locationBusy: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface, modifier = modifier) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp)) {
            Surface(onClick = onNearby, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                Row(
                    Modifier.padding(horizontal = 7.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(32.dp).background(colors.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
                        Mark(Glyph.Pin, colors.primary, size = 18.dp)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("주변 시설", style = MaterialTheme.typography.titleMedium)
                        val summary = when {
                            outside -> "서울 지원 지역 안내"
                            nearbyCount != null -> "지도 중심 1.5 km 이내 ${numberLabel(nearbyCount)}곳"
                            else -> "지도 중심 1.5 km 이내"
                        }
                        Text(summary, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    Mark(Glyph.Arrow, colors.onSurfaceVariant, size = 18.dp)
                }
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRoute, modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                    shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp),
                ) {
                    Mark(Glyph.Route, colors.onPrimary, size = 20.dp)
                    Spacer(Modifier.width(7.dp))
                    Text("도보 경로", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = onShare, enabled = !locationBusy, modifier = Modifier.heightIn(min = 50.dp),
                    shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 11.dp),
                ) {
                    Mark(Glyph.Share, colors.primary, size = 18.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("위치 공유")
                }
                EmergencyButton(onHelp)
            }
        }
    }
}

@Composable
private fun EmergencyButton(onHelp: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onHelp, shape = RoundedCornerShape(14.dp),
        modifier = Modifier.heightIn(min = 50.dp).semantics { contentDescription = "112 도움 요청" },
        border = BorderStroke(1.dp, colors.error),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) {
        Mark(Glyph.Phone, colors.error, size = 17.dp)
        Spacer(Modifier.width(5.dp))
        Text("112", style = MaterialTheme.typography.labelLarge)
    }
}

private fun numberLabel(value: Int): String = NumberFormat.getIntegerInstance(Locale.KOREAN).format(value)

@Composable
private fun NearbySheet(facilities: List<Facility>, center: RoutePoint, model: ExploreModel) {
    val colors = MaterialTheme.colorScheme
    var typeName by rememberSaveable { mutableStateOf<String?>(null) }
    val listed = remember(facilities, model.filters, typeName) {
        if (typeName == null) facilities.filter { it.type in model.filters }
        else facilities.filter { it.type.name == typeName }
    }
    LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 20.dp)) {
        item {
            SheetHeading("주변 시설", "지도 중심에서 1.5 km 이내, 가까운 순서")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = typeName == null, onClick = { typeName = null },
                    label = { Text("지도 필터") }, modifier = Modifier.heightIn(min = 48.dp))
                for (type in FacilityType.entries) {
                    FilterChip(
                        selected = typeName == type.name, onClick = { typeName = type.name },
                        label = { Text(type.label) },
                        leadingIcon = { Mark(type.glyph, colors.primary, size = 16.dp) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
        if (listed.isEmpty()) {
            item {
                Text(
                    if (model.repository == null) "시설 정보를 불러오는 중…"
                    else "이 범위에 해당 시설이 없어요. 다른 유형을 고르거나 지도를 옮겨 보세요.",
                    Modifier.padding(vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        items(listed, key = { it.id }) { facility ->
            PlaceRow(facility.name, listOfNotNull(
                facility.type.label, facility.address.ifBlank { null },
                distanceLabel(distanceMeters(center, facility.point()).toDouble()),
            ).joinToString(", "), facility.type.glyph, facility.type.tint) {
                model.select(facility, move = true)
            }
        }
    }
}

@Composable
private fun FacilitySheet(facility: Facility, onRoute: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 19.dp)) {
        Surface(color = facility.type.tint, contentColor = Navy, shape = CircleShape) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Mark(facility.type.glyph, Navy, size = 17.dp)
                Text(facility.type.label, style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.height(10.dp))
        SheetHeading(facility.name, facility.address.takeIf { it.isNotBlank() })
        if (facility.source.isNotBlank()) {
            Text("출처  ${facility.source}", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        if (facility.updated.isNotBlank()) {
            Text("자료 기준일  ${facility.updated}", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        Text(
            if (facility.type == FacilityType.SAFE_PLACE) "문을 열었는지 현장에서 확인해 주세요."
            else "점등이나 운영 상태는 현장에서 확인해 주세요.",
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
        )
        Button(onClick = onRoute, modifier = Modifier.fillMaxWidth().padding(vertical = 17.dp)) {
            Mark(Glyph.Route, scheme.onPrimary, size = 19.dp)
            Spacer(Modifier.width(8.dp))
            Text("이곳으로 도보 경로 찾기")
        }
    }
}

@Composable
private fun SearchSheet(model: ExploreModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        SheetHeading(model.searchEndpoint?.let { "${it.title} 검색" } ?: "역·시설 검색")
        OutlinedTextField(
            value = model.searchText,
            onValueChange = model::search,
            label = { Text("역·시설 이름 또는 시설 주소") },
            leadingIcon = { Mark(Glyph.Search, MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingIcon = if (model.searchText.isBlank()) null else {
                { GlyphButton("검색어 지우기", Glyph.Close, MaterialTheme.colorScheme.onSurfaceVariant) { model.search("") } }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val endpoint = model.searchEndpoint
        if (endpoint != null) {
            TextButton(onClick = { model.beginMapPick(endpoint) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Mark(Glyph.Pin, MaterialTheme.colorScheme.primary, size = 17.dp)
                Spacer(Modifier.width(8.dp))
                Text("지도에서 ${endpoint.title} 선택")
            }
        }
        if (model.searchText.isBlank()) {
            Text("청량리역 또는 동대문경찰서로 검색해 보세요.", Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        } else if (model.searching && !model.datasetError) {
            Text("시설과 장소 검색 중…", Modifier.padding(vertical = 14.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        } else if (model.datasetError) {
            InlineMessage("검색 데이터를 열 수 없어요. 지도에서 위치를 선택해 주세요.")
        } else if (model.searchResults.isEmpty()) {
            Text("검색 결과가 없어요. 이름을 줄이거나 지도에서 직접 선택해 주세요.",
                Modifier.padding(vertical = 14.dp),
                style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(model.searchResults, key = { place ->
                place.facility?.id ?: "${place.name}/${place.point.latitude}/${place.point.longitude}"
            }) { place ->
                val type = place.facility?.type
                PlaceRow(place.name, place.subtitle.ifBlank { type?.label.orEmpty() },
                    type?.glyph ?: Glyph.Pin, type?.tint ?: Mint) {
                    model.chooseSearch(place)
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(
    title: String,
    subtitle: String,
    icon: Glyph,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                Mark(icon, Navy, size = 20.dp)
            }
            Column(Modifier.padding(horizontal = 10.dp).weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle.isNotBlank()) Text(
                    subtitle, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Mark(Glyph.Arrow, MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun PlanSheet(model: ExploreModel, locate: (LocationAction) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        SheetHeading("도보 경로 비교", "서울 안에서 출발지와 목적지를 선택해 주세요.")
        EndpointField(Endpoint.START, model.start, model)
        TextButton(
            onClick = { locate(LocationAction.ROUTE_START) }, enabled = !model.locationBusy,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Mark(Glyph.Location, MaterialTheme.colorScheme.primary, size = 18.dp)
            Spacer(Modifier.width(7.dp))
            Text(if (model.locationBusy) "위치 확인 중" else "내 위치를 출발지로")
        }
        EndpointField(Endpoint.DESTINATION, model.destination, model)
        InlineMessage(model.message)
        if (model.routeError != null) {
            Text(model.routeError.orEmpty(), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 9.dp))
        }
        Button(
            onClick = model::compareRoutes,
            enabled = model.start != null && model.destination != null && model.repository != null,
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp).heightIn(min = 48.dp),
        ) {
            Text("경로 비교하기")
        }
    }
}

@Composable
private fun EndpointField(endpoint: Endpoint, place: Place?, model: ExploreModel) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp), color = scheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 13.dp, end = 7.dp, top = 10.dp)) {
            Text(endpoint.title, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Text(place?.name ?: "장소 선택", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { model.beginSearch(endpoint) }) { Text("검색") }
                TextButton(onClick = { model.beginMapPick(endpoint) }) { Text("지도에서 선택") }
            }
        }
    }
}

@Composable
private fun RouteResults(model: ExploreModel, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("도보 경로", style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() })
                }
                TextButton(onClick = { model.panel = Panel.PLAN }) { Text("수정") }
                EmergencyButton(model::openHelp)
                GlyphButton("경로 결과 접기", Glyph.Close, colors.onSurfaceVariant) { model.panel = null }
            }
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(top = 3.dp, bottom = 5.dp),
            ) {
                val start = model.start?.name.orEmpty()
                val destination = model.destination?.name.orEmpty()
                if (start.isNotEmpty() && destination.isNotEmpty()) {
                    Text("출발 $start", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text("도착 $destination", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Spacer(Modifier.height(7.dp))
                }
                if (model.routeBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 11.dp))
                    Text("도보 경로 계산 중…", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                InlineMessage(model.routeError)
                model.routes?.let { result ->
                    val alternate = result.alternative
                    val dark = isSystemInDarkTheme()
                    val standardCard: @Composable (Modifier) -> Unit = { box ->
                        RouteCard("일반 경로", result.standard, if (dark) StandardRoute else StandardRouteOnPaper,
                            !model.useAlternative, box) { model.selectRoute(false) }
                    }
                    val alternateCard: @Composable (Modifier) -> Unit = { box ->
                        alternate?.let {
                            RouteCard("시설이 더 많은 경로", it, if (dark) Mint else AlternateRouteOnPaper,
                                model.useAlternative, box) { model.selectRoute(true) }
                        }
                    }
                    if (LocalDensity.current.fontScale > 1.25f || alternate == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            standardCard(Modifier.fillMaxWidth())
                            alternateCard(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            standardCard(Modifier.weight(1f))
                            alternateCard(Modifier.weight(1f))
                        }
                    }
                    if (alternate != null) {
                        val extraMinutes = alternate.durationMinutes - result.standard.durationMinutes
                        val extraMeters = (alternate.distanceMeters - result.standard.distanceMeters).toInt().coerceAtLeast(0)
                        val extraPlaces = alternate.facilityCount - result.standard.facilityCount
                        val timeText = if (extraMinutes == 0) "예상 시간은 같아요." else "약 ${numberLabel(extraMinutes)}분 더 걸려요."
                        Text(
                            "시설 ${numberLabel(extraPlaces)}곳을 더 지나고 ${distanceLabel(extraMeters.toDouble())} 더 걸어요. $timeText",
                            Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                        )
                    } else {
                        Text(
                            "거리 제한 안에서 시설을 더 지나는 대안을 찾지 못했어요.",
                            Modifier.padding(top = 7.dp), style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    val selectedPath = if (model.useAlternative) alternate ?: result.standard else result.standard
                    FacilityBreakdown(selectedPath, model)
                    if (maxOf(result.startOffsetMeters, result.endOffsetMeters) > 20) {
                        Text("선택한 위치 근처의 보행로에서 출발하는 경로예요.",
                            Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        "경로 25 m 이내의 등록 시설 수예요. 현장 상황을 확인해 주세요.",
                        Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun FacilityBreakdown(path: RoutePath, model: ExploreModel) {
    val repo = model.repository ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (path.facilityIds.isEmpty()) return
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(if (expanded) "시설 유형 접기" else "시설 유형별 보기")
    }
    if (expanded) {
        val counts = remember(path, repo) {
            path.facilityIds.mapNotNull { repo.find(it)?.type }.groupingBy { it }.eachCount()
        }
        for (type in FacilityType.entries) {
            val count = counts[type] ?: continue
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Mark(type.glyph, MaterialTheme.colorScheme.onSurfaceVariant, size = 17.dp)
                Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("${numberLabel(count)}곳", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun RouteCard(
    title: String,
    path: RoutePath,
    routeTint: Color,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = RoundedCornerShape(15.dp),
        color = if (active) colors.surfaceVariant else colors.surface,
        border = BorderStroke(if (active) 2.dp else 1.dp, if (active) routeTint else colors.outlineVariant),
        modifier = modifier.semantics { selected = active },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active) Mark(Glyph.Check, routeTint, size = 17.dp)
                else Box(Modifier.width(12.dp).height(3.dp).background(routeTint, CircleShape))
                Text(title, style = MaterialTheme.typography.labelLarge)
            }
            Text("약 ${numberLabel(path.durationMinutes)}분", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Text("${distanceLabel(path.distanceMeters)}, 시설 ${numberLabel(path.facilityCount)}곳",
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun HelpSheet(dial: () -> Unit, onClose: () -> Unit, message: String?) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 19.dp)) {
        SheetHeading("112에 도움 요청", "위급한 상황이라면 전화 앱을 열고 112에 전화하세요.")
        Button(
            onClick = dial, colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Mark(Glyph.Phone, scheme.onError, size = 19.dp)
            Spacer(Modifier.width(8.dp))
            Text("112 전화 앱 열기")
        }
        InlineMessage(message)
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("닫기") }
    }
}

@Composable
private fun InlineMessage(message: String?) {
    if (!message.isNullOrBlank()) {
        Text(message, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AboutSheet(
    model: ExploreModel,
    openLink: (String) -> Unit,
) {
    val sources = model.repository?.sources.orEmpty()
    LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
        item {
            SheetHeading("지도 설정 및 앱 정보")
            Text("지도 색상", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (theme in MapTheme.entries) {
                    FilterChip(
                        selected = model.mapTheme == theme, onClick = { model.changeMapTheme(theme) },
                        label = { Text(theme.label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "시설 정보는 공개 자료에 기록된 위치입니다. 자료의 조사 범위와 기준일은 제공기관마다 다르며, 점등·운영 상태는 현장에서 확인해 주세요.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp),
            )
            Text("시설 데이터 출처", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        }
        items(sources, key = { it.title }) { source ->
            Column(Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 5.dp)) {
                Text(source.title, style = MaterialTheme.typography.labelLarge)
                Text(source.coverage, style = MaterialTheme.typography.bodyMedium)
                Text("${source.reference} · ${source.license}", style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = { openLink(source.url) }) { Text("원본 데이터 보기") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        item {
            Spacer(Modifier.height(12.dp))
            Text("지도와 도보망", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text("도보망과 서울 오프라인 지도는 OpenStreetMap 데이터를 사용합니다. 배경 지도 제공자는 지도에 표기됩니다.",
                style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { openLink("https://www.openstreetmap.org/copyright") }) {
                Text("OpenStreetMap 저작권 및 ODbL")
            }
            Text("개인정보", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text("권한을 허용하면 앱을 처음 열 때 기기에서 현재 위치를 확인합니다. 위치 공유를 누르면 Android 공유 화면에서 받을 사람을 고릅니다. 지도 제공자는 화면에 표시할 영역의 요청을 받습니다.",
                style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { openLink("https://openfreemap.org/privacy/") }) {
                Text("지도 제공자 개인정보처리방침")
            }
        }
    }
}

@Composable
private fun SheetHeading(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
    }
}

private fun distanceLabel(meters: Double): String = if (meters < 1000) {
    "${numberLabel(meters.toInt())} m"
} else {
    val decimal = NumberFormat.getNumberInstance(Locale.KOREAN).apply { maximumFractionDigits = 1 }
    "${decimal.format(meters / 1000)} km"
}
