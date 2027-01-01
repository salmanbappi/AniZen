package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.backupCategoryMapper
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CategoriesBackupCreator(
    private val getCategories: GetCategories = Injekt.get(),
) {

    // ANZ -->
    suspend operator fun invoke(includedCategoryIds: Set<Long>? = null): List<BackupCategory> {
        return getCategories.await()
            .filterNot(Category::isSystemCategory)
            .filter { includedCategoryIds == null || it.id in includedCategoryIds }
            .map(backupCategoryMapper)
    }
    // ANZ <--
}
