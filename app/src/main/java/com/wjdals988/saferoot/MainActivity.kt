package com.wjdals988.saferoot

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.wjdals988.saferoot.routing.RoutePoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MainActivity : ComponentActivity() {
    private val model: ExploreModel by viewModels()
    private var surface by mutableStateOf<MapSurface?>(null)
    private var pendingLocation by mutableStateOf<LocationRequest?>(null)
    private var activeLocation by mutableStateOf<LocationRequest?>(null)
    private var locationJob: Job? = null
    private var showingIntro by mutableStateOf(false)
    private var usingNaver by mutableStateOf(false)
    private var naverFailure by mutableStateOf<NaverMapFailure?>(null)
    private val locationPreferences by lazy { getSharedPreferences("location_prompt", MODE_PRIVATE) }
    private val locationSettingsHint: String
        get() = getString(R.string.location_settings_hint, getString(R.string.app_name))

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val request = pendingLocation ?: return@registerForActivityResult
        pendingLocation = null
        if (!model.isLocationRequestCurrent(request)) return@registerForActivityResult
        if (hasLocationPermission()) {
            locate(request)
        } else {
            locationFailed(request, LocationFailure.PERMISSION)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showingIntro = savedInstanceState == null && !introShownInProcess
        introShownInProcess = true
        applySystemBarStyle()
        pendingLocation = savedInstanceState?.getString("locationAction")?.let { name ->
            LocationRequest(LocationAction.valueOf(name), savedInstanceState.getInt("locationRouteRevision").takeUnless { it == 0 })
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch {
                    snapshotFlow { model.needsAutomaticRouteOrigin && !model.locationBusy && pendingLocation == null }
                        .collect { ready -> if (ready) requestLocation(LocationAction.AUTO_ROUTE_START) }
                }
                launch {
                    snapshotFlow { activeLocation?.takeUnless(model::isLocationRequestCurrent) }
                        .collect { stale -> if (stale != null && stale == activeLocation) locationJob?.cancel() }
                }
            }
        }
        val clientId = BuildConfig.NAVER_MAP_CLIENT_ID
        if (clientId.isNotBlank() && savedInstanceState?.getInt("naverBuild") == BuildConfig.VERSION_CODE) {
            val previousFailure = savedInstanceState.getString("naverFailure")
            naverFailure = NaverMapFailure.entries.firstOrNull { it.name == previousFailure }
        }
        usingNaver = clientId.isNotBlank() && naverFailure == null
        val wasNaver = savedInstanceState?.getBoolean("naverActive")
        val nativeState = savedInstanceState?.takeIf { wasNaver == usingNaver }
        val restoredRequest = nativeState?.getLong("appliedMapCamera")?.takeUnless { it == 0L }
        surface = if (usingNaver) {
            createNaverSurface(this, clientId, nativeState, restoredRequest, ::fallBackFromNaver)
                ?: createOpenMap(null, null).also {
                    usingNaver = false
                    naverFailure = NaverMapFailure.SDK_INITIALIZATION
                }
        } else {
            createOpenMap(nativeState, restoredRequest)
        }
        setContent {
            BamgilTheme {
                AndoStartup(showingIntro, onFinished = ::finishIntro) {
                    surface?.let { map ->
                        ExploreScreen(
                            model = model, map = map,
                            locate = ::requestLocation, dial = ::openDialer, openLink = ::openLink,
                            naverEnabled = usingNaver, naverFailure = naverFailure,
                        )
                    }
                }
            }
        }
    }

    private fun createOpenMap(savedState: Bundle?, restoredRequest: Long?): MapSurface {
        MapLibre.getInstance(this)
        val view = MapView(
            this,
            MapLibreMapOptions.createFromAttributes(this).textureMode(true)
                .localIdeographFontFamily("sans-serif"),
        )
        view.onCreate(savedState)
        val dark = when (model.mapTheme) {
            MapTheme.DAY -> false
            MapTheme.NIGHT -> true
            MapTheme.SYSTEM -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        }
        return SafetyMap(view, savedState != null, restoredRequest, dark)
    }

    private fun fallBackFromNaver(reason: NaverMapFailure) {
        if (!usingNaver || isFinishing || isDestroyed) return
        usingNaver = false
        naverFailure = reason
        val previous = surface ?: return
        val started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (resumed) previous.onPause()
        if (started) previous.onStop()
        val replacement = createOpenMap(null, null)
        val cameraRequest = model.cameraRequest
        if (cameraRequest == null || cameraRequest.id == previous.appliedCameraRequest) {
            model.restoreViewport(model.viewport)
        }
        surface = replacement
        previous.destroy()
        if (started) replacement.onStart()
        if (resumed) replacement.onResume()
    }

    override fun onStart() {
        super.onStart()
        surface?.onStart()
    }

    override fun onResume() {
        super.onResume()
        surface?.onResume()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (hasLocationPermission()) model.resumeRouteOriginWithPermission()
        if (!showingIntro || hasLocationPermission()) requestInitialLocation()
    }

    private fun finishIntro() {
        showingIntro = false
        applySystemBarStyle()
        window.decorView.postOnAnimation {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) requestInitialLocation()
        }
    }

    private fun applySystemBarStyle() {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (showingIntro) {
            SystemBarStyle.light(transparent, transparent)
        } else {
            SystemBarStyle.auto(transparent, transparent)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private fun requestInitialLocation() {
        if (pendingLocation != null || model.locationBusy) return
        when {
            model.initialLocation == InitialLocation.WAITING -> requestLocation(LocationAction.INITIAL)
            model.initialLocation == InitialLocation.DENIED && hasLocationPermission() ->
                locate(model.beginLocationRequest(LocationAction.INITIAL))
        }
    }

    override fun onPause() {
        surface?.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (showingIntro) {
            showingIntro = false
            applySystemBarStyle()
        }
        locationJob?.cancel()
        surface?.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        surface?.destroy()
        surface = null
        super.onDestroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        surface?.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        surface?.onSaveInstanceState(outState)
        outState.putString("locationAction", pendingLocation?.action?.name)
        pendingLocation?.routeRevision?.let { outState.putInt("locationRouteRevision", it) }
        outState.putBoolean("naverActive", usingNaver)
        outState.putInt("naverBuild", BuildConfig.VERSION_CODE)
        outState.putString("naverFailure", naverFailure?.name)
        surface?.appliedCameraRequest?.let { outState.putLong("appliedMapCamera", it) }
    }

    private fun requestLocation(action: LocationAction) {
        if (model.locationBusy || pendingLocation != null) return
        if (action == LocationAction.AUTO_ROUTE_START && !model.needsAutomaticRouteOrigin) return
        val request = model.beginLocationRequest(action)
        if (hasLocationPermission()) {
            locate(request)
            return
        }
        val prompted = locationPreferences.getBoolean("asked", false)
        if (prompted && (action == LocationAction.INITIAL || action == LocationAction.AUTO_ROUTE_START)) {
            locationFailed(request, LocationFailure.PERMISSION)
            return
        }
        if (prompted &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
        ) {
            locationFailed(request, LocationFailure.PERMISSION, locationSettingsHint)
            launchExternal(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
                locationSettingsHint,
            )
            return
        }
        locationPreferences.edit().putBoolean("asked", true).apply()
        if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.PERMISSION
        pendingLocation = request
        askPermission.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
    }

    private fun locate(request: LocationRequest) {
        if (!model.isLocationRequestCurrent(request)) return
        val action = request.action
        activeLocation = request
        model.locationBusy = true
        if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.FIXING
        locationJob = lifecycleScope.launch {
            try {
                val location = withTimeoutOrNull(9_500) {
                    currentLocation(quick = action == LocationAction.INITIAL || action == LocationAction.CENTER)
                }
                if (!model.isLocationRequestCurrent(request)) return@launch
                if (location == null) {
                    locationFailed(request, LocationFailure.UNAVAILABLE)
                    return@launch
                }
                val point = RoutePoint(location.latitude, location.longitude)
                val approximate = !hasFineLocation() || locationAccuracy(location) > 100f
                model.onLocation(point, request, approximate, location.elapsedRealtimeNanos)
                if (action == LocationAction.SHARE) shareLocation(point, approximate)
            } catch (_: SecurityException) {
                locationFailed(request, LocationFailure.PERMISSION, locationSettingsHint)
            } finally {
                if (action == LocationAction.INITIAL && model.initialLocation == InitialLocation.FIXING) {
                    model.initialLocation = InitialLocation.WAITING
                }
                model.finishLocationRequest(request)
                activeLocation = null
                model.locationBusy = false
            }
        }
    }

    private fun locationFailed(request: LocationRequest, reason: LocationFailure, detail: String? = null) {
        if (!model.isLocationRequestCurrent(request)) return
        if (request.action == LocationAction.INITIAL) {
            model.initialLocation = if (reason == LocationFailure.PERMISSION) InitialLocation.DENIED else InitialLocation.UNAVAILABLE
        } else if (request.action != LocationAction.AUTO_ROUTE_START) {
            model.message = detail ?: when (reason) {
                LocationFailure.PERMISSION -> "위치 권한을 허용하거나 지도에서 위치를 선택해 주세요."
                LocationFailure.UNAVAILABLE -> "현재 위치를 찾지 못했어요. 위치 설정을 확인하거나 지도에서 골라 주세요."
            }
        }
        model.failLocationRequest(request, reason)
    }

    private suspend fun currentLocation(quick: Boolean): Location? {
        val manager = getSystemService(LocationManager::class.java)
        val enabled = manager.getProviders(true)
        val fusedProvider = if (android.os.Build.VERSION.SDK_INT >= 31) {
            LocationManager.FUSED_PROVIDER.takeIf { it in enabled }
        } else null
        val preciseLocationAllowed = hasFineLocation()
        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { preciseLocationAllowed && it in enabled },
            LocationManager.NETWORK_PROVIDER.takeIf { it in enabled },
            fusedProvider,
        )
        val acceptApproximate = quick || !preciseLocationAllowed
        val cached = providers.mapNotNull { lastLocation(manager, it) }.minByOrNull(::locationAccuracy)
        if (cached != null && (acceptApproximate || locationAccuracy(cached) <= 100f)) return cached
        if (providers.isEmpty()) return cached
        var best = cached
        return channelFlow {
            for (provider in providers) launch {
                val timeout = when {
                    acceptApproximate || providers.size == 1 -> 8_500L
                    provider == LocationManager.GPS_PROVIDER -> 6_500L
                    else -> 7_900L
                }
                withTimeoutOrNull(timeout) { providerLocation(manager, provider) }?.let { send(it) }
            }
        }.firstOrNull { candidate ->
            val previous = best
            if (previous == null || locationAccuracy(candidate) < locationAccuracy(previous)) best = candidate
            acceptApproximate || locationAccuracy(candidate) <= 100f
        } ?: best
    }

    private fun locationAccuracy(location: Location): Float =
        location.accuracy.takeIf { location.hasAccuracy() && it.isFinite() && it >= 0f } ?: Float.POSITIVE_INFINITY

    private fun lastLocation(manager: LocationManager, provider: String): Location? = try {
        manager.getLastKnownLocation(provider)?.takeIf { isUsableLocation(it, maxAgeNanos = 30_000_000_000L) }
    } catch (_: SecurityException) {
        null
    }

    private suspend fun providerLocation(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val cancel = CancellationSignal()
            continuation.invokeOnCancellation { cancel.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager, provider, cancel, ContextCompat.getMainExecutor(this),
                ) { result ->
                    if (continuation.isActive) {
                        val fresh = result?.takeIf { isUsableLocation(it, maxAgeNanos = CURRENT_ORIGIN_MAX_AGE_NANOS) }
                        continuation.resume(fresh)
                    }
                }
            } catch (error: SecurityException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(null)
            } catch (_: android.os.OperationCanceledException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    private fun isUsableLocation(location: Location, maxAgeNanos: Long): Boolean =
        location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0 &&
            isRecentLocationFix(location.elapsedRealtimeNanos, SystemClock.elapsedRealtimeNanos(), maxAgeNanos)

    private fun openDialer() {
        launchExternal(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")), "이 기기에서 전화 앱을 열 수 없어요.")
    }

    private fun shareLocation(point: RoutePoint, approximate: Boolean) {
        val digits = if (approximate) 3 else 5
        val lat = String.format(Locale.US, "%.${digits}f", point.latitude)
        val lon = String.format(Locale.US, "%.${digits}f", point.longitude)
        val label = if (approximate) "대략적인 현재 위치" else "현재 위치"
        val zoom = if (approximate) 13 else 17
        val mapUrl = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=$zoom/$lat/$lon"
        val content = getString(R.string.share_location_message, getString(R.string.app_name), label, mapUrl)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, content)
        }
        launchExternal(Intent.createChooser(intent, "내 위치 공유"), "이 기기에서 공유 화면을 열 수 없어요.")
    }

    private fun openLink(url: String) {
        launchExternal(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "이 링크를 열 수 없어요.")
    }

    private fun Activity.launchExternal(intent: Intent, onFailure: String) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            model.message = onFailure
        }
    }

    private fun hasLocationPermission() = hasFineLocation() ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    private fun hasFineLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    private companion object {
        var introShownInProcess = false
    }
}
