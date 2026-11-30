// Robolectric shadows must use the framework's own method names (__constructor__ and the like).
@file:Suppress("ktlint:standard:function-naming")

package com.js8call.example.testing

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.OnMapReadyCallback
import org.maplibre.android.offline.OfflineManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowViewGroup

/**
 * MapLibre draws with a native library, which can't load on the JVM. These stand-ins let the Map
 * and Propagation screens open under Robolectric: the map view is an empty frame that never
 * becomes ready, so everything around it (cards, lists, chips, controls) can be tested, and the
 * map's own drawing is left to device testing. Used with
 * `@Config(instrumentedPackages = ["org.maplibre.android"], shadows = [...])`.
 */
@Implements(MapLibre::class)
class ShadowMapLibre {
    companion object {
        @JvmStatic @Implementation
        fun getInstance(@Suppress("UNUSED_PARAMETER") context: Context): MapLibre? = null
    }
}

@Implements(MapView::class)
class ShadowMapView : ShadowViewGroup() {
    @Implementation fun __constructor__(
        @Suppress(
            "UNUSED_PARAMETER"
        ) context: Context,
        @Suppress("UNUSED_PARAMETER") attrs: AttributeSet?
    ) = Unit

    @Implementation fun onCreate(@Suppress("UNUSED_PARAMETER") savedInstanceState: Bundle?) = Unit

    @Implementation fun onStart() = Unit

    @Implementation fun onResume() = Unit

    @Implementation fun onPause() = Unit

    @Implementation fun onStop() = Unit

    @Implementation fun onDestroy() = Unit

    @Implementation fun onLowMemory() = Unit

    @Implementation fun onSaveInstanceState(@Suppress("UNUSED_PARAMETER") outState: Bundle) = Unit

    @Implementation fun getMapAsync(@Suppress("UNUSED_PARAMETER") callback: OnMapReadyCallback) = Unit
}

/** The offline tile cache: nothing to cache when no map is drawn. */
@Implements(OfflineManager::class)
class ShadowOfflineManager {
    @Implementation fun __constructor__(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    @Implementation fun setMaximumAmbientCacheSize(
        @Suppress("UNUSED_PARAMETER") size: Long,
        @Suppress("UNUSED_PARAMETER") callback: OfflineManager.FileSourceCallback?
    ) = Unit
}
