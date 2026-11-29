@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wjdals988.saferoot

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
    naverEnabled: Boolean,
    naverFailure: NaverMapFailure?,
) {
    var basemap by remember(map) { mutableStateOf(map.basemapState) }
    val snackbar = remember { SnackbarHostState() }
    var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.HOME) }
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
    val picking = model.picking
    val tab = model.tab
    val routeResults = tab == MainTab.ROUTE && model.showingRouteResults
    val selectedPlace = model.selectedPlace.takeIf { tab == MainTab.MAP && picking == null }
    val routes = model.routes.takeIf { routeResults }
    val useAlternative = model.useAlternative
    val start = model.start?.point.takeIf { routeResults || picking != null }
    val destination = model.destination?.point.takeIf { routeResults || picking != null }
    val userLocation = model.userLocation
    val cameraRequest = model.cameraRequest
    SideEffect {
        map.onViewport = { model.viewport = it }
        map.onTap = model::onMapTap
        map.onManualMove = model::cancelInitialCentering
        map.onBasemapState = { basemap = it }
        map.setNightMode(nightMap)
        map.render(
            visible, routes, useAlternative, start, destination, userLocation, selectedPlace?.point, cameraRequest,
        )
    }

    val colors = MaterialTheme.colorScheme
    val canRouteToPlace = repo != null && !model.locationBusy
    val openRoute: () -> Unit = {
        if (model.repository != null && !model.locationBusy && model.routeToSelected()) {
            locate(LocationAction.QUICK_ROUTE)
        }
    }
    val mapVisible = tab == MainTab.MAP || picking != null || routeResults
    val selectTab: (MainTab) -> Unit = { destination ->
        if (destination == MainTab.MORE && tab == MainTab.MORE) settingsPage = SettingsPage.HOME
        model.openTab(destination)
    }
    val usesSnackbar = mapVisible || tab == MainTab.MORE
    LaunchedEffect(model.message, model.panel, usesSnackbar) {
        val message = model.message ?: return@LaunchedEffect
        if (model.panel != null || !usesSnackbar) return@LaunchedEffect
        snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
        if (model.message == message) model.message = null
    }
    BackHandler(model.panel == null && (picking != null || tab != MainTab.MAP || selectedPlace != null)) {
        when {
            picking != null -> model.cancelMapPick()
            routeResults -> model.editRoute()
            selectedPlace != null -> model.clearSelectedPlace()
            tab == MainTab.MORE && settingsPage != SettingsPage.HOME -> settingsPage = SettingsPage.HOME
            else -> selectTab(MainTab.MAP)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
    ) {
        val panelMaxHeight = maxHeight * 0.78f
        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val wide = maxWidth >= 660.dp && windowHeight in 1.dp..<550.dp
        val anyPosition = viewport?.center ?: CITY_CENTER
        val outside = repo != null && !repo.coverageContains(anyPosition.latitude, anyPosition.longitude)
        val filteredCount = nearby.count { it.type in filters }
        val pane: @Composable (Modifier) -> Unit = { modifier ->
            MapPane(
                model = model, map = map, basemap = basemap, outside = outside,
                nightMap = nightMap, locate = locate, visible = mapVisible,
                showSearch = tab == MainTab.MAP && picking == null, snackbar = snackbar, modifier = modifier,
            )
        }
        val dock: @Composable (Modifier) -> Unit = { modifier ->
            if (routeResults && picking == null) {
                RouteResults(model, modifier)
            } else if (selectedPlace != null) {
                SelectedPlaceDock(
                    place = selectedPlace, modifier = modifier,
                    canRoute = canRouteToPlace, locationBusy = model.locationBusy,
                    onClose = model::clearSelectedPlace, onRoute = openRoute,
                    onDetails = { model.panel = Panel.DETAIL }, onHelp = model::openHelp,
                )
            } else if (tab == MainTab.MAP && picking == null) {
                ActionDock(
                    nearbyCount = filteredCount.takeIf { repo != null && viewport != null },
                    outside = outside,
                    onNearby = { model.panel = Panel.NEARBY },
                    onShare = { locate(LocationAction.SHARE) },
                    onHelp = model::openHelp,
                    locationBusy = model.locationBusy,
                    modifier = modifier,
                )
            }
        }
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().background(colors.surface).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
                when {
                    picking != null -> LocationPickerBar(picking, model::cancelMapPick)
                    tab == MainTab.MAP -> BrandHeader()
                    tab == MainTab.ROUTE -> SectionHeader("도보 경로")
                    settingsPage == SettingsPage.HOME -> SectionHeader("더보기")
                    else -> SectionHeader(settingsPage.title) { settingsPage = SettingsPage.HOME }
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (wide && picking == null) NavigationRail(
                    containerColor = colors.surface, windowInsets = WindowInsets(0, 0, 0, 0),
                ) {
                    for (item in MainTab.entries) {
                        NavigationRailItem(
                            selected = tab == item, onClick = { selectTab(item) },
                            icon = { TabMark(item, tab) }, label = { Text(item.title) },
                            colors = NavigationRailItemDefaults.colors(
                                indicatorColor = colors.primaryContainer, selectedTextColor = colors.primary,
                                unselectedTextColor = colors.onSurfaceVariant,
                            ),
                        )
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val maxDock = maxHeight * if (routeResults) 0.52f else 0.58f
                    if (wide) {
                        Row(Modifier.fillMaxSize()) {
                            pane(Modifier.weight(1f).fillMaxHeight())
                            dock(Modifier.width(294.dp).fillMaxHeight())
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            pane(Modifier.weight(1f).fillMaxWidth())
                            dock(Modifier.fillMaxWidth().heightIn(max = maxDock))
                        }
                    }
                    if (!mapVisible) {
                        Surface(Modifier.matchParentSize(), color = MaterialTheme.colorScheme.surface) {
                            if (tab == MainTab.ROUTE) {
                                RoutePlanner(model, locate)
                            } else {
                                SettingsContent(
                                    page = settingsPage, model = model, basemap = basemap,
                                    naverEnabled = naverEnabled, naverFailure = naverFailure,
                                    openPage = { settingsPage = it }, openLink = openLink,
                                )
                            }
                        }
                    }
                    if (tab == MainTab.MORE) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
            }
            if (!wide && picking == null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(containerColor = colors.surface, windowInsets = WindowInsets(0, 0, 0, 0)) {
                    for (item in MainTab.entries) {
                        NavigationBarItem(
                            selected = tab == item, onClick = { selectTab(item) },
                            icon = { TabMark(item, tab) }, label = { Text(item.title) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = colors.primaryContainer, selectedTextColor = colors.primary,
                                unselectedTextColor = colors.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        }

        val panel = model.panel
        if (panel != null) {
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
                        Panel.DETAIL -> model.selectedPlace?.facility?.let {
                            FacilitySheet(it, canRouteToPlace, model.locationBusy, openRoute)
                        }
                        Panel.SEARCH -> SearchSheet(model)
                        Panel.HELP -> HelpSheet(dial, model::backFromPanel, model.message)
                        Panel.FILTERS -> FilterSheet(model)
                    }
                }
            }
        }
    }
}

@Composable
private fun TabMark(item: MainTab, selected: MainTab) {
    val colors = MaterialTheme.colorScheme
    Mark(item.glyph, if (item == selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
}

@Composable
private fun MapPane(
    model: ExploreModel,
    map: MapSurface,
    basemap: BasemapState,
    outside: Boolean,
    nightMap: Boolean,
    locate: (LocationAction) -> Unit,
    visible: Boolean,
    showSearch: Boolean,
    snackbar: SnackbarHostState,
    modifier: Modifier,
) {
    val viewport = model.viewport
    val colors = MaterialTheme.colorScheme
    val filters = model.filters
    var mapHasFocus by remember { mutableStateOf(false) }
    val keyboardMode = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val nudgeActions = listOf(
        CustomAccessibilityAction("지도 북쪽으로 이동") { model.nudgeMap(0.25, 0.0) },
        CustomAccessibilityAction("지도 남쪽으로 이동") { model.nudgeMap(-0.25, 0.0) },
        CustomAccessibilityAction("지도 서쪽으로 이동") { model.nudgeMap(0.0, -0.25) },
        CustomAccessibilityAction("지도 동쪽으로 이동") { model.nudgeMap(0.0, 0.25) },
    )
    BoxWithConstraints(modifier.background(if (nightMap) MapNightPaper else MapDayPaper)) {
        val largerText = LocalDensity.current.fontScale > 1.5f
        val canReconnect = basemap == BasemapState.UNAVAILABLE
        val compactControls = model.picking != null || largerText ||
            maxHeight < (if (canReconnect) 340.dp else 270.dp)
        key(map) {
            AndroidView(
                factory = { map.view }, modifier = Modifier.fillMaxSize(),
                update = { map.setPaneVisible(visible) },
            )
        }
        if (!visible) return@BoxWithConstraints
        Box(
            Modifier.matchParentSize()
                .semantics {
                    contentDescription = "장소와 안전시설 지도. 장소를 검색하거나 지도에서 위치를 선택할 수 있어요."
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
                .onFocusChanged { mapHasFocus = it.isFocused }
                .focusable()
                .then(if (mapHasFocus && keyboardMode) Modifier.border(2.dp, colors.primary) else Modifier),
        )

        Column(
            Modifier.align(Alignment.TopStart).padding(start = 12.dp, end = 12.dp, top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (showSearch) MapSearchActions(model)
            Column(Modifier.padding(end = if (compactControls) 0.dp else 56.dp)) {
                val initial = model.initialLocation
                val offlineLabel = if (canReconnect) "오프라인 · " else ""
                when {
                    basemap == BasemapState.LOADING -> MapMessage("배경 지도 불러오는 중…")
                    outside -> MapMessage("시설과 도보 경로는 서울에서 제공해요", "서울 보기", model::moveToCity)
                    showSearch && (initial == InitialLocation.PERMISSION || initial == InitialLocation.FIXING) ->
                        MapMessage("${offlineLabel}위치 확인 중…")
                    showSearch && initial == InitialLocation.DENIED ->
                        MapMessage("${offlineLabel}위치 권한", "권한 설정") {
                            locate(LocationAction.CENTER)
                        }
                    showSearch && initial == InitialLocation.UNAVAILABLE ->
                        MapMessage("${offlineLabel}위치 미확인", "재시도") {
                            locate(LocationAction.CENTER)
                        }
                    model.datasetError -> MapMessage("시설 정보를 열 수 없어요", "다시 시도", model::loadFacilities)
                    model.repository == null -> MapMessage("시설 정보 불러오는 중…")
                    viewport != null && viewport.zoom < FACILITY_ZOOM && filters.isNotEmpty() ->
                        MapMessage("확대하면 시설이 표시돼요")
                    canReconnect -> MapMessage("서울 오프라인 지도")
                }
            }
        }

        if (model.picking == null) {
            MapControls(
                model = model, map = map, locate = locate, compact = compactControls, canReconnect = canReconnect,
                modifier = if (compactControls) {
                    Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 47.dp)
                } else {
                    Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)
                },
            )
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
            val pin = remember { positionMarkerBitmap(PositionMarker.FOCUS, 84).asImageBitmap() }
            Image(pin, contentDescription = null, modifier = Modifier.align(Alignment.Center).offset(y = (-13).dp).size(28.dp))
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 42.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                MapControls(
                    model = model, map = map, locate = locate, compact = true, canReconnect = canReconnect,
                    modifier = Modifier.align(Alignment.End),
                )
                Button(
                    onClick = { viewport?.center?.let { model.onMapTap(it, null) } },
                    enabled = viewport != null, modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("지도 중심을 선택") }
            }
        } else {
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
        }
    }
}

@Composable
private fun BrandHeader() {
    val colors = MaterialTheme.colorScheme
    val subtitle = if (LocalDensity.current.fontScale > 1.5f) "서울 안전지도" else stringResource(R.string.app_subtitle)
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 18.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(39.dp).background(Navy, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_bamgil), contentDescription = null, modifier = Modifier.size(38.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.app_name), color = colors.onSurface,
                modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            )
            Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun SectionHeader(title: String, onBack: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(
            start = if (onBack == null) 20.dp else 6.dp, end = 18.dp, top = 6.dp, bottom = 6.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) GlyphButton("더보기로 돌아가기", Glyph.Back, colors.onSurface, onClick = onBack)
        Text(title, color = colors.onSurface, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun MapAction(label: String, icon: Glyph, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = RoundedCornerShape(13.dp), color = colors.surface,
        modifier = modifier.heightIn(min = 48.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 2.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Mark(icon, colors.primary, size = 19.dp)
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun MapSearchActions(model: ExploreModel) {
    val count = model.filters.size
    BoxWithConstraints(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        val compact = maxWidth < 350.dp && LocalDensity.current.fontScale > 1.5f
        val filterLabel = when {
            count != FacilityType.entries.size -> "필터 ${count}개"
            compact -> "필터"
            else -> "시설 필터"
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MapAction(
                if (compact) "검색" else "장소 검색", Glyph.Search,
                Modifier.weight(1f).semantics { contentDescription = "장소 검색" },
            ) { model.beginSearch() }
            MapAction(
                filterLabel, Glyph.Layers, Modifier.semantics { stateDescription = "시설 유형 ${count}개 선택" },
            ) { model.panel = Panel.FILTERS }
        }
    }
}

@Composable
private fun FilterSheet(model: ExploreModel) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 20.dp)) {
        item {
            SheetHeading("시설 필터", "지도에 표시할 시설을 고르세요.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = model::allFilters, enabled = model.filters.size < FacilityType.entries.size) {
                    Text("전체 표시")
                }
                TextButton(onClick = model::clearFilters, enabled = model.filters.isNotEmpty()) {
                    Text("전체 숨기기")
                }
            }
        }
        items(FacilityType.entries, key = { it.name }) { type ->
            val active = type in model.filters
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .toggleable(value = active, role = Role.Checkbox) { model.toggle(type) },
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
        Text("지도에서 ${endpoint.title} 선택", color = colors.onSurface,
            modifier = Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.bodyMedium)
        GlyphButton("위치 선택 취소", Glyph.Close, colors.onSurface, onClick = onCancel)
    }
}

@Composable
private fun MapMessage(label: String, action: String? = null, onAction: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.padding(start = 10.dp, end = if (action == null) 10.dp else 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite })
            if (action != null) {
                TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 9.dp)) { Text(action) }
            }
        }
    }
}

@Composable
private fun MapControls(
    model: ExploreModel,
    map: MapSurface,
    locate: (LocationAction) -> Unit,
    compact: Boolean,
    canReconnect: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val center: @Composable () -> Unit = {
        MapButton(
            if (model.positionIsApproximate) "대략적인 내 위치로 이동" else "내 위치로 이동",
            Glyph.Location, enabled = !model.locationBusy,
        ) { locate(LocationAction.CENTER) }
    }
    val zoomIn: @Composable () -> Unit = {
        GlyphButton("지도 확대", Glyph.Plus, colors.onSurface) {
            model.cancelInitialCentering()
            map.zoomBy(1.0)
        }
    }
    val zoomOut: @Composable () -> Unit = {
        GlyphButton("지도 축소", Glyph.Minus, colors.onSurface) {
            model.cancelInitialCentering()
            map.zoomBy(-1.0)
        }
    }
    val zoom: @Composable () -> Unit = {
        Surface(shape = RoundedCornerShape(16.dp), color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant)) {
            if (compact) {
                Row {
                    zoomIn()
                    VerticalDivider(Modifier.height(48.dp), color = colors.outlineVariant)
                    zoomOut()
                }
            } else {
                Column {
                    zoomIn()
                    HorizontalDivider(Modifier.width(48.dp), color = colors.outlineVariant)
                    zoomOut()
                }
            }
        }
    }
    val reconnect: @Composable () -> Unit = {
        if (canReconnect) MapButton("서울 오프라인 지도. 배경 지도 다시 연결", Glyph.Refresh, onClick = map::retryStyle)
    }
    if (compact) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            center()
            zoom()
            reconnect()
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            center()
            zoom()
            reconnect()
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
    onShare: () -> Unit,
    onHelp: () -> Unit,
    locationBusy: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface, modifier = modifier) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = colors.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
                val inline = maxWidth >= 335.dp && LocalDensity.current.fontScale < 1.25f
                val nearby: @Composable (Modifier) -> Unit = { rowModifier ->
                    Surface(
                        onClick = onNearby, shape = RoundedCornerShape(12.dp),
                        modifier = rowModifier.heightIn(min = 55.dp),
                    ) {
                        Row(
                            Modifier.padding(vertical = 5.dp, horizontal = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(Modifier.size(32.dp).background(colors.primaryContainer, CircleShape),
                                contentAlignment = Alignment.Center) {
                                Mark(Glyph.Pin, colors.onPrimaryContainer, size = 17.dp)
                            }
                            Column(Modifier.weight(1f)) {
                                Text("주변 시설", style = MaterialTheme.typography.titleMedium)
                                val summary = when {
                                    outside -> "서울 지원 지역 안내"
                                    nearbyCount != null -> "1.5 km 이내 ${numberLabel(nearbyCount)}곳"
                                    else -> "반경 1.5 km"
                                }
                                Text(summary, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                            }
                            if (!inline) Mark(Glyph.Arrow, colors.onSurfaceVariant, size = 18.dp)
                        }
                    }
                }
                val share: @Composable (Modifier) -> Unit = { shareModifier ->
                    FilledTonalButton(
                        onClick = onShare, enabled = !locationBusy,
                        modifier = shareModifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                        ), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
                    ) {
                        Mark(Glyph.Share, colors.onPrimaryContainer, size = 17.dp)
                        Spacer(Modifier.width(5.dp))
                        Text("위치 공유")
                    }
                }
                if (inline) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        nearby(Modifier.weight(1f))
                        share(Modifier)
                        EmergencyButton(onHelp)
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        nearby(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            share(Modifier.weight(1f))
                            EmergencyButton(onHelp, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedPlaceDock(
    place: Place,
    canRoute: Boolean,
    locationBusy: Boolean,
    onClose: () -> Unit,
    onRoute: () -> Unit,
    onDetails: () -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val type = place.facility?.type
    Surface(modifier = modifier, color = colors.surface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(Modifier.padding(start = 14.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
                Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).background(type?.tint ?: colors.primaryContainer, RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center) {
                        Mark(type?.glyph ?: Glyph.Pin, if (type != null) Navy else colors.onPrimaryContainer, size = 20.dp)
                    }
                    Column(Modifier.padding(start = 10.dp).weight(1f).verticalScroll(rememberScrollState())) {
                        Text(place.name, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val detail = place.detailLabel()
                        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (type != null) GlyphButton("시설 정보", Glyph.Info, colors.onSurfaceVariant, onClick = onDetails)
                    GlyphButton("장소 선택 닫기", Glyph.Close, colors.onSurfaceVariant, onClick = onClose)
                }
                Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRoute, enabled = canRoute,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
                        Mark(Glyph.Route, if (canRoute) colors.onPrimary else colors.onSurfaceVariant, size = 19.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(if (locationBusy) "위치 확인 중…" else "내 위치에서 경로")
                    }
                    EmergencyButton(onHelp)
                }
            }
        }
    }
}

@Composable
private fun EmergencyButton(onHelp: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onHelp, shape = RoundedCornerShape(14.dp),
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = "112 도움 요청" },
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
                    label = { Text("지도에 표시 중") }, modifier = Modifier.heightIn(min = 48.dp))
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
                    when {
                        model.datasetError -> "시설 정보를 열 수 없어요."
                        model.repository == null -> "시설 정보를 불러오는 중…"
                        typeName == null && model.filters.isEmpty() -> "지도에 표시할 시설을 고르세요."
                        else -> "이 범위에 해당 시설이 없어요. 다른 유형을 고르거나 지도를 옮겨 보세요."
                    },
                    Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (model.datasetError) TextButton(onClick = model::loadFacilities) { Text("다시 불러오기") }
                else if (typeName == null && model.filters.isEmpty()) {
                    TextButton(onClick = model::allFilters) { Text("전체 표시") }
                }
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
private fun FacilitySheet(facility: Facility, canRoute: Boolean, locationBusy: Boolean, onRoute: () -> Unit) {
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
        Button(onClick = onRoute, enabled = canRoute, modifier = Modifier.fillMaxWidth().padding(vertical = 17.dp)) {
            Mark(Glyph.Route, if (canRoute) scheme.onPrimary else scheme.onSurfaceVariant, size = 19.dp)
            Spacer(Modifier.width(8.dp))
            Text(if (locationBusy) "위치 확인 중…" else "내 위치에서 경로")
        }
    }
}

private fun Place.detailLabel(): String = listOf(category.ifBlank { facility?.type?.label.orEmpty() }, subtitle)
    .filter(String::isNotBlank).distinct().joinToString(", ")

@Composable
private fun SearchSheet(model: ExploreModel) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val center = model.viewport?.center ?: CITY_CENTER
    val endpoint = model.searchEndpoint
    val queryIsBlank = model.searchText.isBlank()
    val results = model.searchResults
    LaunchedEffect(focus) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        SheetHeading(endpoint?.let { "${it.title} 검색" } ?: "장소 검색")
        OutlinedTextField(
            value = model.searchText,
            onValueChange = model::search,
            label = { Text("장소 이름 또는 주소") },
            leadingIcon = { Mark(Glyph.Search, colors.onSurfaceVariant) },
            trailingIcon = if (queryIsBlank) null else {
                { GlyphButton("검색어 지우기", Glyph.Close, colors.onSurfaceVariant) { model.search("") } }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        ) {
            when {
                model.datasetError -> item {
                    InlineMessage("검색 데이터를 열 수 없어요.")
                    TextButton(onClick = model::loadFacilities) { Text("다시 불러오기") }
                }
                queryIsBlank -> item {
                    Text("서울의 장소 이름이나 주소로 검색해 보세요.", Modifier.padding(vertical = 7.dp),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                model.searching -> item {
                    Text("장소 검색 중…", Modifier.padding(vertical = 7.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                }
                results.isEmpty() -> item {
                    Text("검색 결과가 없어요. 검색어를 줄이거나 지도에서 선택해 주세요.",
                        Modifier.padding(vertical = 7.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                }
                else -> item {
                    Text("지도 중심 기준 직선거리", color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
            if (endpoint != null || model.datasetError || (!queryIsBlank && !model.searching && results.isEmpty())) {
                item {
                    TextButton(onClick = {
                        keyboard?.hide()
                        if (endpoint != null) model.beginMapPick(endpoint) else model.backFromPanel()
                    }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Mark(Glyph.Pin, colors.primary, size = 17.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(endpoint?.let { "지도에서 ${it.title} 선택" } ?: "지도에서 위치 선택")
                    }
                }
            }
            items(results, key = { place ->
                place.facility?.id ?: "${place.name}/${place.point.latitude}/${place.point.longitude}"
            }) { place ->
                val type = place.facility?.type
                val distance = distanceLabel(distanceMeters(center, place.point).toDouble())
                PlaceRow(place.name, place.detailLabel(), type?.glyph ?: Glyph.Pin,
                    type?.tint ?: colors.primaryContainer, distance = distance) {
                    keyboard?.hide()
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
    distance: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val inlineDistance = LocalDensity.current.fontScale <= 1.35f
    val distanceText: @Composable () -> Unit = {
        if (distance != null) Text(distance, color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.clearAndSetSemantics { contentDescription = "지도 중심에서 $distance" })
    }
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                Mark(icon, if (icon == Glyph.Pin) colors.onPrimaryContainer else Navy, size = 20.dp)
            }
            Column(Modifier.padding(horizontal = 10.dp).weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                if (!inlineDistance) distanceText()
            }
            if (inlineDistance && distance != null) {
                distanceText()
                Spacer(Modifier.width(6.dp))
            }
            Mark(Glyph.Arrow, colors.onSurfaceVariant, size = 18.dp)
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun RoutePlanner(model: ExploreModel, locate: (LocationAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 580.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = colors.surface, shape = RoundedCornerShape(15.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Column {
                    EndpointField(Endpoint.START, model.start, model, locate)
                    HorizontalDivider(color = colors.outlineVariant)
                    EndpointField(Endpoint.DESTINATION, model.destination, model, locate)
                }
            }
            InlineMessage(model.message ?: model.routeError)
            if (model.repository == null) {
                Text(
                    if (model.datasetError) "시설 데이터를 열 수 없어요." else "도보 경로에 필요한 시설 정보를 불러오고 있어요.",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (model.datasetError) colors.error else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (model.datasetError) TextButton(onClick = model::loadFacilities) { Text("다시 불러오기") }
            }
            Button(
                onClick = model::compareRoutes,
                enabled = model.start != null && model.destination != null && model.repository != null &&
                    !model.routeBusy && !model.awaitingRouteLocation,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(13.dp),
            ) {
                Mark(Glyph.Route, if (model.start != null && model.destination != null) colors.onPrimary else colors.onSurfaceVariant,
                    size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text("경로 비교하기")
            }
            if (model.routes != null || model.routeBusy) {
                TextButton(onClick = model::reopenRouteResults, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(if (model.routeBusy) "계산 상태 보기" else "계산한 경로 보기")
                }
            }
        }
    }
}

@Composable
private fun EndpointField(
    endpoint: Endpoint,
    place: Place?,
    model: ExploreModel,
    locate: (LocationAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Surface(
            onClick = { model.beginSearch(endpoint) }, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(Modifier.size(34.dp).background(colors.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Mark(if (endpoint == Endpoint.START) Glyph.Location else Glyph.Pin, colors.onPrimaryContainer, size = 19.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(endpoint.title, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    Text(place?.name ?: "장소 검색", style = MaterialTheme.typography.titleMedium)
                }
                Mark(Glyph.Search, colors.primary, size = 19.dp)
            }
        }
        FlowRow(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (endpoint == Endpoint.START) {
                TextButton(
                    onClick = { locate(LocationAction.ROUTE_START) }, enabled = !model.locationBusy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (model.locationBusy) "위치 확인 중…" else "내 위치 사용")
                }
            }
            TextButton(onClick = { model.beginMapPick(endpoint) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("지도에서 ${endpoint.title} 선택")
            }
        }
    }
}

@Composable
private fun RouteResults(model: ExploreModel, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val progress = model.routeProgress
    Surface(color = colors.surface, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("경로 비교", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() })
                }
                TextButton(onClick = model::editRoute) { Text(if (progress != null) "계산 취소" else "수정") }
                EmergencyButton(model::openHelp)
            }
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(top = 3.dp, bottom = 5.dp),
            ) {
                if (progress != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 11.dp),
                        trackColor = colors.primaryContainer)
                    Text(progress.label, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                InlineMessage(model.routeError)
                model.routes?.let { result ->
                    val alternate = result.alternative
                    val dark = isSystemInDarkTheme()
                    Text("등록 시설은 경로 25 m 이내 기준", color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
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
                    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                        if (LocalDensity.current.fontScale > 1.25f || maxWidth < 330.dp || alternate == null) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                standardCard(Modifier.fillMaxWidth())
                                alternateCard(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                standardCard(Modifier.weight(1f))
                                alternateCard(Modifier.weight(1f))
                            }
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
                }
                val start = model.start?.name.orEmpty()
                val destination = model.destination?.name.orEmpty()
                if (start.isNotEmpty() && destination.isNotEmpty()) {
                    Spacer(Modifier.height(7.dp))
                    Text("출발 $start", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("도착 $destination", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        shape = RoundedCornerShape(15.dp),
        color = if (active) colors.surfaceVariant else colors.surface,
        border = BorderStroke(if (active) 2.dp else 1.dp, if (active) routeTint else colors.outlineVariant),
        modifier = modifier.heightIn(min = 48.dp).selectable(selected = active, role = Role.RadioButton, onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active) Mark(Glyph.Check, routeTint, size = 17.dp)
                else Box(Modifier.width(12.dp).height(3.dp).background(routeTint, CircleShape))
                Text(title, style = MaterialTheme.typography.labelLarge)
            }
            Text("약 ${numberLabel(path.durationMinutes)}분", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Text("${distanceLabel(path.distanceMeters)}, 등록 시설 ${numberLabel(path.facilityCount)}곳",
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
