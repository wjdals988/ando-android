package com.wjdals988.saferoot

import android.os.Bundle
import android.view.View
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.routing.RouteOptions
import com.wjdals988.saferoot.routing.RoutePoint

internal enum class BasemapState { LOADING, ONLINE, UNAVAILABLE }

internal interface MapSurface {
    val view: View
    val attribution: String?
    val basemapState: BasemapState
    val appliedCameraRequest: Long?
    var onViewport: (Viewport) -> Unit
    var onTap: (RoutePoint, String?) -> Unit
    var onBasemapState: (BasemapState) -> Unit
    var onManualMove: () -> Unit

    fun render(
        facilities: List<Facility>,
        routes: RouteOptions?,
        alternative: Boolean,
        start: RoutePoint?,
        end: RoutePoint?,
        position: RoutePoint?,
        selection: RoutePoint?,
        request: CameraRequest?,
    )

    fun zoomBy(amount: Double)
    fun retryStyle()
    fun setNightMode(night: Boolean)
    fun onStart()
    fun onResume()
    fun onPause()
    fun onStop()
    fun onLowMemory()
    fun onSaveInstanceState(outState: Bundle)
    fun destroy()
}
