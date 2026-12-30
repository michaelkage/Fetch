package com.junkfood.seal.util

import java.io.File
import java.io.IOException
import java.util.Properties

/**
 * Strong HTTP validator persisted beside a partial file. A saved validator is only used
 * when the server supplied one; legacy/no-validator partials retain Content-Range checks.
 */
internal data class ResumeValidator(
    val etag: String? = null,
    val lastModified: String? = null,
) {
    fun ifRangeValue(): String? = etag ?: lastModified

    fun matches(responseEtag: String?, responseLastModified: String?): Boolean =
        when {
            etag != null -> responseEtag == etag
            lastModified != null -> responseLastModified == lastModified
            else -> true
        }
}

internal object ResumeValidatorStore {
    fun fromHeaders(etag: String?, lastModified: String?): ResumeValidator? {
        val strongEtag = etag?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("W/", true) }
        val modified = lastModified?.trim()?.takeIf(String::isNotEmpty)
        return when {
            strongEtag != null -> ResumeValidator(etag = strongEtag)
            modified != null -> ResumeValidator(lastModified = modified)
            else -> null
        }
    }

    fun read(file: File): ResumeValidator? {
        if (!file.isFile) return null
        return try {
            val properties = Properties()
            file.inputStream().use(properties::load)
            fromHeaders(properties.getProperty("etag"), properties.getProperty("lastModified"))
                .also { if (it == null) file.delete() }
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    fun write(file: File, validator: ResumeValidator?) {
        if (validator == null) {
            file.delete()
            return
        }
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            val properties = Properties().apply {
                validator.etag?.let { setProperty("etag", it) }
                validator.lastModified?.let { setProperty("lastModified", it) }
            }
            temporary.outputStream().use { properties.store(it, "Fetch resume validator") }
            if (file.exists() && !file.delete()) throw IOException("Could not replace resume validator.")
            if (!temporary.renameTo(file)) {
                temporary.copyTo(file, overwrite = true)
                temporary.delete()
            }
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        }
    }
}
