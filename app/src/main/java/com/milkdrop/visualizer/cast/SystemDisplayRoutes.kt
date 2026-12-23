package com.milkdrop.visualizer.cast

import android.content.Context
import android.media.MediaRouter
import android.view.Display
import androidx.core.content.ContextCompat

/** Public platform routing API, including routes omitted by a vendor's AndroidX provider. */
internal class SystemDisplayRoutes(private val context: Context) {
    private val router = requireNotNull(ContextCompat.getSystemService(context, MediaRouter::class.java))
    private fun routes() = (0 until router.routeCount).map(router::getRouteAt)
    fun videoRoutes(): List<MediaRouter.RouteInfo> = routes().filter {
        it !== router.defaultRoute && it.isEnabled && it.supportedTypes and MediaRouter.ROUTE_TYPE_LIVE_VIDEO != 0
    }

    fun observe(callback: MediaRouter.Callback, active: Boolean) {
        stopObserving(callback)
        router.addCallback(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, callback, if (active)
            MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN else 0)
    }

    fun stopObserving(callback: MediaRouter.Callback) = router.removeCallback(callback)

    fun selectedPresentationDisplay(): Display? =
        router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO).presentationDisplay
            ?.takeIf { it.isValid && it.displayId != Display.DEFAULT_DISPLAY }

    fun select(route: MediaRouter.RouteInfo): Boolean = runCatching {
        router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, route)
        router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO) === route
    }.getOrDefault(false)

    fun unselect(route: MediaRouter.RouteInfo) {
        if (router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO) === route) {
            runCatching { router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, router.defaultRoute) }
        }
    }

    fun names(display: Display): List<String> {
        val matching = routes().filter { it !== router.defaultRoute &&
            it.presentationDisplay?.displayId == display.displayId }
        val selected = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO)
        val active = selected.takeIf { it !== router.defaultRoute &&
            it.supportedTypes and MediaRouter.ROUTE_TYPE_LIVE_VIDEO != 0 &&
            (it.presentationDisplay?.displayId?.let { id -> id == display.displayId } ?: true) }
        return (matching + listOfNotNull(active)).mapNotNull { it.getName(context)?.toString() }
    }

    // This label is localized by Android (for example Phone / Telefon).
    fun localNames(): List<String?> = listOf(router.defaultRoute.getName(context)?.toString())

    fun disconnect(display: Display) = runCatching {
        // Selecting the public default video route asks Android to disconnect an active WFD.
        // Some OEMs leave it on the default route; associate an already-connected route first.
        val selected = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO)
        if (selected === router.defaultRoute) {
            routes().firstOrNull { it !== router.defaultRoute && it.presentationDisplay?.displayId == display.displayId }
                ?.let { router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, it) }
        }
        router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, router.defaultRoute)
    }.isSuccess
}

internal object ReceiverNames {
    fun choose(candidates: List<String?>, fallback: String, localNames: List<String?> = emptyList()): String {
        val excluded = (localNames + listOf("Cast Receiver", "Wireless display", "Wi-Fi display", "Default",
            "Phone", "Telefon", "Tablet")).mapNotNull { it?.let(::normalize) }.toSet()
        return candidates.firstOrNull { candidate ->
            val text = candidate?.trim().orEmpty()
            text.isNotEmpty() && normalize(text) !in excluded
        }?.trim() ?: fallback
    }

    private fun normalize(text: String) = text.lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)
}
