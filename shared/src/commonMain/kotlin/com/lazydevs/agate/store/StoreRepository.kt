package com.lazydevs.agate.store

import com.lazydevs.agate.apps.InstallResult
import com.lazydevs.agate.apps.LockerAppKind
import com.lazydevs.agate.apps.PermissionAsk
import kotlinx.coroutines.flow.Flow

/** Browsing and installing from public app store feeds, free of Android and library types. */
interface StoreRepository {
    val sources: List<StoreSource>
    val source: Flow<StoreSource>
    fun selectSource(id: String)

    suspend fun home(kind: LockerAppKind): StoreHome
    suspend fun page(url: String): StorePage
    suspend fun search(query: String, kind: LockerAppKind?): List<StoreApp>
    suspend fun app(id: String): StoreApp?
    /** The store's entry for an installed app, tried across sources; null when no feed knows it. */
    suspend fun appByUuid(uuid: String): StoreApp?
    /** Platform codename of the paired watch (e.g. "gabbro"), or null when none is known. */
    suspend fun watchPlatform(): String?
    /** Downloads the app's .pbw and hands it to the locker, keeping any permission decisions already made. */
    suspend fun install(app: StoreApp): InstallResult

    /**
     * As [install], first asking [review] about the permissions the app declares (skipped when it
     * declares none). [review] returns the answers, or null to cancel, which returns null.
     */
    suspend fun install(app: StoreApp, review: suspend (List<PermissionAsk>) -> Map<String, Boolean>?): InstallResult?
}
