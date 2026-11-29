package com.wjdals988.saferoot

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.naver.maps.map.MapView

internal fun createNaverSurface(
    context: Context,
    clientId: String,
    savedState: Bundle?,
    restoredRequest: Long?,
    onProviderUnavailable: (NaverMapFailure) -> Unit,
): MapSurface? {
    var view: MapView? = null
    var surface: NaverSafetyMap? = null
    return try {
        val mapView = createNaverMapView(context, clientId).also { view = it }
        NaverSafetyMap(mapView, savedState != null, restoredRequest, onProviderUnavailable)
            .also { surface = it }
            .also { it.create(savedState) }
    } catch (failure: Throwable) {
        if (failure !is RuntimeException && failure !is LinkageError) throw failure
        runCatching {
            if (surface == null) view?.onDestroy() else surface?.destroy()
        }
        Handler(Looper.getMainLooper()).post { onProviderUnavailable(NaverMapFailure.SDK_INITIALIZATION) }
        null
    }
}
