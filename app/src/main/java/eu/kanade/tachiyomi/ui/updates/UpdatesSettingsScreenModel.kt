package eu.kanade.tachiyomi.ui.updates

import cafe.adriel.voyager.core.model.ScreenModel
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.updates.service.UpdatesPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ANZ -->
class UpdatesSettingsScreenModel(
    val updatesPreferences: UpdatesPreferences = Injekt.get(),
    val getCategories: GetCategories = Injekt.get(),
) : ScreenModel {

    val includedCategories = updatesPreferences.filterIncludedCategories()
    val excludedCategories = updatesPreferences.filterExcludedCategories()

    fun cycleCategory(category: Category) {
        val categoryId = category.id.toString()
        when (categoryId) {
            in includedCategories.get() -> {
                includedCategories.getAndSet { it - categoryId }
                excludedCategories.getAndSet { it + categoryId }
            }
            in excludedCategories.get() -> excludedCategories.getAndSet { it - categoryId }
            else -> includedCategories.getAndSet { it + categoryId }
        }
    }

    fun toggleFilter(preference: (UpdatesPreferences) -> Preference<TriState>) {
        preference(updatesPreferences).getAndSet {
            it.next()
        }
    }

    fun toggleSwitch(preference: (UpdatesPreferences) -> Preference<Boolean>) {
        preference(updatesPreferences).getAndSet { !it }
    }
}
// ANZ <--
