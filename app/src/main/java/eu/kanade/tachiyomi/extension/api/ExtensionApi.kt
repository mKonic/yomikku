package eu.kanade.tachiyomi.extension.api

import android.content.Context
import eu.kanade.domain.extension.interactor.RefreshExtensionStores
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.LoadResult
import eu.kanade.tachiyomi.extension.model.findUpdate
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.domain.extension.model.YOMIKKU_STORE_URL
import mihon.domain.extension.model.FetchedExtensions
import mihon.domain.extension.repository.ExtensionStoreRepository
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.time.Instant
import kotlin.time.Duration.Companion.days

internal class ExtensionApi {

    private val repository: ExtensionStoreRepository by injectLazy()

    private val preferenceStore: PreferenceStore by injectLazy()
    private val refreshExtensionStores: RefreshExtensionStores by injectLazy()
    private val addExtensionStore: AddExtensionStore by injectLazy()
    private val extensionManager: ExtensionManager by injectLazy()

    // SY -->
    private val sourcePreferences: SourcePreferences by injectLazy()
    // SY <--

    private val lastExtCheck: Preference<Long> by lazy {
        preferenceStore.getLong(Preference.appStateKey("last_ext_check"), 0)
    }

    private val yomikkuStoreAdded: Preference<Boolean> by lazy {
        preferenceStore.getBoolean(Preference.appStateKey("yomikku_store_added"), false)
    }

    /**
     * Adds the yomikku store the first time extensions are looked up. Only once: a user who removes it keeps it
     * removed. A failed fetch, like being offline, leaves it to the next lookup.
     */
    private suspend fun addYomikkuStoreOnce() {
        if (yomikkuStoreAdded.get()) return
        addExtensionStore(YOMIKKU_STORE_URL).onSuccess { yomikkuStoreAdded.set(true) }
    }

    suspend fun findExtensions(): FetchedExtensions {
        // KMK -->
        val disabledRepos = sourcePreferences.disabledRepos().get()
        // KMK <--
        return withIOContext {
            addYomikkuStoreOnce()
            repository.fetchExtensions(
                // KMK -->
                disabledRepos,
                // KMK <--
            )
        }
    }

    suspend fun checkForUpdates(
        context: Context,
        fromAvailableExtensionList: Boolean = false,
    ): List<Extension.OnDevice>? {
        // Limit checks to once a day at most
        if (!fromAvailableExtensionList &&
            Instant.now().toEpochMilli() < lastExtCheck.get() + 1.days.inWholeMilliseconds
        ) {
            return null
        }

        val changedStores = refreshExtensionStores().toMutableList()

        val extensions = if (fromAvailableExtensionList) {
            extensionManager.availableExtensionsFlow.value
        } else {
            findExtensions()
                .also { lastExtCheck.set(Instant.now().toEpochMilli()) }
                .also { changedStores += it.changedStores }
                .extensions
        }
        extensionManager.warnAboutChangedStores(changedStores)

        val installedExtensions = ExtensionLoader.loadExtensions(context)
            .mapNotNull { result ->
                when (result) {
                    is LoadResult.Success -> result.extension
                    is LoadResult.Untrusted -> result.extension
                    is LoadResult.Failed -> result.extension
                    LoadResult.Error -> null
                }
            }

        val extensionsWithUpdate = installedExtensions.filter { it.findUpdate(extensions) != null }

        if (extensionsWithUpdate.isNotEmpty()) {
            ExtensionUpdateNotifier(context).promptUpdates(extensionsWithUpdate.map { it.name })
        }

        return extensionsWithUpdate
    }
}
