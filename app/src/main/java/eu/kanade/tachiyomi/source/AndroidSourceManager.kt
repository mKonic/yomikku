package eu.kanade.tachiyomi.source

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.ConcurrentHashMap

class AndroidSourceManager(
    private val context: Context,
    private val extensionManager: ExtensionManager,
    private val sourceRepository: StubSourceRepository,
) : SourceManager {

    private val _isInitialized = MutableStateFlow(false)
    override val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val downloadManager: DownloadManager by injectLazy()

    private val scope = CoroutineScope(Job() + Dispatchers.IO)

    private val sourcesMapFlow = MutableStateFlow(ConcurrentHashMap<Long, Source>())

    private val stubSourcesMap = ConcurrentHashMap<Long, StubSource>()

    override val sources: Flow<List<Source>> = sourcesMapFlow.map { it.values.toList() }

    private val sourcePreferences: SourcePreferences by injectLazy()

    init {
        scope.launch {
            extensionManager.installedExtensionsFlow
                .collectLatest { extensions ->
                    val mutableMap = ConcurrentHashMap<Long, Source>(
                        mapOf(
                            LocalSource.ID to LocalSource(
                                context,
                                Injekt.get(),
                                Injekt.get(),
                                sourcePreferences.allowLocalSourceHiddenFolders()::get,
                            ),
                        ),
                    )
                    extensions.forEach { extension ->
                        extension.sources.forEach {
                            mutableMap[it.id] = it
                            registerStubSource(StubSource.from(it))
                        }
                    }
                    sourcesMapFlow.value = mutableMap
                    _isInitialized.value = true
                }
        }

        scope.launch {
            sourceRepository.subscribeAll()
                .collectLatest { sources ->
                    sources.forEach {
                        stubSourcesMap[it.id] = it
                    }
                }
        }
    }

    // KMK -->
    /**
     * The source map is published only once the extensions have finished loading, so every
     * accessor waits for that here rather than leaving each caller to remember to check
     * [isInitialized] first and quietly get a stub when it forgets.
     */
    private suspend fun awaitInitialized() {
        if (!_isInitialized.value) {
            _isInitialized.first { it }
        }
    }
    // KMK <--

    override suspend fun get(sourceKey: Long): Source? {
        awaitInitialized()
        return sourcesMapFlow.value[sourceKey]
    }

    override suspend fun getOrStub(sourceKey: Long): Source {
        awaitInitialized()
        return peekOrStub(sourceKey)
    }

    // KMK -->
    override fun peek(sourceKey: Long): Source? {
        return sourcesMapFlow.value[sourceKey]
    }

    override fun peekVisibleSources(): List<Source> {
        return sourcesMapFlow.value.values.toList()
    }

    override fun peekVisibleOnlineSources(): List<HttpSource> {
        return sourcesMapFlow.value.values
            .filterIsInstance<HttpSource>()
    }

    override fun peekOrStub(sourceKey: Long): Source {
        return sourcesMapFlow.value[sourceKey] ?: stubSourcesMap.getOrPut(sourceKey) {
            runBlocking { createStubSource(sourceKey) }
        }
    }
    // KMK <--

    override suspend fun getAll(): List<Source> {
        awaitInitialized()
        return sourcesMapFlow.value.values.toList()
    }

    override suspend fun getOnlineSources(): List<HttpSource> {
        awaitInitialized()
        return sourcesMapFlow.value.values.filterIsInstance<HttpSource>()
    }

    override suspend fun getStubSources(): List<StubSource> {
        // Every loaded source, not only HttpSource: an extension can implement Source directly
        val loadedSourceIds = getAll().mapTo(HashSet()) { it.id }
        return stubSourcesMap.values.filterNot { it.id in loadedSourceIds }
    }

    // SY -->
    override suspend fun getVisibleOnlineSources(): List<HttpSource> {
        awaitInitialized()
        return sourcesMapFlow.value.values
            .filterIsInstance<HttpSource>()
    }

    override suspend fun getVisibleSources(): List<Source> {
        awaitInitialized()
        return sourcesMapFlow.value.values.toList()
    }

    private fun registerStubSource(source: StubSource) {
        scope.launch {
            val dbSource = sourceRepository.getStubSource(source.id)
            if (dbSource == source) return@launch
            sourceRepository.upsertStubSource(source.id, source.lang, source.name)
            if (dbSource != null) {
                downloadManager.renameSource(dbSource, source)
            }
        }
    }

    private suspend fun createStubSource(id: Long): StubSource {
        sourceRepository.getStubSource(id)?.let {
            return it
        }
        extensionManager.getSourceData(id)?.let {
            registerStubSource(it)
            return it
        }
        return StubSource(id = id, lang = "", name = "")
    }
}
