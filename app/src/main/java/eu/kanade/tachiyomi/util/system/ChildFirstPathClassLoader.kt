package eu.kanade.tachiyomi.util.system

import dalvik.system.PathClassLoader
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.Enumeration

/**
 * A parent-last class loader that will try in order:
 * - the system class loader
 * - the child class loader
 * - the parent class loader.
 */
class ChildFirstPathClassLoader(
    dexPath: String,
    librarySearchPath: String?,
    parent: ClassLoader,
) : PathClassLoader(dexPath, librarySearchPath, parent) {

    private val systemClassLoader: ClassLoader? = getSystemClassLoader()

    // ANZ -->
    private companion object {
        val SYSTEM_CLASS_PREFIXES = arrayOf(
            "android.",
            "java.",
            "javax.",
            "kotlin.",
            "dalvik.",
            "sun.",
        )
        val SHARED_API_PREFIXES = arrayOf(
            "eu.kanade.tachiyomi.animesource.",
            "eu.kanade.tachiyomi.source.",
        )
    }
    // ANZ <--

    override fun loadClass(name: String?, resolve: Boolean): Class<*> {
        var c = findLoadedClass(name)

        // ANZ -->
        if (c == null && name != null) {
            // Short-circuit boot/framework classes directly to systemClassLoader and shared
            // extension API packages directly to the parent app loader so we don't allocate
            // two ClassNotFoundException stack traces per class during extension loading.
            if (SYSTEM_CLASS_PREFIXES.any { name.startsWith(it) }) {
                try {
                    c = systemClassLoader?.loadClass(name)
                } catch (_: ClassNotFoundException) {}
            } else if (SHARED_API_PREFIXES.any { name.startsWith(it) }) {
                c = super.loadClass(name, resolve)
            }
        }

        if (c == null) {
            c = try {
                findClass(name)
            } catch (_: ClassNotFoundException) {
                super.loadClass(name, resolve)
            }
        }
        // ANZ <--

        if (resolve) {
            resolveClass(c)
        }

        return c
    }

    override fun getResource(name: String?): URL? {
        return systemClassLoader?.getResource(name)
            ?: findResource(name)
            ?: super.getResource(name)
    }

    override fun getResources(name: String?): Enumeration<URL> {
        val systemUrls = systemClassLoader?.getResources(name)
        val localUrls = findResources(name)
        val parentUrls = parent?.getResources(name)
        val urls = buildList {
            while (systemUrls?.hasMoreElements() == true) {
                add(systemUrls.nextElement())
            }

            while (localUrls?.hasMoreElements() == true) {
                add(localUrls.nextElement())
            }

            while (parentUrls?.hasMoreElements() == true) {
                add(parentUrls.nextElement())
            }
        }

        return object : Enumeration<URL> {
            val iterator = urls.iterator()

            override fun hasMoreElements() = iterator.hasNext()
            override fun nextElement() = iterator.next()
        }
    }

    override fun getResourceAsStream(name: String?): InputStream? {
        return try {
            getResource(name)?.openStream()
        } catch (_: IOException) {
            return null
        }
    }
}
