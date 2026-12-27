package com.lazydevs.agate.ui.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lazydevs.agate.apps.ConfigPage
import com.lazydevs.agate.apps.LockerRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One app's settings page: fetch its URL, show it, hand the result back when it closes itself. */
class ConfigViewModel(
    private val appId: String,
    private val repository: LockerRepository,
    title: String = "",
) : ViewModel() {

    private val _state = MutableStateFlow<ConfigState>(ConfigState.Loading)
    val state: StateFlow<ConfigState> = _state.asStateFlow()

    /** The page's `Pebble` API; the web view attaches to it when it is built. */
    val bridge = ConfigPageBridge(viewModelScope)

    init {
        viewModelScope.launch {
            _state.value = when (val page = repository.configurationPage(appId)) {
                is ConfigPage.Url -> ConfigState.Page(page.url)
                is ConfigPage.Unavailable -> ConfigState.Unavailable(page.reason)
            }
        }
        viewModelScope.launch {
            repository.configScripts(appId, title).collectLatest { scripts ->
                bridge.scripts.keys.forEach(bridge::forget)
                bridge.scripts = scripts
                coroutineScope {
                    launch {
                        scripts.map { (id, script) -> script.pushes.map { id to it } }.merge()
                            .collect { (id, json) -> bridge.push(id, json) }
                    }
                    scripts.forEach { (id, script) ->
                        script.open()
                        bridge.ready(id)
                    }
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { scripts.values.forEach { it.close() } }
                    }
                }
            }
        }
    }

    /** The page navigated to pebblejs://close#data: deliver the data (if any) and finish. */
    fun pageClosed(data: String) {
        viewModelScope.launch {
            if (data.isNotBlank()) repository.configurationClosed(appId, data)
            _state.value = ConfigState.Done
        }
    }
}
