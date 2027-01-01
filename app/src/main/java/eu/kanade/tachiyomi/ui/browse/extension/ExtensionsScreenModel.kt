package eu.kanade.tachiyomi.ui.browse.extension

import android.app.Application
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.interactor.GetExtensionsByType
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.components.SEARCH_DEBOUNCE_MILLIS
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap

class ExtensionsScreenModel(
    preferences: SourcePreferences = Injekt.get(),
    basePreferences: BasePreferences = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val getExtensions: GetExtensionsByType = Injekt.get(),
) : StateScreenModel<ExtensionsScreenModel.State>(State()) {

    private val currentDownloads = MutableStateFlow<Map<String, InstallStep>>(hashMapOf())

    // ANZ -->
    private val updateSemaphore = Semaphore(MAX_CONCURRENT_UPDATES)
    private val queuedUpdates = ConcurrentHashMap.newKeySet<String>()
    // ANZ <--

    init {
        val context = Injekt.get<Application>()
        val extensionMapper: (Map<String, InstallStep>) -> ((Extension) -> ExtensionUiModel.Item) = { map ->
            {
                val author = when (it) {
                    is Extension.Available -> it.author
                    is Extension.Installed -> it.author
                    is Extension.Untrusted -> it.author
                }
                ExtensionUiModel.Item(it, map[it.pkgName] ?: InstallStep.Idle, author)
            }
        }
        val queryFilter: (String) -> ((Extension) -> Boolean) = { query ->
            filter@{ extension ->
                if (query.isEmpty()) return@filter true
                query.split(",").any { _input ->
                    val input = _input.trim()
                    if (input.isEmpty()) return@any false
                    when (extension) {
                        is Extension.Available -> {
                            extension.sources.any {
                                it.name.contains(input, ignoreCase = true) ||
                                    it.baseUrl.contains(input, ignoreCase = true) ||
                                    it.id == input.toLongOrNull()
                            } ||
                                extension.name.contains(input, ignoreCase = true)
                        }
                        is Extension.Installed -> {
                            extension.sources.any {
                                it.name.contains(input, ignoreCase = true) ||
                                    it.id == input.toLongOrNull() ||
                                    if (it is HttpSource) {
                                        it.baseUrl.contains(
                                            input,
                                            ignoreCase = true,
                                        )
                                    } else {
                                        false
                                    }
                            } ||
                                extension.name.contains(input, ignoreCase = true)
                        }
                        is Extension.Untrusted -> extension.name.contains(
                            input,
                            ignoreCase = true,
                        )
                    }
                }
            }
        }

        screenModelScope.launchIO {
            combine(
                state.map { it.searchQuery }.distinctUntilChanged().debounce(SEARCH_DEBOUNCE_MILLIS),
                state.map { it.nsfwOnly }.distinctUntilChanged(),
                currentDownloads,
                getExtensions.subscribe(),
            ) { query: String?, nsfwOnly: Boolean, downloads: Map<String, InstallStep>, extensions: eu.kanade.domain.extension.model.Extensions ->
                val (_updates, _installed, _available, _untrusted) = extensions
                val searchQuery = query ?: ""

                val itemsGroups = mutableMapOf<ExtensionUiModel.Header, ImmutableList<ExtensionUiModel.Item>>()

                val updates = _updates
                    .filter { !nsfwOnly || it.isNsfw }
                    .filter(queryFilter(searchQuery))
                    .map(
                        extensionMapper(downloads),
                    )
                    .toImmutableList()
                if (updates.isNotEmpty()) {
                    itemsGroups[ExtensionUiModel.Header.Resource(MR.strings.ext_updates_pending)] = updates
                }

                val installed = _installed
                    .filter { !nsfwOnly || it.isNsfw }
                    .filter(queryFilter(searchQuery))
                    .map(
                        extensionMapper(downloads),
                    )
                val untrusted = _untrusted
                    .filter { !nsfwOnly || it.isNsfw }
                    .filter(queryFilter(searchQuery))
                    .map(
                        extensionMapper(downloads),
                    )
                if (installed.isNotEmpty() || untrusted.isNotEmpty()) {
                    itemsGroups[ExtensionUiModel.Header.Resource(MR.strings.ext_installed)] = (installed + untrusted).toImmutableList()
                }

                val languagesWithExtensions = _available
                    .filter { !nsfwOnly || it.isNsfw }
                    .filter(queryFilter(searchQuery))
                    .groupBy { it.lang }
                    .toSortedMap(LocaleHelper.comparator)
                    .map { (lang, exts) ->
                        ExtensionUiModel.Header.Text(
                            LocaleHelper.getSourceDisplayName(lang, context),
                        ) to exts.map(extensionMapper(downloads)).toImmutableList()
                    }

                if (languagesWithExtensions.isNotEmpty()) {
                    itemsGroups.putAll(languagesWithExtensions)
                }

                itemsGroups.toImmutableMap()
            }
                .collectLatest {
                    mutableState.update { state ->
                        state.copy(
                            isLoading = false,
                            items = it,
                        )
                    }
                }
        }
        // ANZ -->
        screenModelScope.launchIO { findAvailableExtensions(isManual = false) } // ANZ
        // ANZ <--

        preferences.animeExtensionUpdatesCount().changes()
            .onEach { mutableState.update { state -> state.copy(updates = it) } }
            .launchIn(screenModelScope)

        basePreferences.extensionInstaller().changes()
            .onEach { mutableState.update { state -> state.copy(installer = it) } }
            .launchIn(screenModelScope)
    }

    fun search(query: String?) {
        mutableState.update {
            it.copy(searchQuery = query)
        }
    }

    fun toggleNsfwOnly() {
        mutableState.update { it.copy(nsfwOnly = !it.nsfwOnly) }
    }

    fun updateAllExtensions() {
        screenModelScope.launchIO {
            // ANZ -->
            val activeDownloads = currentDownloads.value
            val updates = state.value.items.values.flatten()
                .map { it.extension }
                .filterIsInstance<Extension.Installed>()
                .filter { it.hasUpdate }
                .distinctBy { it.pkgName }
                .filter { activeDownloads[it.pkgName]?.isCompleted() != false }
            if (updates.isEmpty()) return@launchIO

            supervisorScope {
                updates.forEach { extension ->
                    launch { updateExtensionWithPermit(extension) }
                }
            }
            // ANZ <--
        }
    }

    // ANZ -->
    private suspend fun updateExtensionWithPermit(extension: Extension.Installed) {
        if (!queuedUpdates.add(extension.pkgName)) return
        try {
            updateSemaphore.withPermit {
                if (currentDownloads.value[extension.pkgName]?.isCompleted() == false) {
                    return@withPermit
                }
                extensionManager.updateExtension(extension).collectToInstallUpdate(extension)
            }
        } finally {
            queuedUpdates.remove(extension.pkgName)
        }
    }
    // ANZ <--

    fun installExtension(extension: Extension.Available) {
        screenModelScope.launchIO {
            extensionManager.installExtension(extension).collectToInstallUpdate(extension)
        }
    }

    fun updateExtension(extension: Extension.Installed) {
        screenModelScope.launchIO {
            extensionManager.updateExtension(extension).collectToInstallUpdate(extension)
        }
    }

    fun cancelInstallUpdateExtension(extension: Extension) {
        extensionManager.cancelInstallUpdateExtension(extension)
    }

    private fun addDownloadState(extension: Extension, installStep: InstallStep) {
        currentDownloads.update { it + Pair(extension.pkgName, installStep) }
    }

    private fun removeDownloadState(extension: Extension) {
        currentDownloads.update { it - extension.pkgName }
    }

    // ANZ -->
    private suspend fun Flow<InstallStep>.collectToInstallUpdate(extension: Extension) {
        var lastStep: InstallStep? = null
        this
            .transformWhile { installStep ->
                emit(installStep)
                !installStep.isCompleted()
            }
            .onEach { installStep ->
                lastStep = installStep
                addDownloadState(extension, installStep)
            }
            .onCompletion {
                if (lastStep != InstallStep.Error) {
                    removeDownloadState(extension)
                }
            }
            .collect()
    }
    // ANZ <--

    fun uninstallExtension(extension: Extension) {
        extensionManager.uninstallExtension(extension)
    }

    // ANZ -->
    fun findAvailableExtensions(isManual: Boolean = false) { // ANZ
        screenModelScope.launchIO {
            if (isManual) {
                mutableState.update { it.copy(isRefreshing = true) }
            }
            try {
                extensionManager.findAvailableExtensions(forceNetwork = isManual)
            } finally {
                if (isManual) {
                    mutableState.update { it.copy(isRefreshing = false) }
                }
            }
        }
    }
    // ANZ <--

    fun trustExtension(extension: Extension.Untrusted) {
        screenModelScope.launch {
            extensionManager.trust(extension)
        }
    }

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val items: ItemGroups = persistentMapOf(),
        val updates: Int = 0,
        val installer: BasePreferences.ExtensionInstaller? = null,
        val searchQuery: String? = null,
        val nsfwOnly: Boolean = false,
    ) {
        val isEmpty = items.isEmpty()
    }

    // ANZ -->
    private companion object {
        const val MAX_CONCURRENT_UPDATES = 4
    }
    // ANZ <--
}

typealias ItemGroups = ImmutableMap<ExtensionUiModel.Header, ImmutableList<ExtensionUiModel.Item>>

@androidx.compose.runtime.Immutable
object ExtensionUiModel {
    @androidx.compose.runtime.Immutable
    sealed interface Header {
        data class Resource(val textRes: StringResource) : Header
        data class Text(val text: String) : Header
    }

    @androidx.compose.runtime.Immutable
    data class Item(
        val extension: Extension,
        val installStep: InstallStep,
        val repoName: String? = null,
    )
}
