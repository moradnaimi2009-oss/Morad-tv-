package com.lite.streamvault.ads

import android.app.Activity
import android.widget.Toast
import android.view.ViewGroup
import com.lite.streamvault.data.repository.StreamVaultRepository
import com.lite.streamvault.domain.model.AdCampaign
import com.lite.streamvault.util.DeviceIdProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AdManager @Inject constructor(
    private val repository: StreamVaultRepository,
    private val deviceIdProvider: DeviceIdProvider
) {

    // Lives as long as the process, so leaving the splash screen can't cancel ad setup.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var currentActivity: Activity? = null
    private var config: AdConfig? = null

    @Volatile private var platform: AdPlatform = NoOpAdPlatform()
    @Volatile private var initialized = false
    @Volatile private var showAds = true

    // Set once from the referral status at app start (100 successful referrals).
    // Wins over everything else below — a remote "showAds=true" flag or a live
    // campaign must never re-enable ads for a user who already earned removal.
    @Volatile private var adsRemovedLifetime = false

    // Minimum gap between two forced interstitials. Showing them back-to-back earns
    // a little extra short-term revenue but drives churn/uninstalls, which costs far
    // more long-term revenue than it gains — this keeps interstitials monetizing
    // without stacking on top of each other.
    private val minIntervalBetweenInterstitialsMs = 45_000L
    @Volatile private var lastInterstitialShownAt = 0L

    private val _activeCampaign = MutableStateFlow<AdCampaign?>(null)
    val activeCampaign: StateFlow<AdCampaign?> = _activeCampaign

    fun setAdsRemovedLifetime(removed: Boolean) {
        adsRemovedLifetime = removed
        if (removed) {
            platform = NoOpAdPlatform()
            _activeCampaign.value = null
        }
    }

    // TEMP DEBUG: on-screen status so ad problems can be diagnosed without logcat.
    private fun debugToast(activity: Activity, msg: String) {
        activity.runOnUiThread { Toast.makeText(activity, msg, Toast.LENGTH_LONG).show() }
    }

    // Called from MainActivity.onCreate: covers first launch, reopening after exit,
    // and Android recreating the activity (where the splash screen never runs again).
    fun attach(activity: Activity) {
        currentActivity = activity
        if (config != null) startPlatform() else refresh()
    }

    // Only the activity that is currently attached may tear the ads down.
    fun detach(activity: Activity) {
        if (currentActivity !== activity) return
        platform.destroy()
        platform = NoOpAdPlatform()
        currentActivity = null
        initialized = false
    }

    private fun refresh() {
        if (loadJob?.isActive == true) return
        loadJob = scope.launch {
            val settings = repository.getSettings()
            setAdsRemovedLifetime(
                repository.getReferralStatus(deviceIdProvider.deviceId).adsRemovedLifetime
            )
            showAds = settings.showAds && !settings.maintenanceMode
            if (adsRemovedLifetime || !showAds) return@launch

            val chosen = pickBestActive(repository.getAds())
            if (chosen == null) {
                // Empty list or a failed request: onAppResumed() tries again.
                currentActivity?.let { debugToast(it, "ADS: no active campaign") }
                return@launch
            }
            config = AdConfig(
                network = chosen.network,
                appId = chosen.appId,
                bannerId = chosen.bannerId,
                interstitialId = chosen.interstitialId,
                rewardedId = chosen.rewardedId
            )
            startPlatform()
            _activeCampaign.value = chosen
        }
    }

    private fun startPlatform() {
        val activity = currentActivity ?: return
        val config = config ?: return
        if (adsRemovedLifetime || !showAds) return
        platform.destroy()
        platform = when (config.network.lowercase()) {
            AdConfig.ADMOB -> AdMobPlatform(config)
            AdConfig.APPLOVIN -> AppLovinPlatform(config)
            AdConfig.STARTAPP -> StartAppPlatform(config)
            AdConfig.UNITY -> UnityPlatform(config)
            else -> NoOpAdPlatform()
        }
        debugToast(activity, "ADS: network=${config.network} appId=${config.appId}")
        platform.initialize(activity)
        platform.loadInterstitial()
        platform.loadRewarded()
        initialized = true
    }

    fun showInterstitial(activity: Activity, onClosed: () -> Unit) {
        if (adsRemovedLifetime || !showAds) { onClosed(); return }
        val now = System.currentTimeMillis()
        if (now - lastInterstitialShownAt < minIntervalBetweenInterstitialsMs) {
            onClosed()
            return
        }
        // No ad ready: don't burn the 45s cooldown, just request one for next time.
        if (!platform.isInterstitialReady()) {
            platform.loadInterstitial()
            onClosed()
            return
        }
        lastInterstitialShownAt = now
        platform.showInterstitial(activity, onClosed)
    }

    fun loadBanner(container: ViewGroup) {
        if (adsRemovedLifetime || !showAds) return
        platform.loadBanner(container)
    }

    // Purely opt-in: only ever triggered by the user tapping something like "شاهد
    // إعلان لدعم التطبيق". Never called automatically, so it adds ad revenue without
    // adding a single unwanted interruption.
    fun isRewardedAvailable(): Boolean = !adsRemovedLifetime && showAds && platform.isRewardedReady()

    fun showRewarded(activity: Activity, onReward: () -> Unit, onClosed: () -> Unit) {
        if (adsRemovedLifetime || !showAds) { onClosed(); return }
        platform.showRewarded(activity, onReward, onClosed)
    }

    fun isInitialized(): Boolean = initialized

    // Called every time the app comes back to the foreground (see MainActivity).
    // If the interstitial/rewarded ad failed to (re)load while the app was in the
    // background — a dropped network call has no automatic retry — this makes sure
    // we try again now, instead of leaving the app with "no ad ready" forever.
    fun onAppResumed() {
        if (adsRemovedLifetime) return
        if (config == null) { refresh(); return }
        if (!showAds) return
        if (!platform.isInterstitialReady()) platform.loadInterstitial()
        if (!platform.isRewardedReady()) platform.loadRewarded()
    }

    // Lower "priority" number wins — lets you control which network shows first
    // straight from the ad_campaigns table without a new app release.
    private fun pickBestActive(campaigns: List<AdCampaign>): AdCampaign? =
        campaigns.filter { it.isActive }.minByOrNull { it.priority }
}
