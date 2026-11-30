@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.wjdals988.saferoot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class SettingsPage(val title: String) {
    HOME("더보기"), VERSIONS("업데이트 내역"), SOURCES("시설 데이터 출처"), PRIVACY("지도와 개인정보"),
}

private data class ReleaseNotes(val version: String, val changes: List<String>)

private val releaseHistory = listOf(
    ReleaseNotes("1.7.0", listOf(
        "지도 아래에서 길찾기를 설정해요. 내 위치에서 출발해 상호명을 검색하거나 지도를 눌러 목적지를 고를 수 있어요.",
        "주변 시설을 300 m, 800 m, 1.5 km 반경에서 찾아볼 수 있어요.",
        "저장한 장소에 나만의 이름을 붙이고 경로에서도 알아볼 수 있어요.",
        "지도 거리 눈금과 경로 전체 보기 버튼을 추가하고, 비교 카드의 선택 표시와 숫자 배치를 다듬었어요.",
    )),
    ReleaseNotes("1.6.1", listOf("큰 글자에서도 길찾기 버튼과 오프라인·위치 안내를 쉽게 읽을 수 있도록 줄바꿈을 다듬었어요.")),
    ReleaseNotes("1.6.0", listOf(
        "지도와 시작 화면을 밝은 청록색으로 바꾸고 장소 검색과 시설 필터를 한 줄에 모았어요.",
        "장소를 저장해 두면 검색에서 다시 열거나 도보 경로의 출발지와 목적지로 쓸 수 있어요.",
        "출발지와 목적지를 서로 바꾸고, 시설이 더 많은 길의 추가 시간과 거리를 비교할 수 있어요.",
        "시설 필터에서 고른 유형을 다음 실행에도 기억해요.",
    )),
    ReleaseNotes("1.5.0", listOf(
        "서울의 실제 보행로를 따라 길이 밝혀지는 새 시작 화면을 만들었어요.",
        "검색 결과와 지도의 안내를 정리하고, 장소를 고른 상태에서도 112 버튼을 바로 누를 수 있어요.",
        "도보 지도 준비와 경로 비교를 구분하고, 계산을 취소해도 출발지와 목적지를 유지해요.",
    )),
    ReleaseNotes("1.4.1", listOf("이름이 같은 가게를 구분할 수 있도록 검색 결과에 지도 중심에서의 거리를 표시해요.")),
    ReleaseNotes("1.4.0", listOf(
        "앱을 처음 열 때 안도 시작 화면을 표시해요.",
        "밝은 지도로 시작하고 서울의 가게, 역, 건물 이름을 지도와 검색에서 확인할 수 있어요.",
        "장소를 고르면 핀과 이름을 표시해요. 내 위치에서 바로 경로를 비교할 수 있어요.",
    )),
    ReleaseNotes("1.3.0", listOf(
        "앱 이름을 안도로 바꿨어요.",
        "더보기의 앱 버전에 빨간 점이 뜨면 새 APK를 받을 수 있어요.",
    )),
    ReleaseNotes("1.2.0", listOf(
        "앱 이름과 아이콘을 밤길로 바꾸고, 시작할 때 길과 가로등이 나타나는 애니메이션을 추가했어요.",
        "지도, 경로, 더보기 탭 사이를 이동해도 지도 위치와 경로 입력을 유지해요.",
        "앱 버전과 업데이트 내역, 현재 지도 공급자와 연결 상태를 확인할 수 있어요.",
    )),
    ReleaseNotes("1.1.2", listOf("내 위치나 지도에 표시할 시설이 바뀔 때 화면이 바로 갱신되도록 고쳤어요.")),
    ReleaseNotes("1.1.1", listOf("서울 오프라인 지도에 생활도로와 보행로를 추가하고, 시설 묶음에 개수를 표시했어요.")),
    ReleaseNotes("1.1.0", listOf(
        "앱을 열면 내 위치를 지도 중심에 표시하고, 주야간 지도를 선택할 수 있게 했어요.",
        "두 경로의 거리, 시간, 시설 수 차이와 시설 유형별 개수를 보여줘요.",
    )),
    ReleaseNotes("1.0.0", listOf("서울 안전시설 지도, 도보 경로 비교, 위치 공유, 112 전화 화면을 처음 제공했어요.")),
)

@Composable
internal fun SettingsContent(
    page: SettingsPage,
    model: ExploreModel,
    basemap: BasemapState,
    naverEnabled: Boolean,
    naverFailure: NaverMapFailure?,
    openPage: (SettingsPage) -> Unit,
    openLink: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sources = model.repository?.sources.orEmpty()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        key(page) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                contentPadding = PaddingValues(start = AndoSpace.gutter, end = AndoSpace.gutter, top = AndoSpace.gutter, bottom = AndoSpace.section),
            ) {
                when (page) {
                    SettingsPage.HOME -> {
                        item {
                            SettingsHeading("지도 밝기")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                                for (theme in MapTheme.entries) {
                                    FilterChip(
                                        selected = model.mapTheme == theme, onClick = { model.changeMapTheme(theme) },
                                        label = { Text(theme.label) }, modifier = Modifier.heightIn(min = AndoSpace.touch),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = colors.primaryContainer,
                                            selectedLabelColor = colors.onPrimaryContainer,
                                        ),
                                    )
                                }
                            }
                            MapProviderRow(basemap, naverEnabled, naverFailure) { model.openTab(MainTab.MAP) }
                            SettingsHeading("앱 정보", Modifier.padding(top = AndoSpace.section))
                            val update = model.appUpdate
                            SettingsRow(
                                "앱 버전 ${BuildConfig.VERSION_NAME}",
                                update?.let { "새 버전 ${it.version} APK 다운로드" } ?: "업데이트 내역",
                                Glyph.History, hasUpdate = update != null,
                            ) {
                                if (update != null) openLink(update.apkUrl) else openPage(SettingsPage.VERSIONS)
                            }
                            if (update != null) {
                                TextButton(onClick = { openPage(SettingsPage.VERSIONS) }, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
                                    Text("업데이트 내역")
                                }
                            }
                            SettingsRow("시설 데이터 출처", "서울 공공데이터와 갱신 기준", Glyph.Layers) {
                                openPage(SettingsPage.SOURCES)
                            }
                            SettingsRow("지도와 개인정보", "지도 출처와 위치 정보 사용 방식", Glyph.Info) {
                                openPage(SettingsPage.PRIVACY)
                            }
                        }
                    }
                    SettingsPage.VERSIONS -> {
                        items(releaseHistory, key = { it.version }) { release ->
                            val installed = release.version == BuildConfig.VERSION_NAME
                            Column(Modifier.fillMaxWidth().padding(vertical = AndoSpace.gutter)) {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                                    Text(release.version, style = MaterialTheme.typography.titleLarge,
                                        modifier = Modifier.semantics { heading() })
                                    if (installed) Text("설치된 버전", color = colors.primary,
                                        style = MaterialTheme.typography.labelLarge)
                                }
                                for (change in release.changes) {
                                    Text(change, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(top = AndoSpace.gap))
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant)
                        }
                    }
                    SettingsPage.SOURCES -> {
                        item {
                            Text(
                                "각 기관의 공개 자료를 사용합니다. 조사 범위와 기준일은 제공 기관마다 다릅니다. 시설의 운영·점등 상태는 현장에서 확인해 주세요.",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (sources.isEmpty()) {
                                Text(
                                    if (model.datasetError) "시설 자료를 열 수 없어요." else "시설 출처를 불러오는 중…",
                                    modifier = Modifier.padding(top = AndoSpace.inset).semantics { liveRegion = LiveRegionMode.Polite },
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                                )
                                if (model.datasetError) TextButton(onClick = model::loadFacilities) { Text("다시 불러오기") }
                            }
                        }
                        items(sources, key = { it.title }) { source ->
                            Column(Modifier.fillMaxWidth().padding(top = AndoSpace.gutter, bottom = AndoSpace.tight)) {
                                SettingsHeading(source.title)
                                Text(source.coverage, style = MaterialTheme.typography.bodyMedium)
                                Text("${source.reference} / ${source.license}",
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { openLink(source.url) }, modifier = Modifier.heightIn(min = AndoSpace.touch)) {
                                    Text("원본 데이터 보기")
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant)
                        }
                    }
                    SettingsPage.PRIVACY -> item {
                        SettingsHeading("지도와 도보망")
                        Text("도보망과 서울 오프라인 지도는 OpenStreetMap 데이터를 사용합니다. 배경 지도 제공자는 지도에 표기됩니다.",
                            style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { openLink("https://www.openstreetmap.org/copyright") },
                            modifier = Modifier.heightIn(min = AndoSpace.touch)) { Text("OpenStreetMap 저작권 및 ODbL") }
                        HorizontalDivider(Modifier.padding(vertical = AndoSpace.inset), color = colors.outlineVariant)
                        SettingsHeading("위치 정보 사용")
                        Text("위치 권한을 허용하면 앱을 열 때 기기에서 현재 위치를 확인합니다. 위치 공유를 누르면 Android 공유 화면이 열립니다. 지도 제공자는 화면에 표시할 영역의 요청을 받습니다.",
                            style = MaterialTheme.typography.bodyLarge)
                        Text("저장한 장소와 직접 붙인 이름은 이 기기에 보관합니다. 장소 검색의 저장 목록에서 개별 장소를 삭제할 수 있어요.",
                            modifier = Modifier.padding(top = AndoSpace.gap), style = MaterialTheme.typography.bodyLarge)
                        TextButton(
                            onClick = { openLink("https://openfreemap.org/privacy/") },
                            modifier = Modifier.heightIn(min = AndoSpace.touch),
                        ) { Text("OpenFreeMap 개인정보처리방침") }
                        if (naverEnabled || naverFailure != null) TextButton(
                            onClick = { openLink("https://www.ncloud.com/policy/infou/infou") },
                            modifier = Modifier.heightIn(min = AndoSpace.touch),
                        ) { Text("네이버 클라우드 개인정보처리방침") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHeading(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.titleMedium,
        modifier = modifier.padding(bottom = AndoSpace.gap).semantics { heading() })
}

@Composable
private fun SettingsRow(title: String, detail: String, glyph: Glyph, hasUpdate: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
        Row(
            Modifier.padding(vertical = AndoSpace.inset), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AndoSpace.inset),
        ) {
            Box(Modifier.size(35.dp).background(colors.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center) {
                Mark(glyph, colors.onPrimaryContainer, size = 18.dp)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (hasUpdate) Box(Modifier.size(8.dp).background(colors.error, CircleShape))
                }
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    modifier = if (hasUpdate) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
            }
            Mark(Glyph.Arrow, colors.onSurfaceVariant, size = 18.dp)
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun MapProviderRow(
    basemap: BasemapState,
    naverEnabled: Boolean,
    failure: NaverMapFailure?,
    openMap: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val provider = when {
        naverEnabled -> if (basemap == BasemapState.ONLINE) "네이버 지도 사용 중" else "네이버 지도 연결 중…"
        basemap == BasemapState.ONLINE -> "OpenFreeMap 사용 중"
        basemap == BasemapState.UNAVAILABLE -> "서울 오프라인 지도 사용 중"
        else -> "OpenFreeMap 연결 중…"
    }
    val status = when (failure) {
        NaverMapFailure.AUTHORIZATION -> "네이버 지도 인증에 실패했어요. Android 패키지 등록을 확인해 주세요."
        NaverMapFailure.QUOTA_OR_SERVICE -> "네이버 지도 서비스 상태 또는 이용 한도를 확인해 주세요."
        NaverMapFailure.CLIENT_MISSING -> "네이버 지도 Client ID 설정을 확인해 주세요."
        NaverMapFailure.AUTH_OTHER -> "네이버 지도 인증 요청을 완료하지 못했어요."
        NaverMapFailure.INITIAL_LOAD_TIMEOUT -> "네이버 지도를 제시간에 불러오지 못했어요."
        NaverMapFailure.SDK_INITIALIZATION -> "네이버 지도를 시작하지 못했어요."
        null -> null
    }
    Column(Modifier.fillMaxWidth().padding(top = AndoSpace.gap, bottom = AndoSpace.inset)) {
        Text("지도 연결", style = MaterialTheme.typography.titleMedium)
        Text(provider, color = colors.primary, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (status != null) Text(status, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = AndoSpace.tight))
        if (basemap == BasemapState.LOADING) TextButton(onClick = openMap) { Text("지도에서 연결 확인") }
    }
    HorizontalDivider(color = colors.outlineVariant)
}
