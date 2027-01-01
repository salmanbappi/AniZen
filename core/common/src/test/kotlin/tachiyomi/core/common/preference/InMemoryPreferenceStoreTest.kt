package tachiyomi.core.common.preference

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test

// ANZ -->
class InMemoryPreferenceStoreTest {

    @Test
    fun `set persists across subsequent reads`() {
        val store = InMemoryPreferenceStore()

        store.getString("key", "default").set("updated")
        store.getString("key", "default").get() shouldBe "updated"
        store.getString("key", "other").get() shouldBe "updated"
        store.getString("key", "default").isSet() shouldBe true

        store.getInt("count", 1).set(42)
        store.getInt("count", 1).get() shouldBe 42

        store.getBoolean("flag", false).set(true)
        store.getBoolean("flag", false).get() shouldBe true
    }

    @Test
    fun `getStringSet reads writes and deletes without throwing`() {
        val store = InMemoryPreferenceStore()
        val pref = store.getStringSet("tags", setOf("a"))

        pref.get() shouldBe setOf("a")
        pref.isSet() shouldBe false

        pref.set(setOf("b", "c"))
        store.getStringSet("tags", setOf("a")).get() shouldBe setOf("b", "c")
        pref.isSet() shouldBe true

        pref.delete()
        store.getStringSet("tags", setOf("a")).get() shouldBe setOf("a")
        pref.isSet() shouldBe false
    }

    @Test
    fun `changes and stateIn emit initial value and updates`() = runBlocking {
        val store = InMemoryPreferenceStore()
        val pref = store.getString("theme", "light")

        val stateFlow = pref.stateIn(this)
        pref.changes().first() shouldBe "light"
        stateFlow.value shouldBe "light"

        val collected = async { pref.changes().take(3).toList() }
        yield()
        pref.set("dark")
        stateFlow.value shouldBe "dark"
        yield()
        pref.delete()
        stateFlow.value shouldBe "light"

        collected.await() shouldBe listOf("light", "dark", "light")
    }

    @Test
    fun `initialPreferences are preserved and getAll returns snapshot`() {
        val initial = InMemoryPreferenceStore.InMemoryPreference("k", "v", "default")
        val store = InMemoryPreferenceStore(sequenceOf(initial))

        store.getString("k", "default").get() shouldBe "v"
        val snapshot = store.getAll()
        snapshot.containsKey("k") shouldBe true

        store.getString("other", "x").set("y")
        snapshot.containsKey("other") shouldBe false
        store.getAll().containsKey("other") shouldBe true
    }
}
// ANZ <--
