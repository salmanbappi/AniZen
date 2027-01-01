package tachiyomi.core.common.preference

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Local-copy implementation of PreferenceStore mostly for test and preview purposes
 */
class InMemoryPreferenceStore(
    initialPreferences: Sequence<InMemoryPreference<*>> = sequenceOf(),
) : PreferenceStore {

    // ANZ -->
    private val preferences: ConcurrentHashMap<String, InMemoryPreference<*>> =
        ConcurrentHashMap<String, InMemoryPreference<*>>().apply {
            initialPreferences.forEach { put(it.key(), it) }
        }

    @Suppress("UNCHECKED_CAST")
    private fun <T> getOrCreate(key: String, defaultValue: T): Preference<T> {
        val existing = preferences[key]
        if (existing != null) return existing as Preference<T>
        val created = InMemoryPreference(key, null, defaultValue)
        return (preferences.putIfAbsent(key, created) ?: created) as Preference<T>
    }

    override fun getString(key: String, defaultValue: String): Preference<String> {
        return getOrCreate(key, defaultValue)
    }

    override fun getLong(key: String, defaultValue: Long): Preference<Long> {
        return getOrCreate(key, defaultValue)
    }

    override fun getInt(key: String, defaultValue: Int): Preference<Int> {
        return getOrCreate(key, defaultValue)
    }

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> {
        return getOrCreate(key, defaultValue)
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> {
        return getOrCreate(key, defaultValue)
    }

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> {
        return getOrCreate(key, defaultValue)
    }

    override fun <T> getObject(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> {
        return getOrCreate(key, defaultValue)
    }

    override fun getAll(): Map<String, *> {
        return preferences.toMap()
    }

    class InMemoryPreference<T>(
        private val key: String,
        data: T?,
        private val defaultValue: T,
    ) : Preference<T> {
        @Volatile
        private var data: T? = data

        private val state = MutableStateFlow(data ?: defaultValue)

        override fun key(): String = key

        override fun get(): T = data ?: defaultValue()

        override fun isSet(): Boolean = data != null

        override fun delete() {
            synchronized(this) {
                data = null
                state.value = defaultValue()
            }
        }

        override fun defaultValue(): T = defaultValue

        override fun changes(): Flow<T> = state.asStateFlow()

        override fun stateIn(scope: CoroutineScope): StateFlow<T> {
            return state.asStateFlow()
        }

        override fun set(value: T) {
            synchronized(this) {
                data = value
                state.value = value
            }
        }
    }
    // ANZ <--
}
