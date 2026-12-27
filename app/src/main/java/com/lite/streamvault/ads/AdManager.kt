package com.lite.streamvault.ads

import android.app.Activity
import com.lite.streamvault.data.repository.StreamVaultRepository
import com.lite.streamvault.domain.model.AdNetwork
import com.lite.streamvault.util.DeviceIdProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

// Networks come from the ad_networks table (enabled only, lowest priority first).
// Every enabled network gets its own platform; the first one that is ready gets shown.
@Singleton
class AdManager @Inject constructor(
    private val repository: StreamVaultRepository,
    private val deviceIdProvider: DeviceIdProvider
) {
    // Lives as long as the process, so leaving a screen can't cancel ad setup.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var currentActivity: Activity? = null
    private var platforms: List<AdPlatform> = emptyList()

    private val _networks = MutableStateFlow<List<AdNetwork>>(emptyList())
    val networks: StateFlow<List<AdNetwork>> = _networks

    @Volatile private var showAds = true

    // Set from the referral status at app start (100 successful referrals). Wins over
    // everything else: a remote showAds flag must never re-enable ads for them.
    @Volatile private var adsRemovedLifetime = false

    // Minimum gap between two forced interstitials, to avoid stacking them.
    private val minIntervalBetweenInterstitialsMs = 45_000L
    @Volatile private var lastInterstitialShownAt = 0L

    fun setAdsRemovedLifetime(removed: Boolean) {
        adsRemovedLifetime = removed
        if (removed) {
            destroyPlatforms()
            _networks.value = emptyList()
        }
    }

    // Called from MainActivity.onCreate: first launch, reopening, and activity recreation.
    fun attach(activity: Activity) {
        currentActivity = activity
        if (_networks.value.isNotEmpty()) startPlatforms() else refresh()
    }

    // Only the activity currently attached may tear the ads down.
    fun detach(activity: Activity) {
        if (currentActivity !== activity) return
        destroyPlatforms()
        currentActivity = null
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
            // Empty list or a failed request: onAppResumed() tries again later.
            _networks.value = repository.getAdNetworks()
            startPlatforms()
        }
    }

    private fun startPlatforms() {
        val activity = currentActivity ?: return
        if (adsRemovedLifetime || !showAds) return
        destroyPlatforms()
        platforms = _networks.value.mapNotNull { net ->
            val cfg = AdConfig(
                network = net.network,
                appId = net.appId,
                bannerId = net.bannerId,
                interstitialId = net.interstitialId,
                rewardedId = net.rewardedId
            )
            when (net.network.lowercase()) {
                AdConfig.STARTAPP -> StartAppPlatform(cfg)
                AdConfig.UNITY -> UnityPlatform(cfg)
                else -> null
            }
        }
        platforms.forEach { p ->
            p.initialize(activity)
            p.loadInterstitial()
            p.loadRewarded()
        }
    }

    private fun destroyPlatforms() {
        platforms.forEach { it.destroy() }
        platforms = emptyList()
    }

    private fun readyInterstitial(): AdPlatform? = platforms.firstOrNull { it.isInterstitialReady() }
    private fun readyRewarded(): AdPlatform? = platforms.firstOrNull { it.isRewardedReady() }

    fun showInterstitial(activity: Activity, onClosed: () -> Unit) {
        if (adsRemovedLifetime || !showAds) { onClosed(); return }
        val now = System.currentTimeMillis()
        if (now - lastInterstitialShownAt < minIntervalBetweenInterstitialsMs) { onClosed(); return }
        val ready = readyInterstitial()
        if (ready == null) {
            platforms.forEach { it.loadInterstitial() }
            onClosed()
            return
        }
        lastInterstitialShownAt = now
        ready.showInterstitial(activity, onClosed)
    }

    // Before every channel, episode or movie: rewarded, else interstitial, else play.
    fun showBeforePlayback(activity: Activity, onDone: () -> Unit) {
        if (adsRemovedLifetime || !showAds) { onDone(); return }
        val rewarded = readyRewarded()
        val interstitial = readyInterstitial()
        when {
            rewarded != null -> rewarded.showRewarded(activity, onReward = {}, onClosed = onDone)
            interstitial != null -> {
                platforms.forEach { it.loadRewarded() }
                interstitial.showInterstitial(activity, onDone)
            }
            else -> {
                platforms.forEach { it.loadRewarded(); it.loadInterstitial() }
                onDone()
            }
        }
    }

    fun isRewardedAvailable(): Boolean = !adsRemovedLifetime && showAds && readyRewarded() != null

    fun showRewarded(activity: Activity, onReward: () -> Unit, onClosed: () -> Unit) {
        if (adsRemovedLifetime || !showAds) { onClosed(); return }
        val ready = readyRewarded()
        if (ready == null) {
            platforms.forEach { it.loadRewarded() }
            onClosed()
            return
        }
        ready.showRewarded(activity, onReward, onClosed)
    }

    fun isInitialized(): Boolean = platforms.isNotEmpty()

    // Called when the app returns to the foreground: retries anything that failed to load.
    fun onAppResumed() {
        if (adsRemovedLifetime) return
        if (platforms.isEmpty()) { refresh(); return }
        if (!showAds) return
        platforms.forEach { p ->
            if (!p.isInterstitialReady()) p.loadInterstitial()
            if (!p.isRewardedReady()) p.loadRewarded()
        }
    }
}
