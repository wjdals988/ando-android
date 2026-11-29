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
import androidx.lifecycle.Lifecycle
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.wjdals988.saferoot.routing.RoutePoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    private var pendingLocation: LocationAction? = null
    private var locationJob: Job? = null
    private var showingIntro by mutableStateOf(false)
    private var usingNaver by mutableStateOf(false)
    private var naverFailure by mutableStateOf<NaverMapFailure?>(null)
    private val locationPreferences by lazy { getSharedPreferences("location_prompt", MODE_PRIVATE) }
    private val locationSettingsHint: String
        get() = getString(R.string.location_settings_hint, getString(R.string.app_name))

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pendingLocation ?: return@registerForActivityResult
        pendingLocation = null
        if (hasLocationPermission()) {
            locate(action)
        } else {
            if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.DENIED
            else model.message = "위치 권한을 허용하거나 지도에서 위치를 선택해 주세요."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        showingIntro = savedInstanceState == null && !introShownInProcess
        introShownInProcess = true
        pendingLocation = savedInstanceState?.getString("locationAction")?.let(LocationAction::valueOf)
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
        model.restoreViewport(model.viewport)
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
        if (!showingIntro || hasLocationPermission()) requestInitialLocation()
    }

    private fun finishIntro() {
        showingIntro = false
        window.decorView.postOnAnimation {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) requestInitialLocation()
        }
    }

    private fun requestInitialLocation() {
        if (pendingLocation != null || model.locationBusy) return
        when {
            model.initialLocation == InitialLocation.WAITING -> requestLocation(LocationAction.INITIAL)
            model.initialLocation == InitialLocation.DENIED && hasLocationPermission() ->
                locate(LocationAction.INITIAL)
        }
    }

    override fun onPause() {
        surface?.onPause()
        super.onPause()
    }

    override fun onStop() {
        showingIntro = false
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
        outState.putString("locationAction", pendingLocation?.name)
        outState.putBoolean("naverActive", usingNaver)
        outState.putInt("naverBuild", BuildConfig.VERSION_CODE)
        outState.putString("naverFailure", naverFailure?.name)
        surface?.appliedCameraRequest?.let { outState.putLong("appliedMapCamera", it) }
    }

    private fun requestLocation(action: LocationAction) {
        if (model.locationBusy || pendingLocation != null) return
        if (hasLocationPermission()) {
            locate(action)
            return
        }
        val prompted = locationPreferences.getBoolean("asked", false)
        if (action == LocationAction.INITIAL && prompted) {
            model.initialLocation = InitialLocation.DENIED
            return
        }
        if (action != LocationAction.INITIAL && prompted &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
        ) {
            launchExternal(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
                locationSettingsHint,
            )
            return
        }
        locationPreferences.edit().putBoolean("asked", true).apply()
        if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.PERMISSION
        pendingLocation = action
        askPermission.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
    }

    private fun locate(action: LocationAction) {
        model.locationBusy = true
        if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.FIXING
        locationJob = lifecycleScope.launch {
            try {
                val location = withTimeoutOrNull(9_500) {
                    currentLocation(quick = action == LocationAction.INITIAL || action == LocationAction.CENTER)
                }
                if (location == null) {
                    if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.UNAVAILABLE
                    else model.message = "현재 위치를 찾지 못했어요. 위치 설정을 확인하거나 지도에서 골라 주세요."
                    return@launch
                }
                val point = RoutePoint(location.latitude, location.longitude)
                val approximate = !hasFineLocation() || (location.hasAccuracy() && location.accuracy > 100f)
                model.onLocation(point, action, approximate)
                if (action == LocationAction.SHARE) shareLocation(point, approximate)
            } catch (_: SecurityException) {
                if (action == LocationAction.INITIAL) model.initialLocation = InitialLocation.DENIED
                else model.message = locationSettingsHint
            } finally {
                if (action == LocationAction.INITIAL && model.initialLocation == InitialLocation.FIXING) {
                    model.initialLocation = InitialLocation.WAITING
                }
                model.locationBusy = false
            }
        }
    }

    private suspend fun currentLocation(quick: Boolean): Location? {
        val manager = getSystemService(LocationManager::class.java)
        val enabled = manager.getProviders(true)
        val fusedProvider = if (android.os.Build.VERSION.SDK_INT >= 31) {
            LocationManager.FUSED_PROVIDER.takeIf { it in enabled }
        } else null
        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { hasFineLocation() && it in enabled },
            LocationManager.NETWORK_PROVIDER.takeIf { it in enabled },
            fusedProvider,
        )
        val cached = providers.mapNotNull { lastLocation(manager, it) }.minByOrNull {
            if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE
        }
        if (cached != null && (quick || !hasFineLocation() || cached.accuracy <= 100f)) return cached
        if (providers.isEmpty()) return cached
        if (quick || providers.size == 1) {
            return channelFlow {
                for (provider in providers) launch {
                    withTimeoutOrNull(8_500) { providerLocation(manager, provider) }?.let { send(it) }
                }
            }.firstOrNull() ?: cached
        }
        return coroutineScope {
            val network = providers.filter { it != LocationManager.GPS_PROVIDER }.map { provider ->
                async { withTimeoutOrNull(7_900) { providerLocation(manager, provider) } }
            }
            val gps = if (LocationManager.GPS_PROVIDER in providers) {
                withTimeoutOrNull(6_500) { providerLocation(manager, LocationManager.GPS_PROVIDER) }
            } else null
            val result = gps ?: network.awaitAll().filterNotNull().minByOrNull { it.accuracy } ?: cached
            network.forEach { it.cancel() }
            result
        }
    }

    private fun lastLocation(manager: LocationManager, provider: String): Location? = try {
        manager.getLastKnownLocation(provider)?.takeIf {
            SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..30_000_000_000L
        }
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
                        val fresh = result?.takeIf {
                            SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..60_000_000_000L
                        }
                        continuation.resume(fresh)
                    }
                }
            } catch (error: SecurityException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            } catch (_: android.os.OperationCanceledException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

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
