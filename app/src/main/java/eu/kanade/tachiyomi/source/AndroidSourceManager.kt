package eu.kanade.tachiyomi.source

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.online.HttpSource
import exh.source.BlacklistedSources
import exh.source.DelegatedHttpSource
import exh.source.EnhancedHttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.localanime.LocalAnimeSource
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

    // ANZ -->
    private val sourcePreferences: SourcePreferences by injectLazy()
    // ANZ <--

    private val scope = CoroutineScope(Job() + Dispatchers.IO)

    private val sourcesMapFlow = MutableStateFlow(ConcurrentHashMap<Long, Source>())

    private val stubSourcesMap = ConcurrentHashMap<Long, StubSource>()

    override val catalogueSources: Flow<List<CatalogueSource>> = combine(
        sourcesMapFlow,
        isInitialized,
    ) { sources, initialized ->
        sources to initialized
    }
        .filter { it.second }
        .map { it.first.values.filterIsInstance<CatalogueSource>() }

    init {
        scope.launch {
            combine(
                extensionManager.installedExtensionsFlow,
                extensionManager.isInitialized,
            ) { extensions, isExtensionManagerInitialized ->
                extensions to isExtensionManagerInitialized
            }.collectLatest { (extensions, isExtensionManagerInitialized) ->
                if (!isExtensionManagerInitialized) return@collectLatest

                val mutableMap = ConcurrentHashMap<Long, Source>(
                    mapOf(
                        LocalAnimeSource.ID to LocalAnimeSource(
                            context,
                            Injekt.get(),
                            Injekt.get(),
                            Injekt.get(),
                            // ANZ -->
                            sourcePreferences.allowLocalSourceHiddenFolders()::get,
                            // ANZ <--
                        ),
                    ),
                )
                extensions.forEach { extension: eu.kanade.tachiyomi.extension.model.Extension.Installed ->
                    extension.sources.forEach {
                        mutableMap[it.id] = it
                        registerStubSource(StubSource.from(it))
                    }
                }
                sourcesMapFlow.value = mutableMap
                // ANZ -->
                if (!_isInitialized.value) { // ANZ
                    val initialStubs = try {
                        sourceRepository.subscribeAll().first()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    initialStubs.forEach { stubSourcesMap[it.id] = it }
                }
                // ANZ <--
                _isInitialized.value = true
            }
        }

        scope.launch {
            sourceRepository.subscribeAll()
                .collectLatest { sources ->
                    // ANZ -->
                    sources.forEach {
                        // ANZ
                        stubSourcesMap[it.id] = it
                    }
                    // ANZ <--
                }
        }
    }

    override fun get(sourceKey: Long): Source? {
        return sourcesMapFlow.value[sourceKey]
    }

    override fun getOrStub(sourceKey: Long): Source {
        return sourcesMapFlow.value[sourceKey] ?: stubSourcesMap.getOrPut(sourceKey) {
            // Return empty stub immediately to avoid UI thread lag
            scope.launch {
                // ANZ -->
                stubSourcesMap[sourceKey] = createStubSource(sourceKey)
                // ANZ <--
            }
            StubSource(id = sourceKey, lang = "", name = "")
        }
    }

    override fun getOnlineSources(): List<HttpSource> {
        return sourcesMapFlow.value.values.filterIsInstance<HttpSource>()
    }

    override fun getCatalogueSources(): List<CatalogueSource> {
        return sourcesMapFlow.value.values.filterIsInstance<CatalogueSource>()
    }

    override fun getStubSources(): List<StubSource> {
        val onlineSourceIds = getOnlineSources().map { it.id }
        return stubSourcesMap.values.filterNot { it.id in onlineSourceIds }
    }

    // SY -->
    override fun getVisibleOnlineSources(): List<HttpSource> {
        return sourcesMapFlow.value.values
            .filterIsInstance<HttpSource>()
            .filter {
                it.id !in BlacklistedSources.HIDDEN_SOURCES
            }
    }

    override fun getVisibleCatalogueSources(): List<CatalogueSource> {
        return sourcesMapFlow.value.values
            .filterIsInstance<CatalogueSource>()
            .filter {
                it.id !in BlacklistedSources.HIDDEN_SOURCES
            }
    }

    fun getDelegatedCatalogueSources(): List<DelegatedHttpSource> {
        return sourcesMapFlow.value.values
            .filterIsInstance<EnhancedHttpSource>()
            .mapNotNull { enhancedHttpSource ->
                enhancedHttpSource.enhancedSource as? DelegatedHttpSource
            }
    }
    // SY <--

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
