package com.lazydevs.agate.ui.store

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lazydevs.agate.apps.InstallResult
import com.lazydevs.agate.apps.LockerRepository
import com.lazydevs.agate.store.StoreApp
import com.lazydevs.agate.store.StoreRepository
import com.lazydevs.agate.apps.PermissionAsk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class InstallPhase { Idle, Installing, Installed, Failed }

data class StoreAppState(
    val app: StoreApp? = null,
    val loading: Boolean = true,
    val notFound: Boolean = false,
    /** False when the store says the paired watch's platform is not supported. */
    val compatible: Boolean = true,
    val phase: InstallPhase = InstallPhase.Idle,
    val message: String? = null,
    /** The app's permissions, waiting for the user's answers before it installs. */
    val review: List<PermissionAsk>? = null,
)

class StoreAppViewModel(
    private val repository: StoreRepository,
    locker: LockerRepository,
    private val appId: String,
) : ViewModel() {
    private val app = MutableStateFlow<StoreApp?>(null)
    private val loading = MutableStateFlow(true)
    private val compatible = MutableStateFlow(true)
    private val phase = MutableStateFlow(InstallPhase.Idle)
    private val message = MutableStateFlow<String?>(null)
    private val review = MutableStateFlow<List<PermissionAsk>?>(null)
    private var answer: CompletableDeferred<Map<String, Boolean>?>? = null

    val state: StateFlow<StoreAppState> = combine(app, loading, compatible, phase, message, locker.apps, review) { values ->
        @Suppress("UNCHECKED_CAST")
        val a = values[0] as StoreApp?
        val l = values[1] as Boolean
        val c = values[2] as Boolean
        val p = values[3] as InstallPhase
        val m = values[4] as String?
        val installedIds = (values[5] as List<com.lazydevs.agate.apps.LockerAppRow>).map { it.id.lowercase() }.toSet()
        val installed = a != null && a.uuid.lowercase() in installedIds
        val asks = values[6] as List<PermissionAsk>?
        StoreAppState(
            app = a, loading = l, notFound = !l && a == null, compatible = c,
            phase = if (installed && p != InstallPhase.Installing) InstallPhase.Installed else p, message = m,
            review = asks,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StoreAppState())

    init {
        viewModelScope.launch {
            try {
                val a = repository.app(appId)
                app.value = a
                val platform = repository.watchPlatform()
                compatible.value = a == null || platform == null || a.platforms.isEmpty() || platform in a.platforms
            } catch (e: Exception) {
                message.value = e.message
            } finally {
                loading.value = false
            }
        }
    }

    fun install() {
        val a = app.value ?: return
        if (phase.value == InstallPhase.Installing) return
        phase.value = InstallPhase.Installing
        viewModelScope.launch {
            val result = repository.install(a) { asks ->
                val pending = CompletableDeferred<Map<String, Boolean>?>().also { answer = it }
                review.value = asks
                pending.await()
            }
            when (result) {
                null -> phase.value = InstallPhase.Idle
                InstallResult.Installed -> phase.value = InstallPhase.Installed
                is InstallResult.Failed -> { phase.value = InstallPhase.Failed; message.value = result.reason }
            }
        }
    }

    /** The user answered the permission dialog; null cancels the install. */
    fun answerReview(granted: Map<String, Boolean>?) {
        review.value = null
        answer?.complete(granted)
        answer = null
    }

    fun messageShown() { message.value = null }
}
