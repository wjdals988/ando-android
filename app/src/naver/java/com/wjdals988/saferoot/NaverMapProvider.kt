package com.wjdals988.saferoot

import android.content.Context
import android.os.Bundle

internal fun createNaverSurface(
    context: Context,
    clientId: String,
    savedState: Bundle?,
    restoredRequest: Long?,
    onProviderUnavailable: () -> Unit,
): MapSurface {
    val view = createNaverMapView(context, clientId)
    view.onCreate(savedState)
    return NaverSafetyMap(view, savedState != null, restoredRequest, onProviderUnavailable)
}
