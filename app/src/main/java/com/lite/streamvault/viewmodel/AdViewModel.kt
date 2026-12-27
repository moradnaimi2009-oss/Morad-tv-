package com.lite.streamvault.viewmodel

import androidx.lifecycle.ViewModel
import com.lite.streamvault.ads.AdManager
import com.lite.streamvault.domain.model.AdNetwork
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel
class AdViewModel @Inject constructor(adManager: AdManager) : ViewModel() {
    val networks: StateFlow<List<AdNetwork>> = adManager.networks
}
