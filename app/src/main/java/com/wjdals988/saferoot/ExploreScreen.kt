@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wjdals988.saferoot

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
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
import com.wjdals988.saferoot.data.FacilityRepository
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RoutePath
import com.wjdals988.saferoot.routing.RoutePoint
import com.wjdals988.saferoot.routing.RouteRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.text.NumberFormat
import kotlin.math.cos
import kotlin.math.roundToInt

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
    var nearbyRadius by rememberSaveable { mutableStateOf(NearbyRadius.WIDE) }
    var nearbyType by rememberSaveable { mutableStateOf<FacilityType?>(null) }
    val nearbyTypes = nearbyType?.let { setOf(it) } ?: filters

    val visible = produceState(emptyList<Facility>(), repo, viewport, filters) {
        value = withContext(Dispatchers.Default) {
            if (repo == null || viewport == null || viewport.zoom < FACILITY_ZOOM) emptyList() else {
                repo.query(viewport.south, viewport.west, viewport.north, viewport.east, filters)
            }
        }
    }.value
    val nearby = rememberNearbyFacilities(repo, viewport?.center, nearbyRadius, nearbyTypes)
    val picking = model.picking
    val tab = model.tab
    val routeResults = tab == MainTab.ROUTE && model.showingRouteResults
    val routePlanning = tab == MainTab.ROUTE && !routeResults && picking == null
    val routeSearch = tab == MainTab.ROUTE && model.panel == Panel.SEARCH && model.searchEndpoint != null
    val routeKeyboard = routeSearch && WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val selectedPlace = model.selectedPlace.takeIf { tab == MainTab.MAP && picking == null }
    val routes = model.routes.takeIf { routeResults }
    val useAlternative = model.useAlternative
    val start = model.start?.point.takeIf { tab == MainTab.ROUTE || picking != null }
    val destination = model.destination?.point.takeIf { tab == MainTab.ROUTE || picking != null }
    val userLocation = model.userLocation
    val cameraRequest = model.cameraRequest
    SideEffect {
        map.onViewport = { model.viewport = it }
        map.onTap = model::onMapTap
        map.onManualMove = model::onManualMapMove
        map.onBasemapState = { basemap = it }
        map.setNightMode(nightMap)
        map.render(
            if (picking == null) visible else emptyList(), routes, useAlternative, start, destination,
            userLocation, selectedPlace?.point, cameraRequest,
        )
    }

    val colors = MaterialTheme.colorScheme
    val canRouteToPlace = repo != null && !model.locationBusy
    val openRoute: () -> Unit = {
        if (model.repository != null && !model.locationBusy && model.routeToSelected()) {
            locate(LocationAction.QUICK_ROUTE)
        }
    }
    val mapVisible = tab != MainTab.MORE || picking != null
    val selectTab: (MainTab) -> Unit = { destination ->
        if (destination == MainTab.MORE && tab == MainTab.MORE) settingsPage = SettingsPage.HOME
        model.openTab(destination)
    }
    val usesSnackbar = !routePlanning
    LaunchedEffect(model.message, model.panel, usesSnackbar) {
        val message = model.message ?: return@LaunchedEffect
        if (model.panel != null || !usesSnackbar) return@LaunchedEffect
        snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
        if (model.message == message) model.message = null
    }
    BackHandler(routeSearch || (model.panel == null && (picking != null || tab != MainTab.MAP || selectedPlace != null))) {
        when {
            routeSearch -> model.backFromPanel()
            picking != null -> model.cancelMapPick()
            routeResults -> model.editRoute()
            selectedPlace != null -> model.clearSelectedPlace()
            tab == MainTab.MORE && settingsPage != SettingsPage.HOME -> settingsPage = SettingsPage.HOME
            else -> selectTab(MainTab.MAP)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .then(if (routeSearch) Modifier.imePadding() else Modifier),
    ) {
        val panelMaxHeight = maxHeight * 0.78f
        val wide = maxWidth >= 560.dp && LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val routePanelShape = if (wide) RectangleShape
            else RoundedCornerShape(topStart = AndoSpace.gutter, topEnd = AndoSpace.gutter)
        val anyPosition = viewport?.center ?: CITY_CENTER
        val outside = repo != null && !repo.coverageContains(anyPosition.latitude, anyPosition.longitude)
        val pane: @Composable (Modifier) -> Unit = { modifier ->
            MapPane(
                model = model, map = map, basemap = basemap, outside = outside,
                nightMap = nightMap, locate = locate, visible = mapVisible,
                showLocationStatus = tab == MainTab.MAP && picking == null, snackbar = snackbar, modifier = modifier,
            )
        }
        val dock: @Composable (Modifier) -> Unit = { modifier ->
            if (routeSearch) {
                Surface(modifier, shape = routePanelShape, color = colors.surface) {
                    SearchSheet(model, modifier = Modifier.fillMaxWidth())
                }
            } else if (routeResults && picking == null) {
                RouteResults(model, modifier, nightMap)
            } else if (routePlanning) {
                Surface(modifier, shape = routePanelShape, color = colors.surface) {
                    RoutePlanner(model, locate)
                }
            } else if (selectedPlace != null) {
                SelectedPlaceDock(
                    place = selectedPlace, model = model, modifier = modifier,
                    canRoute = canRouteToPlace, locationBusy = model.locationBusy,
                    onClose = model::clearSelectedPlace, onRoute = openRoute,
                    onDetails = { model.panel = Panel.DETAIL }, onHelp = model::openHelp,
                )
            } else if (tab == MainTab.MAP && picking == null) {
                ActionDock(
                    nearbyCount = nearby?.size,
                    nearbyRadius = nearbyRadius,
                    nearbyType = nearbyType,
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
                    routeKeyboard -> Unit
                    tab == MainTab.MAP -> MapHeader(model)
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
                    val maxDock = maxHeight * when {
                        routeSearch -> 0.64f
                        routeResults -> 0.52f
                        routePlanning -> 0.54f
                        else -> 0.58f
                    }
                    val dockWidth = (maxWidth * 0.46f).coerceIn(216.dp, 320.dp)
                    if (wide) {
                        Row(Modifier.fillMaxSize()) {
                            pane(Modifier.weight(1f).fillMaxHeight())
                            dock(Modifier.width(dockWidth).fillMaxHeight())
                        }
                    } else {
                        val backing = if (tab == MainTab.ROUTE) {
                            if (nightMap) MapNightPaper else MapDayPaper
                        } else colors.surface
                        Column(Modifier.fillMaxSize().background(backing)) {
                            pane(Modifier.weight(1f).fillMaxWidth())
                            dock(Modifier.fillMaxWidth().heightIn(max = maxDock))
                        }
                    }
                    if (!mapVisible) {
                        Surface(Modifier.matchParentSize(), color = MaterialTheme.colorScheme.surface) {
                            SettingsContent(
                                page = settingsPage, model = model, basemap = basemap,
                                naverEnabled = naverEnabled, naverFailure = naverFailure,
                                openPage = { settingsPage = it }, openLink = openLink,
                            )
                        }
                    }
                    if (tab == MainTab.MORE) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
            }
            if (!wide && picking == null && !routeKeyboard) {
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
        if (panel != null && !routeSearch) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = model::backFromPanel,
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surface,
                dragHandle = { BottomSheetDefaults.DragHandle() },
            ) {
                Box(Modifier.heightIn(max = panelMaxHeight).fillMaxWidth()) {
                    when (panel) {
                        Panel.NEARBY -> NearbySheet(
                            facilities = nearby,
                            radius = nearbyRadius,
                            type = nearbyType,
                            outside = outside,
                            model = model,
                            onRadius = { nearbyRadius = it },
                            onType = { nearbyType = it },
                        )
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
    showLocationStatus: Boolean,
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
        val mapWidth = maxWidth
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
            Modifier.align(Alignment.TopStart).padding(start = AndoSpace.inset, end = AndoSpace.inset, top = AndoSpace.inset),
            verticalArrangement = Arrangement.spacedBy(AndoSpace.gap),
        ) {
            Column(Modifier.padding(end = if (compactControls) 0.dp else 56.dp)) {
                val initial = model.initialLocation
                val offlineLabel = when {
                    !canReconnect -> ""
                    largerText -> "오프라인\n"
                    else -> "오프라인 · "
                }
                when {
                    basemap == BasemapState.LOADING -> MapMessage("배경 지도 불러오는 중…")
                    outside -> MapMessage("시설과 도보 경로는 서울에서 제공해요", "서울 보기", model::moveToCity)
                    showLocationStatus && (initial == InitialLocation.PERMISSION || initial == InitialLocation.FIXING) ->
                        MapMessage("${offlineLabel}위치 확인 중…")
                    showLocationStatus && initial == InitialLocation.DENIED ->
                        MapMessage("${offlineLabel}위치 권한", "권한 설정") {
                            locate(LocationAction.CENTER)
                        }
                    showLocationStatus && initial == InitialLocation.UNAVAILABLE ->
                        MapMessage("${offlineLabel}위치 미확인", "재시도") {
                            locate(LocationAction.CENTER)
                        }
                    model.datasetError -> MapMessage("시설 정보를 열 수 없어요", "다시 시도", model::loadFacilities)
                    model.repository == null -> MapMessage("시설 정보 불러오는 중…")
                    showLocationStatus && filters.isEmpty() -> MapMessage("시설 표시 꺼짐", "전체 표시", model::allFilters)
                    viewport != null && viewport.zoom < FACILITY_ZOOM && filters.isNotEmpty() ->
                        MapMessage("확대하면 시설이 표시돼요")
                    canReconnect -> MapMessage("서울 오프라인 지도")
                }
            }
        }

        if (model.picking != null) {
            val pin = remember { positionMarkerBitmap(PositionMarker.FOCUS, 84).asImageBitmap() }
            Image(pin, contentDescription = null, modifier = Modifier.align(Alignment.Center).offset(y = (-13).dp).size(28.dp))
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
            MapControls(
                model = model, map = map, locate = locate, compact = compactControls, canReconnect = canReconnect,
                modifier = Modifier.align(Alignment.End).padding(end = AndoSpace.inset),
            )
            if (model.picking != null) {
                Button(
                    onClick = { viewport?.center?.let { model.onMapTap(it, null) } },
                    enabled = viewport != null, modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("지도 중심을 선택") }
            }
            val attribution = map.attribution?.let {
                if (basemap == BasemapState.UNAVAILABLE) "© OpenStreetMap" else it
            }
            MapFooter(attribution, viewport, mapWidth)
        }
        if (model.picking == null) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = AndoSpace.section))
    }
}

@Composable
private fun MapHeader(model: ExploreModel) {
    val colors = MaterialTheme.colorScheme
    val filterCount = model.filters.size
    val filtered = filterCount != FacilityType.entries.size
    val filterSurface by animateColorAsState(
        if (filtered) colors.primaryContainer else colors.surface, tween(160), label = "시설 필터 상태",
    )
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = AndoSpace.gutter, vertical = AndoSpace.gap)) {
        val largeType = LocalDensity.current.fontScale > 1.4f
        val iconOnly = maxWidth < 340.dp || largeType
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
            Text(
                stringResource(R.string.app_name), color = colors.onSurface,
                modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Surface(
                onClick = { model.beginSearch() }, color = colors.surfaceVariant,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f).heightIn(min = AndoSpace.touch).semantics { contentDescription = "장소 검색" },
            ) {
                Row(
                    Modifier.padding(horizontal = AndoSpace.inset, vertical = AndoSpace.gap),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap),
                ) {
                    Mark(Glyph.Search, colors.primary, size = 20.dp)
                    Text(if (largeType) "검색" else "장소 검색", style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant)
                }
            }
            Surface(
                onClick = { model.panel = Panel.FILTERS }, color = filterSurface, shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, if (filtered) colors.primary else colors.outlineVariant),
                modifier = Modifier.heightIn(min = AndoSpace.touch).widthIn(min = AndoSpace.touch).semantics {
                    contentDescription = "시설 필터"
                    stateDescription = "시설 유형 ${filterCount}개 표시"
                },
            ) {
                Row(Modifier.padding(horizontal = AndoSpace.inset, vertical = AndoSpace.gap), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap, Alignment.CenterHorizontally)) {
                    Mark(Glyph.Layers, if (filtered) colors.onPrimaryContainer else colors.onSurface, size = 20.dp)
                    if (!iconOnly || filtered) Text(
                        when {
                            iconOnly -> filterCount.toString()
                            filtered -> "필터 $filterCount"
                            else -> "시설 필터"
                        },
                        color = if (filtered) colors.onPrimaryContainer else colors.onSurface,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, onBack: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(
            start = if (onBack == null) AndoSpace.gutter else AndoSpace.tight,
            end = AndoSpace.gutter, top = AndoSpace.gap, bottom = AndoSpace.gap,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) GlyphButton("더보기로 돌아가기", Glyph.Back, colors.onSurface, onClick = onBack)
        Text(title, color = colors.onSurface, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun FilterSheet(model: ExploreModel) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(contentPadding = PaddingValues(start = AndoSpace.gutter, end = AndoSpace.gutter, bottom = AndoSpace.gutter)) {
        item {
            SheetHeading("시설 필터", "지도에 표시할 시설을 고르세요.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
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
                    Modifier.padding(horizontal = AndoSpace.gap, vertical = AndoSpace.gap),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AndoSpace.inset),
                ) {
                    Box(Modifier.size(34.dp).background(type.tint, CircleShape), contentAlignment = Alignment.Center) {
                        Mark(type.glyph, Ink, size = 19.dp)
                    }
                    Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Checkbox(checked = active, onCheckedChange = null)
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
        item {
            Button(onClick = model::backFromPanel, modifier = Modifier.fillMaxWidth().padding(top = AndoSpace.gutter)) {
                Text("지도 보기")
            }
        }
    }
}

@Composable
private fun LocationPickerBar(endpoint: Endpoint, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = AndoSpace.gutter, end = AndoSpace.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(Glyph.Pin, colors.primary)
        Text("${endpoint.title} 선택", color = colors.onSurface,
            modifier = Modifier.padding(start = AndoSpace.gap).weight(1f), style = MaterialTheme.typography.bodyMedium)
        GlyphButton("위치 선택 취소", Glyph.Close, colors.onSurface, onClick = onCancel)
    }
}

@Composable
private fun MapMessage(label: String, action: String? = null, onAction: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.padding(start = AndoSpace.inset, end = if (action == null) AndoSpace.inset else AndoSpace.tight),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = AndoSpace.gap)
                    .semantics { liveRegion = LiveRegionMode.Polite })
            if (action != null) {
                TextButton(onClick = onAction, modifier = Modifier.heightIn(min = AndoSpace.touch),
                    contentPadding = PaddingValues(horizontal = AndoSpace.gap)) { Text(action) }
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
            model.onManualMapMove()
            map.zoomBy(1.0)
        }
    }
    val zoomOut: @Composable () -> Unit = {
        GlyphButton("지도 축소", Glyph.Minus, colors.onSurface) {
            model.onManualMapMove()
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
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
            center()
            zoom()
            reconnect()
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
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
        onClick = onClick, enabled = enabled, modifier = Modifier.size(AndoSpace.touch)
            .semantics { contentDescription = label },
    ) {
        Mark(glyph, if (enabled) color else color.copy(alpha = 0.48f))
    }
}

@Composable
private fun ActionDock(
    nearbyCount: Int?,
    nearbyRadius: NearbyRadius,
    nearbyType: FacilityType?,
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
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = AndoSpace.inset, vertical = AndoSpace.tight)) {
                val inline = maxWidth >= 335.dp && LocalDensity.current.fontScale < 1.25f
                val nearby: @Composable (Modifier) -> Unit = { rowModifier ->
                    Surface(
                        onClick = onNearby, shape = RoundedCornerShape(12.dp),
                        modifier = rowModifier.heightIn(min = 56.dp),
                    ) {
                        Row(
                            Modifier.padding(vertical = AndoSpace.tight, horizontal = AndoSpace.gap),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap),
                        ) {
                            Box(Modifier.size(32.dp).background(colors.primaryContainer, CircleShape),
                                contentAlignment = Alignment.Center) {
                                Mark(Glyph.Pin, colors.onPrimaryContainer, size = 17.dp)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(nearbyType?.let { "주변 ${it.label}" } ?: "주변 시설",
                                    style = MaterialTheme.typography.titleMedium)
                                val summary = when {
                                    nearbyCount != null && (!outside || nearbyCount > 0) ->
                                        "${nearbyRadius.label} 이내 ${numberLabel(nearbyCount)}곳"
                                    outside -> "서울 지원 지역 안내"
                                    else -> "반경 ${nearbyRadius.label}"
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
                        modifier = shareModifier.heightIn(min = AndoSpace.touch), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                        ), contentPadding = PaddingValues(horizontal = AndoSpace.gap, vertical = AndoSpace.gap),
                    ) {
                        Mark(Glyph.Share, colors.onPrimaryContainer, size = 17.dp)
                        Spacer(Modifier.width(AndoSpace.gap))
                        Text("위치 공유")
                    }
                }
                if (inline) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                        nearby(Modifier.weight(1f))
                        share(Modifier)
                        EmergencyButton(onHelp)
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
                        nearby(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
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
    model: ExploreModel,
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
    val saved = model.savedPlaceFor(place)
    var naming by rememberSaveable(place.savedPlaceKey()) { mutableStateOf(false) }
    if (naming) SavedPlaceNameDialog(place, saved, model) { naming = false }
    Surface(modifier = modifier, color = colors.surface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(Modifier.padding(start = AndoSpace.inset, end = AndoSpace.inset, top = AndoSpace.tight, bottom = AndoSpace.gap)) {
                Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).background(type?.tint ?: colors.primaryContainer, RoundedCornerShape(AndoSpace.inset)),
                        contentAlignment = Alignment.Center) {
                        Mark(type?.glyph ?: Glyph.Pin, if (type != null) Ink else colors.onPrimaryContainer, size = 20.dp)
                    }
                    Column(Modifier.padding(start = AndoSpace.gap).weight(1f).verticalScroll(rememberScrollState())) {
                        Text(saved?.displayName ?: place.name, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                            maxLines = if (saved?.label == null) 2 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis)
                        val detail = saved?.detailLabel() ?: place.detailLabel()
                        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (type != null) GlyphButton("시설 정보", Glyph.Info, colors.onSurfaceVariant, onClick = onDetails)
                    GlyphButton("장소 선택 닫기", Glyph.Close, colors.onSurfaceVariant, onClick = onClose)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(top = AndoSpace.tight)) {
                    val compact = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.25f
                    val routeLabel = if (locationBusy) "위치 확인 중…" else "내 위치에서 경로"
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                        Button(
                            onClick = onRoute, enabled = canRoute, modifier = Modifier.weight(1f).heightIn(min = AndoSpace.touch),
                            shape = RoundedCornerShape(AndoSpace.inset), contentPadding = PaddingValues(AndoSpace.gap),
                        ) {
                            if (!compact) {
                                Mark(Glyph.Route, if (canRoute) colors.onPrimary else colors.onSurfaceVariant, size = 19.dp)
                                Spacer(Modifier.width(AndoSpace.gap))
                            }
                            Text(
                                if (compact && !locationBusy) "길찾기" else routeLabel,
                                modifier = if (compact && !locationBusy) Modifier.clearAndSetSemantics {
                                    contentDescription = routeLabel
                                } else Modifier,
                            )
                        }
                        key(place.savedPlaceKey()) {
                            SavedPlaceActionsMenu(
                                onRename = { naming = true },
                                onRemove = { model.removeSavedPlace(place) },
                            ) { showMenu ->
                                BookmarkButton(saved != null, model.canEditSavedPlaces) {
                                    when {
                                        saved != null -> showMenu()
                                        place.isUnlabeledPin() -> naming = true
                                        else -> model.savePlace(place)
                                    }
                                }
                            }
                        }
                        EmergencyButton(onHelp)
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarkButton(saved: Boolean, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(AndoSpace.touch).semantics {
            contentDescription = if (saved) "저장한 장소 옵션" else "장소 저장"
            stateDescription = if (saved) "저장됨" else "저장 안 됨"
        },
    ) {
        val tint = LocalContentColor.current
        val fill = animateFloatAsState(if (saved) 1f else 0f, tween(170), label = "장소 저장 표시")
        Canvas(Modifier.size(24.dp)) {
            val bookmark = Path().apply {
                moveTo(size.width * 0.25f, size.height * 0.15f)
                lineTo(size.width * 0.75f, size.height * 0.15f)
                lineTo(size.width * 0.75f, size.height * 0.85f)
                lineTo(size.width * 0.5f, size.height * 0.67f)
                lineTo(size.width * 0.25f, size.height * 0.85f)
                close()
            }
            clipRect(top = size.height * (1f - fill.value)) { drawPath(bookmark, tint) }
            drawPath(bookmark, tint, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun SavedPlaceActionsMenu(
    onRename: () -> Unit,
    onRemove: () -> Unit,
    anchor: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        anchor { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("이름 바꾸기") }, onClick = {
                expanded = false
                onRename()
            })
            DropdownMenuItem(text = { Text("저장 해제") }, onClick = {
                expanded = false
                onRemove()
            })
        }
    }
}

@Composable
private fun EmergencyButton(onHelp: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onHelp, shape = RoundedCornerShape(16.dp),
        modifier = modifier.heightIn(min = AndoSpace.touch).semantics { contentDescription = "112 도움 요청" },
        border = BorderStroke(1.dp, colors.error),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
        contentPadding = PaddingValues(horizontal = AndoSpace.gap),
    ) {
        Mark(Glyph.Phone, colors.error, size = 17.dp)
        Spacer(Modifier.width(AndoSpace.gap))
        Text("112", style = MaterialTheme.typography.labelLarge)
    }
}

private fun numberLabel(value: Int): String = NumberFormat.getIntegerInstance(Locale.KOREAN).format(value)

private enum class NearbyRadius(val meters: Int, val label: String) {
    CLOSE(300, "300 m"),
    MID(800, "800 m"),
    WIDE(1_500, "1.5 km");

    val wider: NearbyRadius? get() = entries.getOrNull(ordinal + 1)
}

private data class NearbyFacility(val facility: Facility, val meters: Int)

@Composable
private fun rememberNearbyFacilities(
    repository: FacilityRepository?,
    center: RoutePoint?,
    radius: NearbyRadius,
    types: Set<FacilityType>,
): List<NearbyFacility>? = key(repository, center, radius, types) {
    produceState<List<NearbyFacility>?>(null) {
        if (repository == null || center == null) return@produceState
        value = withContext(Dispatchers.Default) {
            // Use a conservative bounding box and the same straight-line distance as the rows.
            val latitudeMargin = radius.meters / 110_000.0
            val longitudeMargin = latitudeMargin / cos(Math.toRadians(center.latitude)).coerceAtLeast(0.1)
            repository.query(
                center.latitude - latitudeMargin,
                center.longitude - longitudeMargin,
                center.latitude + latitudeMargin,
                center.longitude + longitudeMargin,
                types,
            ).asSequence()
                .map { NearbyFacility(it, distanceMeters(center, it.point())) }
                .filter { it.meters <= radius.meters }
                .sortedWith(compareBy<NearbyFacility> { it.meters }.thenBy { it.facility.id })
                .toList()
        }
    }.value
}

@Composable
private fun NearbySheet(
    facilities: List<NearbyFacility>?,
    radius: NearbyRadius,
    type: FacilityType?,
    outside: Boolean,
    model: ExploreModel,
    onRadius: (NearbyRadius) -> Unit,
    onType: (FacilityType?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val empty = facilities?.isEmpty() == true
    val noTypes = type == null && model.filters.isEmpty()
    val wider = radius.wider
    LazyColumn(contentPadding = PaddingValues(
        start = AndoSpace.gutter, end = AndoSpace.gutter, bottom = AndoSpace.gutter,
    )) {
        item {
            SheetHeading("주변 시설", "지도 중심에서 잰 직선거리 순이에요.")
            Text("검색 범위", style = MaterialTheme.typography.titleMedium)
            FlowRow(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap),
            ) {
                for (option in NearbyRadius.entries) {
                    FilterChip(
                        selected = radius == option,
                        onClick = { onRadius(option) },
                        label = { Text(option.label) },
                        modifier = Modifier.heightIn(min = AndoSpace.touch),
                    )
                }
            }
            Spacer(Modifier.height(AndoSpace.gap))
            Text("목록에 표시할 시설", style = MaterialTheme.typography.titleMedium)
            FlowRow(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap),
            ) {
                FilterChip(
                    selected = type == null,
                    onClick = { onType(null) },
                    label = { Text("지도와 같은 유형") },
                    modifier = Modifier.heightIn(min = AndoSpace.touch),
                )
                for (option in FacilityType.entries) {
                    FilterChip(
                        selected = type == option,
                        onClick = { onType(option) },
                        label = { Text(option.label) },
                        leadingIcon = { Mark(option.glyph, colors.primary, size = 16.dp) },
                        modifier = Modifier.heightIn(min = AndoSpace.touch),
                    )
                }
            }
        }
        item {
            val status = when {
                model.datasetError -> "시설 정보를 열 수 없어요."
                facilities == null -> "주변 시설을 찾는 중이에요."
                empty && noTypes -> "지도 필터에서 선택한 시설 유형이 없어요."
                empty && outside -> "${radius.label} 이내에 등록된 서울 시설이 없어요."
                empty -> "${radius.label} 이내에 해당 시설이 없어요."
                else -> "${radius.label} 이내 ${type?.let { "${it.label} " }.orEmpty()}${numberLabel(facilities.size)}곳"
            }
            Text(
                status,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = AndoSpace.inset, bottom = AndoSpace.tight)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            when {
                model.datasetError -> TextButton(onClick = model::loadFacilities) { Text("다시 불러오기") }
                empty && noTypes -> TextButton(onClick = model::allFilters) { Text("지도에 모든 시설 표시") }
                empty && wider != null -> TextButton(onClick = { onRadius(wider) }) {
                    Text("${wider.label}로 넓히기")
                }
                empty && outside -> TextButton(onClick = {
                    model.backFromPanel()
                    model.moveToCity()
                }) { Text("서울 지도 보기") }
                empty -> TextButton(onClick = model::backFromPanel) { Text("지도에서 위치 바꾸기") }
                else -> Unit
            }
        }
        items(facilities.orEmpty(), key = { it.facility.id }) { (facility, meters) ->
            PlaceRow(facility.name, listOfNotNull(
                facility.type.label, facility.address.ifBlank { null },
                distanceLabel(meters.toDouble()),
            ).joinToString(", "), facility.type.glyph, facility.type.tint) {
                model.select(facility, move = true)
            }
        }
    }
}

@Composable
private fun FacilitySheet(facility: Facility, canRoute: Boolean, locationBusy: Boolean, onRoute: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = AndoSpace.gutter)) {
        Surface(color = facility.type.tint, contentColor = Ink, shape = CircleShape) {
            Row(Modifier.padding(horizontal = AndoSpace.gap, vertical = AndoSpace.gap),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
                Mark(facility.type.glyph, Ink, size = 17.dp)
                Text(facility.type.label, style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.height(AndoSpace.gap))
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
            Modifier.padding(top = AndoSpace.gap), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
        )
        Button(onClick = onRoute, enabled = canRoute, modifier = Modifier.fillMaxWidth().padding(vertical = AndoSpace.gutter)) {
            Mark(Glyph.Route, if (canRoute) scheme.onPrimary else scheme.onSurfaceVariant, size = 19.dp)
            Spacer(Modifier.width(AndoSpace.gap))
            Text(if (locationBusy) "위치 확인 중…" else "내 위치에서 경로")
        }
    }
}

private fun Place.detailLabel(): String = listOf(category.ifBlank { facility?.type?.label.orEmpty() }, subtitle)
    .filter(String::isNotBlank).distinct().joinToString(", ")

private fun Place.isUnlabeledPin(): Boolean = facility == null && name == "지도에서 고른 위치"

private fun Place.coordinateLabel(): String = String.format(Locale.KOREAN, "%.5f, %.5f", point.latitude, point.longitude)

private fun SavedPlace.detailLabel(): String {
    val detail = place.detailLabel().ifBlank { place.coordinateLabel() }
    val original = place.name.takeIf { label != null && !place.isUnlabeledPin() }
    return listOfNotNull(original, detail).distinct().joinToString(" · ")
}

@Composable
private fun SavedPlaceNameDialog(place: Place, saved: SavedPlace?, model: ExploreModel, onClose: () -> Unit) {
    val initialName = saved?.label.orEmpty()
    var draft by rememberSaveable(place.savedPlaceKey(), stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialName, selection = TextRange(0, initialName.length)))
    }
    var submitted by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val adding = saved == null
    val normalized = normalizeSavedPlaceName(draft.text)
    val tooLong = normalized.codePointCount(0, normalized.length) > SAVED_PLACE_NAME_LIMIT
    val editable = model.canEditSavedPlaces
    val save: () -> Unit = {
        if (editable && !tooLong) {
            submitted = true
            if (adding) model.savePlace(place, normalized, onClose)
            else model.renameSavedPlace(place, normalized, onClose)
        }
    }
    AlertDialog(
        onDismissRequest = { if (editable) onClose() },
        title = { Text(if (adding) "장소 저장" else "이름 바꾸기", modifier = Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                Text(if (place.isUnlabeledPin()) place.coordinateLabel() else place.name)
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        submitted = false
                    },
                    label = { Text("장소 이름") },
                    placeholder = { Text("예) 집, 도서관") },
                    supportingText = {
                        if (tooLong) Text("${SAVED_PLACE_NAME_LIMIT}자 이내로 입력해 주세요.")
                        else Text("비워 두면 원래 이름으로 표시해요.")
                    },
                    singleLine = true,
                    readOnly = !editable,
                    isError = tooLong,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                LaunchedEffect(focus) { focus.requestFocus() }
                if (submitted) InlineMessage(model.savedPlacesProblem)
            }
        },
        confirmButton = {
            Button(onClick = save, enabled = editable && !tooLong, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
                Text("저장")
            }
        },
        dismissButton = {
            TextButton(onClick = onClose, enabled = editable, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
                Text("취소")
            }
        },
    )
}

@Composable
private fun SearchSheet(model: ExploreModel, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val center = model.viewport?.center ?: CITY_CENTER
    val endpoint = model.searchEndpoint
    val compactEndpoint = endpoint != null && WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val distanceCenter = center.takeUnless { compactEndpoint }
    val queryIsBlank = model.searchText.isBlank()
    val savedMatches = remember(model.savedPlaces, model.searchText) {
        model.savedPlaces.matchingSavedPlaces(model.searchText)
    }
    val results = remember(model.searchResults, savedMatches) {
        val savedKeys = savedMatches.mapTo(mutableSetOf()) { it.key }
        model.searchResults.filterNot { it.savedPlaceKey() in savedKeys }
    }
    val namedResults = remember(results, endpoint) {
        if (endpoint == null) results else results.filter { it.facility == null }
    }
    val facilityResults = remember(results, endpoint) {
        if (endpoint == null) emptyList() else results.filter { it.facility != null }
    }
    val showMapShortcut = endpoint != null ||
        (!queryIsBlank && !model.searching && results.isEmpty() && savedMatches.isEmpty())
    val shortcutFirst = !compactEndpoint || queryIsBlank ||
        (!model.searching && results.isEmpty() && savedMatches.isEmpty())
    val mapShortcut: @Composable () -> Unit = {
        TextButton(
            onClick = {
                keyboard?.hide()
                if (endpoint != null) model.beginMapPick(endpoint) else model.backFromPanel()
            },
            modifier = Modifier.heightIn(min = AndoSpace.touch),
        ) {
            Mark(Glyph.Pin, colors.primary, size = 17.dp)
            Spacer(Modifier.width(AndoSpace.gap))
            Text(endpoint?.let { "지도에서 ${it.title} 선택" } ?: "지도에서 위치 선택")
        }
    }
    var renameKey by rememberSaveable { mutableStateOf<String?>(null) }
    model.savedPlaces.firstOrNull { it.key == renameKey }?.let { saved ->
        SavedPlaceNameDialog(saved.place, saved, model) { renameKey = null }
    }
    LaunchedEffect(focus, endpoint, model.savedPlacesLoading) {
        if (endpoint == null && model.savedPlacesReady && model.savedPlaces.isEmpty()) focus.requestFocus()
    }
    val closeSearch: () -> Unit = {
        keyboard?.hide()
        model.backFromPanel()
    }
    val choosePlace: (Place) -> Unit = { place ->
        keyboard?.hide()
        model.chooseSearch(place)
    }
    Column(modifier.fillMaxWidth().padding(horizontal = AndoSpace.gutter)) {
        if (endpoint == null) {
            SheetHeading("장소 검색")
        } else if (!compactEndpoint) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${endpoint.title} 검색", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() })
                GlyphButton("검색 닫기", Glyph.Close, colors.onSurfaceVariant, onClick = closeSearch)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = model.searchText,
                onValueChange = model::search,
                label = { Text(if (compactEndpoint) endpoint?.title.orEmpty() else "장소·주소") },
                placeholder = { Text("예) 상호, 역 이름") },
                leadingIcon = if (compactEndpoint) null else { { Mark(Glyph.Search, colors.onSurfaceVariant) } },
                trailingIcon = if (queryIsBlank) null else {
                    { GlyphButton("검색어 지우기", Glyph.Close, colors.onSurfaceVariant) { model.search("") } }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            if (compactEndpoint) GlyphButton("검색 닫기", Glyph.Close, colors.onSurfaceVariant, onClick = closeSearch)
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(top = AndoSpace.tight, bottom = AndoSpace.gap),
        ) {
            if (showMapShortcut && shortcutFirst) item { mapShortcut() }
            when {
                !queryIsBlank && model.searching && savedMatches.isEmpty() -> item {
                    Text("장소 검색 중…", Modifier.padding(vertical = AndoSpace.gap)
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                }
                !queryIsBlank && !model.searching && !model.searchDataAvailable -> item {
                    InlineMessage("서울 장소 데이터를 불러오지 못했어요.")
                    TextButton(onClick = model::loadFacilities, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
                        Text("다시 불러오기")
                    }
                }
                !queryIsBlank && !model.searching && results.isEmpty() && savedMatches.isEmpty() -> item {
                    Text("일치하는 장소를 찾지 못했어요. 검색어를 줄이거나 지도에서 골라 주세요.",
                        Modifier.padding(vertical = AndoSpace.gap).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            if ((queryIsBlank && endpoint == null) || savedMatches.isNotEmpty()) {
                item {
                    Text(
                        "저장한 장소", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = AndoSpace.inset, bottom = AndoSpace.tight).semantics { heading() },
                    )
                    val savedPlacesProblem = model.savedPlacesProblem
                    when {
                        savedPlacesProblem != null -> {
                            InlineMessage(savedPlacesProblem)
                            if (!model.savedPlacesReady) {
                                TextButton(onClick = model::loadSavedPlaces, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
                                    Text("저장한 장소 다시 불러오기")
                                }
                            }
                        }
                        model.savedPlacesLoading ->
                            Text("저장한 장소 불러오는 중…", modifier = Modifier.semantics {
                                liveRegion = LiveRegionMode.Polite
                            }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        model.savedPlaces.isEmpty() ->
                            Text("지도에서 장소를 고른 뒤 저장할 수 있어요.",
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(savedMatches, key = { "saved:${it.key}" }) { saved ->
                    val type = saved.place.facility?.type
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
                        Box(Modifier.weight(1f)) {
                            PlaceRow(saved.displayName, saved.detailLabel(), type?.glyph ?: Glyph.Pin,
                                type?.tint ?: colors.primaryContainer, showArrow = false) {
                                choosePlace(saved.place)
                            }
                        }
                        SavedPlaceActionsMenu(
                            onRename = { renameKey = saved.key },
                            onRemove = { model.removeSavedPlace(saved.place) },
                        ) { showMenu ->
                            GlyphButton(
                                "${saved.displayName} 옵션", Glyph.More, colors.onSurfaceVariant, model.canEditSavedPlaces, showMenu,
                            )
                        }
                    }
                }
            }
            if (results.isNotEmpty() && !compactEndpoint) item {
                Text("지도 중심 기준 직선거리", color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = placeRowIconSize + AndoSpace.gap,
                        top = AndoSpace.tight, bottom = AndoSpace.tight))
            }
            items(namedResults, key = Place::savedPlaceKey) { place ->
                SearchResultRow(place, distanceCenter) { choosePlace(place) }
            }
            if (facilityResults.isNotEmpty()) item {
                Text("안전시설", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = AndoSpace.inset, bottom = AndoSpace.tight).semantics { heading() })
            }
            items(facilityResults, key = Place::savedPlaceKey) { place ->
                SearchResultRow(place, distanceCenter) { choosePlace(place) }
            }
            if (showMapShortcut && !shortcutFirst) item { mapShortcut() }
        }
    }
}

@Composable
private fun SearchResultRow(place: Place, center: RoutePoint?, onChoose: () -> Unit) {
    val type = place.facility?.type
    PlaceRow(place.name, place.detailLabel(), type?.glyph ?: Glyph.Pin,
        type?.tint ?: MaterialTheme.colorScheme.primaryContainer,
        distance = center?.let { distanceLabel(distanceMeters(it, place.point).toDouble()) }, onClick = onChoose)
}

private val placeRowIconSize = 38.dp

@Composable
private fun PlaceRow(
    title: String,
    subtitle: String,
    icon: Glyph,
    tint: Color,
    distance: String? = null,
    showArrow: Boolean = true,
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
        Row(Modifier.padding(vertical = AndoSpace.gap), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(placeRowIconSize).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                Mark(icon, if (icon == Glyph.Pin) colors.onPrimaryContainer else Ink, size = 20.dp)
            }
            Column(Modifier.padding(horizontal = AndoSpace.gap).weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                if (!inlineDistance) distanceText()
            }
            if (inlineDistance && distance != null) {
                distanceText()
                Spacer(Modifier.width(6.dp))
            }
            if (showArrow) Mark(Glyph.Arrow, colors.onSurfaceVariant, size = 18.dp)
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun RoutePlanner(model: ExploreModel, locate: (LocationAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hasEndpoints = model.start != null && model.destination != null
    val canCompare = hasEndpoints && model.repository != null && !model.routeBusy && !model.currentOriginPending
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = AndoSpace.gutter, vertical = AndoSpace.inset),
    ) {
        val inlineActions = maxWidth >= 344.dp && LocalDensity.current.fontScale <= 1.3f
        val pinnedActions = inlineActions && maxHeight >= 168.dp
        Column(verticalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AndoSpace.gap),
            ) {
                EndpointField(Endpoint.DESTINATION, model.destination, model, locate)
                EndpointField(Endpoint.START, model.start, model, locate)
                InlineMessage(model.routeError ?: model.message?.takeUnless { model.currentOriginUnavailable })
                if (model.repository == null) {
                    Text(
                        if (model.datasetError) "시설 데이터를 열 수 없어요." else "도보 경로에 필요한 시설 정보를 불러오고 있어요.",
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (model.datasetError) colors.error else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (model.datasetError) TextButton(onClick = model::loadFacilities) { Text("다시 불러오기") }
                }
                if (!pinnedActions) RoutePlannerActions(model, canCompare, inlineActions)
                if (model.routes != null || model.routeBusy) {
                    TextButton(onClick = model::reopenRouteResults) {
                        Text(if (model.routeBusy) "계산 상태 보기" else "계산한 경로 보기")
                    }
                }
            }
            if (pinnedActions) RoutePlannerActions(model, canCompare, inline = true)
        }
    }
}

@Composable
private fun RoutePlannerActions(model: ExploreModel, canCompare: Boolean, inline: Boolean) {
    val compare: @Composable (Modifier) -> Unit = { modifier ->
        Button(onClick = model::compareRoutes, enabled = canCompare,
            modifier = modifier.heightIn(min = AndoSpace.touch), shape = RoundedCornerShape(AndoSpace.inset),
        ) {
            Text("경로 비교하기")
        }
    }
    val swap: @Composable () -> Unit = {
        TextButton(
            onClick = model::swapRouteEndpoints,
            enabled = model.start != null || model.destination != null,
            modifier = Modifier.heightIn(min = AndoSpace.touch),
        ) {
            Text("출발·도착 바꾸기", modifier = Modifier.clearAndSetSemantics {
                contentDescription = "출발지와 목적지 바꾸기"
            })
        }
    }
    if (inline) {
        Row(horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap), verticalAlignment = Alignment.CenterVertically) {
            compare(Modifier.weight(1f))
            swap()
        }
    } else {
        Column {
            compare(Modifier.fillMaxWidth())
            swap()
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
    val isDestination = endpoint == Endpoint.DESTINATION
    val fieldColor = if (isDestination) colors.primaryContainer else colors.surfaceVariant
    val fieldInk = if (isDestination) colors.onPrimaryContainer else colors.onSurfaceVariant
    val value = place?.let(model::placeDisplayName) ?: when {
        isDestination -> "상호명·랜드마크 검색"
        model.usesCurrentOrigin -> "내 위치"
        else -> "출발지 선택"
    }
    val originStatus = when {
        isDestination -> null
        model.currentOriginPending -> "위치 확인 중…"
        model.currentOriginUnavailable -> model.message ?: "내 위치를 확인하지 못했어요."
        else -> null
    }
    val canResetOrigin = !isDestination && (!model.usesCurrentOrigin || model.currentOriginUnavailable)
    val showMapPick = isDestination || (place == null && !model.currentOriginPending)
    Column(Modifier.fillMaxWidth()) {
        Surface(
            onClick = { model.beginSearch(endpoint) },
            color = fieldColor, contentColor = fieldInk, shape = RoundedCornerShape(AndoSpace.inset),
            modifier = Modifier.fillMaxWidth().heightIn(min = AndoSpace.touch),
        ) {
            Row(
                Modifier.padding(horizontal = AndoSpace.inset, vertical = AndoSpace.gap),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AndoSpace.inset),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(endpoint.title, style = MaterialTheme.typography.labelMedium)
                    Text(value, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (originStatus != null) Text(originStatus, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = AndoSpace.tight).semantics { liveRegion = LiveRegionMode.Polite })
                }
                Mark(Glyph.Search, fieldInk, size = 20.dp)
            }
        }
        if (canResetOrigin || showMapPick) {
            FlowRow(Modifier.padding(horizontal = AndoSpace.tight), horizontalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
                if (canResetOrigin) {
                    TextButton(
                        onClick = { locate(LocationAction.ROUTE_START) },
                        enabled = !model.locationBusy && !model.currentOriginPending,
                        modifier = Modifier.heightIn(min = AndoSpace.touch),
                    ) { Text("내 위치 사용") }
                }
                if (showMapPick) TextButton(
                    onClick = { model.beginMapPick(endpoint) }, modifier = Modifier.heightIn(min = AndoSpace.touch),
                ) {
                    Mark(Glyph.Pin, colors.primary, size = 18.dp)
                    Spacer(Modifier.width(AndoSpace.tight))
                    Text("지도에서 선택", modifier = Modifier.clearAndSetSemantics {
                        contentDescription = "지도에서 ${endpoint.title} 선택"
                    })
                }
            }
        }
    }
}

@Composable
private fun RouteResults(model: ExploreModel, modifier: Modifier, nightMap: Boolean) {
    val colors = MaterialTheme.colorScheme
    val progress = model.routeProgress
    val result = model.routes
    Surface(color = colors.surface, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = AndoSpace.inset, vertical = AndoSpace.tight)) {
            RouteResultsHeader(model, hasRoutes = result != null, calculating = progress != null)
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(top = AndoSpace.tight, bottom = AndoSpace.gap),
            ) {
                if (progress != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = AndoSpace.inset),
                        trackColor = colors.primaryContainer)
                    Text(progress.label, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                InlineMessage(model.routeError)
                if (result != null) {
                    val alternate = result.alternative
                    val dark = isSystemInDarkTheme()
                    RouteMapLegend(nightMap, model.useAlternative && alternate != null, alternate != null)
                    Text("등록 시설은 경로 25 m 이내 기준", color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = AndoSpace.tight, bottom = AndoSpace.gap))
                    val standardCard: @Composable (Modifier) -> Unit = { box ->
                        RouteCard("일반 경로", result.standard, if (dark) StandardRoute else StandardRouteOnPaper,
                            !model.useAlternative, box) { model.selectRoute(false) }
                    }
                    val alternateCard: @Composable (Modifier) -> Unit = { box ->
                        alternate?.let {
                            RouteCard("시설이 더 많은 경로", it, if (dark) AlternateRoute else AlternateRouteOnPaper,
                                model.useAlternative, box, routeDifference(result.standard, it)) { model.selectRoute(true) }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                        if (LocalDensity.current.fontScale > 1.25f || maxWidth < 330.dp || alternate == null) {
                            Column(verticalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                                standardCard(Modifier.fillMaxWidth())
                                alternateCard(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                                standardCard(Modifier.weight(1f))
                                alternateCard(Modifier.weight(1f))
                            }
                        }
                    }
                    if (alternate == null) {
                        val maxPercent = ((RouteRouter.MAX_DETOUR_FACTOR - 1.0) * 100).roundToInt()
                        val maxDistance = distanceLabel(RouteRouter.MAX_DETOUR_METERS)
                        Text(
                            "일반 경로보다 $maxPercent% 이내, 최대 $maxDistance 더 걷는 범위에서 시설을 더 지나는 대안을 찾지 못했어요.",
                            Modifier.padding(top = AndoSpace.gap), style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    val selectedPath = if (model.useAlternative) alternate ?: result.standard else result.standard
                    FacilityBreakdown(selectedPath, model)
                    if (maxOf(result.startOffsetMeters, result.endOffsetMeters) > 20) {
                        Text("선택한 위치 근처의 보행로에서 출발하는 경로예요.",
                            Modifier.padding(top = AndoSpace.tight), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                val start = model.start?.let(model::placeDisplayName).orEmpty()
                val destination = model.destination?.let(model::placeDisplayName).orEmpty()
                if (start.isNotEmpty() && destination.isNotEmpty()) {
                    Spacer(Modifier.height(AndoSpace.gap))
                    Text("출발 $start", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text("도착 $destination", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun RouteResultsHeader(model: ExploreModel, hasRoutes: Boolean, calculating: Boolean) {
    val title: @Composable (Modifier) -> Unit = { modifier ->
        Text("경로 비교", style = MaterialTheme.typography.titleMedium, modifier = modifier.semantics { heading() })
    }
    val actions: @Composable () -> Unit = {
        if (hasRoutes) TextButton(
            onClick = model::showWholeRoute, modifier = Modifier.heightIn(min = AndoSpace.touch),
        ) { Text("경로 전체 보기") }
        TextButton(onClick = model::editRoute, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
            Text(if (calculating) "계산 취소" else "수정")
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if ((hasRoutes && maxWidth < 390.dp) || LocalDensity.current.fontScale > 1.5f) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    title(Modifier.weight(1f))
                    EmergencyButton(model::openHelp)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AndoSpace.tight)) { actions() }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
                title(Modifier.weight(1f))
                actions()
                EmergencyButton(model::openHelp)
            }
        }
    }
}

@Composable
private fun RouteMapLegend(nightMap: Boolean, usingAlternative: Boolean, hasAlternative: Boolean) {
    val backdrop = if (nightMap) MapNightPaper else MapDayPaper
    val selectedTint = if (usingAlternative) {
        if (nightMap) AlternateRoute else AlternateRouteOnPaper
    } else if (nightMap) StandardRoute else StandardRouteOnPaper
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AndoSpace.inset),
        verticalArrangement = Arrangement.spacedBy(AndoSpace.tight),
    ) {
        RouteLegendItem("지도에 강조한 경로", selectedTint, backdrop)
        if (hasAlternative) {
            RouteLegendItem("다른 경로", if (nightMap) QuietLight else InactiveRouteOnPaper, backdrop, dashed = true)
        }
    }
}

@Composable
private fun RouteLegendItem(label: String, tint: Color, backdrop: Color, dashed: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.tight)) {
        Canvas(Modifier.size(AndoSpace.section, AndoSpace.inset).background(backdrop, CircleShape)) {
            val inset = 2.dp.toPx()
            drawLine(
                tint, Offset(inset, center.y), Offset(size.width - inset, center.y),
                strokeWidth = (if (dashed) 2.dp else 4.dp).toPx(),
                cap = if (dashed) StrokeCap.Butt else StrokeCap.Round,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null,
            )
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal data class RouteDifference(val facilities: String, val distance: String, val duration: String)

internal fun routeDifference(standard: RoutePath, alternative: RoutePath): RouteDifference {
    val extraFacilities = alternative.facilityCount - standard.facilityCount
    val rawMeters = (alternative.distanceMeters - standard.distanceMeters).coerceAtLeast(0.0)
    val extraMeters = rawMeters.roundToInt()
    val extraMinutes = (alternative.durationMinutes - standard.durationMinutes).coerceAtLeast(0)
    val distance = when {
        rawMeters == 0.0 -> "거리 같음"
        extraMeters == 0 -> "거리 1 m 미만"
        else -> "거리 +${distanceLabel(extraMeters.toDouble())}"
    }
    val duration = if (extraMinutes == 0) "예상 시간 같음" else "예상 시간 +${numberLabel(extraMinutes)}분"
    return RouteDifference("시설 +${numberLabel(extraFacilities)}곳", distance, duration)
}

@Composable
private fun FacilityBreakdown(path: RoutePath, model: ExploreModel) {
    val repo = model.repository ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (path.facilityIds.isEmpty()) return
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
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
    comparison: RouteDifference? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selection by animateFloatAsState(
        if (active) 1f else 0f, animationSpec = tween(durationMillis = 140), label = "route selection",
    )
    Surface(
        shape = RoundedCornerShape(15.dp),
        color = lerp(colors.surface, colors.surfaceVariant, selection),
        border = BorderStroke((1f + selection).dp, lerp(colors.outlineVariant, routeTint, selection)),
        modifier = modifier.heightIn(min = AndoSpace.touch)
            .selectable(selected = active, role = Role.RadioButton, onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = AndoSpace.inset, vertical = AndoSpace.gap)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    if (active) Mark(Glyph.Check, routeTint, size = 17.dp)
                    else Box(Modifier.width(AndoSpace.inset).height(3.dp).background(routeTint, CircleShape))
                }
                Text(title, style = MaterialTheme.typography.labelLarge)
            }
            Text("약 ${numberLabel(path.durationMinutes)}분", modifier = Modifier.padding(top = AndoSpace.tight),
                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold)
            val metricStyle = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                Text(distanceLabel(path.distanceMeters.roundToInt().toDouble()), style = metricStyle)
                Text("등록 시설 ${numberLabel(path.facilityCount)}곳", style = metricStyle, fontWeight = FontWeight.SemiBold)
            }
            if (comparison != null) {
                HorizontalDivider(Modifier.padding(vertical = AndoSpace.gap))
                Text("일반 경로 대비", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                    Text(comparison.facilities, style = metricStyle, fontWeight = FontWeight.SemiBold)
                    Text(comparison.distance, style = metricStyle)
                    Text(comparison.duration, style = metricStyle)
                }
            }
        }
    }
}

@Composable
private fun HelpSheet(dial: () -> Unit, onClose: () -> Unit, message: String?) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = AndoSpace.gutter)) {
        SheetHeading("112에 도움 요청", "위급한 상황이라면 전화 앱을 열고 112에 전화하세요.")
        Button(
            onClick = dial, colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
            modifier = Modifier.fillMaxWidth().heightIn(min = AndoSpace.touch),
        ) {
            Mark(Glyph.Phone, scheme.onError, size = 19.dp)
            Spacer(Modifier.width(AndoSpace.gap))
            Text("112 전화 앱 열기")
        }
        InlineMessage(message)
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("닫기") }
    }
}

@Composable
private fun InlineMessage(message: String?) {
    if (!message.isNullOrBlank()) {
        Text(message, Modifier.padding(top = AndoSpace.gap).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SheetHeading(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = AndoSpace.gap)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = AndoSpace.tight))
    }
}

private fun distanceLabel(meters: Double): String = if (meters < 1000) {
    "${numberLabel(meters.toInt())} m"
} else {
    val decimal = NumberFormat.getNumberInstance(Locale.KOREAN).apply { maximumFractionDigits = 1 }
    "${decimal.format(meters / 1000)} km"
}
