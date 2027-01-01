package eu.kanade.presentation.more.settings.screen.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.WarningBanner
import eu.kanade.presentation.more.settings.screen.getCategoriesLabel
import eu.kanade.presentation.more.settings.widget.TriStateListDialog
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.LazyColumnWithAction
import tachiyomi.presentation.core.components.SectionCard
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CreateBackupScreen : Screen() {

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { CreateBackupScreenModel() }
        val state by model.state.collectAsState()

        // ANZ -->
        var showCategoriesDialog by rememberSaveable { mutableStateOf(false) }
        if (showCategoriesDialog && state.categories.isNotEmpty()) {
            val currentSelectedIds = state.selectedCategoryIds ?: state.categories.map { it.id }.toSet()
            TriStateListDialog(
                title = stringResource(AMR.strings.backup_select_categories),
                message = stringResource(AMR.strings.backup_select_categories_summary),
                items = state.categories,
                initialChecked = state.categories.filter { it.id in currentSelectedIds },
                initialInversed = emptyList(),
                itemLabel = { it.visualName },
                onDismissRequest = { showCategoriesDialog = false },
                onValueChanged = { newIncluded, _ ->
                    model.setSelectedCategories(newIncluded.map { it.id }.toSet())
                    showCategoriesDialog = false
                },
                onlyChecked = true,
            )
        }
        // ANZ <--

        val chooseBackupDir = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/*"),
        ) {
            if (it != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                } catch (_: SecurityException) {
                    // Non-persistable URIs still allow immediate write.
                }
                model.createBackup(context, it)
                navigator.pop()
            }
        }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.pref_create_backup),
                    navigateUp = navigator::pop,
                    scrollBehavior = it,
                )
            },
        ) { contentPadding ->
            // ANZ -->
            val selectedCategoryIds = state.selectedCategoryIds
            val canCreateBackup = state.options.canCreate() &&
                (
                    selectedCategoryIds == null ||
                        selectedCategoryIds.isNotEmpty() ||
                        state.options.appSettings ||
                        state.options.extensionRepoSettings ||
                        state.options.customButton ||
                        state.options.sourceSettings ||
                        (state.options.libraryEntries && state.options.seenEntries)
                    )
            // ANZ <--
            LazyColumnWithAction(
                contentPadding = contentPadding,
                actionLabel = stringResource(MR.strings.action_create),
                // ANZ -->
                actionEnabled = canCreateBackup,
                // ANZ <--
                onClickAction = {
                    if (!BackupCreateJob.isManualJobRunning(context)) {
                        // ANZ -->
                        val filename = BackupCreator.getFilename()
                        val createDocIntent = Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .setType("application/*")
                        val fallbackCreate = {
                            val storageManager = Injekt.get<StorageManager>()
                            val file = StorageManager.createFallbackBackupFile(context, storageManager, filename)
                            if (file != null) {
                                model.createBackup(context, file.uri)
                                context.toast(context.stringResource(AMR.strings.backup_saved_to, file.displayablePath))
                                navigator.pop()
                            } else {
                                context.toast(MR.strings.file_picker_error)
                            }
                        }
                        if (StorageManager.isFilePickerAvailable(context, createDocIntent)) {
                            try {
                                chooseBackupDir.launch(filename)
                            } catch (_: Exception) {
                                fallbackCreate()
                            }
                        } else {
                            fallbackCreate()
                        }
                        // ANZ <--
                    } else {
                        context.toast(MR.strings.backup_in_progress)
                    }
                },
            ) {
                if (DeviceUtil.isMiui && DeviceUtil.isMiuiOptimizationDisabled()) {
                    item {
                        WarningBanner(MR.strings.restore_miui_warning)
                    }
                }

                item {
                    SectionCard(MR.strings.label_library) {
                        Options(BackupOptions.libraryOptions, state, model)
                        // ANZ -->
                        if (state.categories.size > 1 && (state.options.libraryEntries || state.options.categories)) {
                            val selectedIds = state.selectedCategoryIds ?: state.categories.map { it.id }.toSet()
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = MaterialTheme.padding.extraSmall),
                            )
                            Column(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .fillMaxWidth()
                                    .clickable { showCategoriesDialog = true }
                                    .padding(
                                        horizontal = MaterialTheme.padding.small,
                                        vertical = MaterialTheme.padding.small,
                                    ),
                            ) {
                                Text(
                                    text = stringResource(AMR.strings.backup_select_categories),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = getCategoriesLabel(
                                        allCategories = state.categories,
                                        included = selectedIds.map(Long::toString).toSet(),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        // ANZ <--
                    }
                }

                item {
                    SectionCard(MR.strings.label_settings) {
                        Options(BackupOptions.settingsOptions, state, model)
                    }
                }

                item {
                    SectionCard(MR.strings.label_extensions) {
                        Options(BackupOptions.extensionOptions, state, model)
                    }
                }
            }
        }
    }

    @Composable
    private fun Options(
        options: ImmutableList<BackupOptions.Entry>,
        state: CreateBackupScreenModel.State,
        model: CreateBackupScreenModel,
    ) {
        options.forEach { option ->
            LabeledCheckbox(
                label = stringResource(option.label),
                checked = option.getter(state.options),
                onCheckedChange = {
                    model.toggle(option.setter, it)
                },
                enabled = option.enabled(state.options),
            )
        }
    }
}

// ANZ -->
private class CreateBackupScreenModel(
    private val getCategories: GetCategories = Injekt.get(),
) : StateScreenModel<CreateBackupScreenModel.State>(State()) {

    init {
        screenModelScope.launchIO {
            val categories = getCategories.await().toImmutableList()
            mutableState.update { it.copy(categories = categories) }
        }
    }

    fun toggle(setter: (BackupOptions, Boolean) -> BackupOptions, enabled: Boolean) {
        mutableState.update {
            it.copy(
                options = setter(it.options, enabled),
            )
        }
    }

    fun setSelectedCategories(selectedIds: Set<Long>) {
        mutableState.update { currentState ->
            val allIds = currentState.categories.map { it.id }.toSet()
            val normalized = if (allIds.isNotEmpty() && selectedIds.containsAll(allIds)) {
                null
            } else {
                selectedIds.intersect(allIds).toImmutableSet()
            }
            currentState.copy(selectedCategoryIds = normalized)
        }
    }

    fun createBackup(context: Context, uri: Uri) {
        val currentOptions = state.value.options
        val includedCategoryIds = if (currentOptions.libraryEntries || currentOptions.categories) {
            state.value.selectedCategoryIds?.toLongArray()
        } else {
            null
        }
        BackupCreateJob.startNow(
            context = context,
            uri = uri,
            options = currentOptions,
            includedCategoryIds = includedCategoryIds,
        )
    }

    @Immutable
    data class State(
        val options: BackupOptions = BackupOptions(),
        val categories: ImmutableList<Category> = persistentListOf(),
        val selectedCategoryIds: ImmutableSet<Long>? = null,
    )
}
// ANZ <--
