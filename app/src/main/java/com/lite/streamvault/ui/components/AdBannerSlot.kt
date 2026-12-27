package com.lite.streamvault.ui.components

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import com.lite.streamvault.ads.AdConfig
import com.lite.streamvault.viewmodel.AdViewModel

// Shows ONE banner: the first enabled network (by priority) that can show a banner.
@Composable
fun AdBannerSlot(activity: Activity, modifier: Modifier = Modifier) {
    val vm: AdViewModel = hiltViewModel()
    val networks by vm.networks.collectAsState()
    val chosen = networks.firstOrNull { n ->
        when (n.network.lowercase()) {
            AdConfig.STARTAPP -> true
            AdConfig.UNITY -> !n.bannerId.isNullOrBlank()
            else -> false
        }
    } ?: return
    when (chosen.network.lowercase()) {
        AdConfig.STARTAPP -> StartAppBannerView(activity = activity, modifier = modifier)
        AdConfig.UNITY -> UnityBannerAdView(
            activity = activity,
            placementId = chosen.bannerId.orEmpty(),
            modifier = modifier
        )
    }
}
