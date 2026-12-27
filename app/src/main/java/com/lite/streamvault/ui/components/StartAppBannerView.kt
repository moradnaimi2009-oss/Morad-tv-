package com.lite.streamvault.ui.components

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.lite.streamvault.ads.AdDiag
import com.startapp.sdk.ads.banner.Banner
import com.startapp.sdk.ads.banner.BannerListener
import android.view.View

@Composable
fun StartAppBannerView(activity: Activity, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = {
            Banner(activity, object : BannerListener {
                override fun onReceiveAd(view: View?) { AdDiag.set("banner", "LOADED") }
                override fun onFailedToReceiveAd(view: View?) { AdDiag.set("banner", "FAILED") }
                override fun onImpression(view: View?) {}
                override fun onClick(view: View?) {}
            })
        }
    )
}
