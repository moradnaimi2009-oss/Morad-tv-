package com.lite.streamvault.ads

import android.app.Activity
import android.view.ViewGroup
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lite.streamvault.ads.AdDiag
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.StartAppSDK
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import com.startapp.sdk.adsbase.adlisteners.VideoListener

// StartApp/Start.io only uses ONE App ID for the whole SDK (not separate
// banner/interstitial unit IDs like AdMob) — the ad format is chosen in code,
// not by a separate ID. We pass the App ID through AdConfig.appId.
class StartAppPlatform(private val config: AdConfig) : AdPlatform {

    private var activityRef: Activity? = null
    private var interstitialAd: StartAppAd? = null
    @Volatile private var interstitialReady = false

    private var rewardedAd: StartAppAd? = null
    @Volatile private var rewardedReady = false
    private val handler = Handler(Looper.getMainLooper())
    private var rewardedRetries = 0

    override fun loadRewarded() {
        val activity = activityRef ?: return
        val ad = StartAppAd(activity)
        ad.loadAd(StartAppAd.AdMode.REWARDED_VIDEO, object : AdEventListener {
            override fun onReceiveAd(loadedAd: Ad) {
                rewardedAd = ad
                AdDiag.set("rewarded", "LOADED")
                rewardedReady = true
                rewardedRetries = 0
            }

            override fun onFailedToReceiveAd(failedAd: Ad?) {
                rewardedReady = false
                Log.d("Ads", "StartApp rewarded FAILED: ${failedAd?.errorMessage}")
                AdDiag.set("rewarded", "FAILED ${failedAd?.errorMessage}")
                // A few spaced retries, then wait for the next resume or playback.
                if (rewardedRetries++ < 3) handler.postDelayed({ loadRewarded() }, 30_000L)
            }
        })
    }

    override fun isRewardedReady(): Boolean = rewardedReady

    override fun showRewarded(activity: Activity, onReward: () -> Unit, onClosed: () -> Unit) {
        val ad = rewardedAd
        if (ad == null || !rewardedReady) {
            onClosed()
            return
        }
        rewardedReady = false
        ad.setVideoListener(VideoListener { onReward() })
        ad.showAd(object : AdDisplayListener {
            override fun adHidden(hiddenAd: Ad?) {
                loadRewarded()
                onClosed()
            }
            override fun adDisplayed(displayedAd: Ad?) {}
            override fun adClicked(clickedAd: Ad?) {}
            override fun adNotDisplayed(notDisplayedAd: Ad?) {
                loadRewarded()
                onClosed()
            }
        })
    }

    override fun initialize(activity: Activity) {
        activityRef = activity
        val appId = config.appId?.takeIf { it.isNotBlank() }
        if (appId != null) {
            StartAppSDK.init(activity, appId, true)
            AdDiag.set("SDK", "init called")
        }
    }

    override fun loadInterstitial() {
        val activity = activityRef ?: return
        val ad = StartAppAd(activity)
        ad.loadAd(object : AdEventListener {
            override fun onReceiveAd(loadedAd: Ad) {
                interstitialAd = ad
                interstitialReady = true
                AdDiag.set("interstitial", "LOADED")
                Log.d("Ads", "StartApp interstitial: LOADED")
            }

            override fun onFailedToReceiveAd(failedAd: Ad?) {
                interstitialReady = false
                Log.d("Ads", "StartApp interstitial FAILED: ${failedAd?.errorMessage}")
                AdDiag.set("interstitial", "FAILED ${failedAd?.errorMessage}")
            }
        })
    }

    override fun showInterstitial(activity: Activity, onClosed: () -> Unit) {
        val ad = interstitialAd
        if (ad == null || !interstitialReady) {
            onClosed()
            return
        }
        interstitialReady = false
        ad.showAd(object : AdDisplayListener {
            override fun adHidden(hiddenAd: Ad?) {
                loadInterstitial() // preload the next one
                onClosed()
            }
            override fun adDisplayed(displayedAd: Ad?) {}
            override fun adClicked(clickedAd: Ad?) {}
            override fun adNotDisplayed(notDisplayedAd: Ad?) {
                loadInterstitial()
                onClosed()
            }
        })
    }

    override fun isInterstitialReady(): Boolean = interstitialReady

    override fun loadBanner(container: ViewGroup) {
        // Not wired into the Compose UI yet (the app's banner slot is AdMob-specific
        // for now) — interstitial is the priority since that's what was asked for.
    }

    override fun destroy() {
        activityRef = null
        interstitialAd = null
        interstitialReady = false
        handler.removeCallbacksAndMessages(null)
        rewardedAd = null
        rewardedReady = false
    }
}
