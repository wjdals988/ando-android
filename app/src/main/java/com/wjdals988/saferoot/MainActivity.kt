package com.wjdals988.saferoot

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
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
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.wjdals988.saferoot.routing.RoutePoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    private lateinit var mapView: MapView
    private var pendingLocation: LocationAction? = null
    private var locationJob: Job? = null
    private lateinit var safetyMap: SafetyMap

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pendingLocation ?: return@registerForActivityResult
        pendingLocation = null
        if (hasLocationPermission()) locate(action) else {
            model.message = "위치 권한을 허용하면 내 위치를 사용할 수 있어요. 경로는 지도에서 출발지를 골라도 됩니다."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        pendingLocation = savedInstanceState?.getString("locationAction")?.let(LocationAction::valueOf)
        MapLibre.getInstance(this)
        mapView = MapView(this, MapLibreMapOptions.createFromAttributes(this).textureMode(true))
        mapView.onCreate(savedInstanceState)
        safetyMap = SafetyMap(
            mapView, restoreCamera = savedInstanceState != null,
            restoredRequest = savedInstanceState?.getLong("appliedMapCamera")?.takeUnless { it == 0L },
        )
        setContent {
            GilgyeotTheme {
                ExploreScreen(
                    model = model,
                    map = safetyMap,
                    locate = ::requestLocation,
                    dial = ::openDialer,
                    openLink = ::openLink,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        locationJob?.cancel()
        mapView.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        safetyMap.destroy()
        mapView.onDestroy()
        super.onDestroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
        outState.putString("locationAction", pendingLocation?.name)
        safetyMap.appliedCameraRequest?.let { outState.putLong("appliedMapCamera", it) }
    }

    private fun requestLocation(action: LocationAction) {
        if (model.locationBusy || pendingLocation != null) return
        if (hasLocationPermission()) locate(action) else {
            pendingLocation = action
            askPermission.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ))
        }
    }

    private fun locate(action: LocationAction) {
        locationJob = lifecycleScope.launch {
            model.locationBusy = true
            try {
                val location = withTimeoutOrNull(10_000) { currentLocation() }
                if (location == null) {
                    model.message = "현재 위치를 가져오지 못했어요. 위치 설정을 확인하거나 지도에서 위치를 골라 주세요."
                    return@launch
                }
                val point = RoutePoint(location.latitude, location.longitude)
                val approximate = !hasFineLocation() || (location.hasAccuracy() && location.accuracy > 100f)
                model.onLocation(point, action, approximate)
                if (action == LocationAction.SHARE) shareLocation(point, approximate)
            } catch (_: SecurityException) {
                model.message = "Android 설정에서 길곁의 위치 권한을 확인해 주세요."
            } finally {
                model.locationBusy = false
            }
        }
    }

    private suspend fun currentLocation(): Location? = coroutineScope {
        val manager = getSystemService(LocationManager::class.java)
        val enabled = manager.getProviders(true)
        val canUseGps = hasFineLocation() && LocationManager.GPS_PROVIDER in enabled
        val network = if (LocationManager.NETWORK_PROVIDER in enabled) async {
            withTimeoutOrNull(8_000) { providerLocation(manager, LocationManager.NETWORK_PROVIDER) }
        } else null
        val gps = if (canUseGps) {
            withTimeoutOrNull(if (network == null) 9_000 else 6_500) {
                providerLocation(manager, LocationManager.GPS_PROVIDER)
            }
        } else null
        val location = gps ?: network?.await()
        network?.cancel()
        location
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
        val content = "길곁에서 공유한 ${label}입니다.\nhttps://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=$zoom/$lat/$lon"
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
}
