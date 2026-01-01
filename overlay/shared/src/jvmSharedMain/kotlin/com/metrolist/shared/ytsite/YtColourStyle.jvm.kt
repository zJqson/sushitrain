package com.metrolist.shared.ytsite

import java.io.File
import java.io.FileOutputStream

private val jvmStyleScopesFile: File by lazy {
    File(System.getProperty("java.io.tmpdir"), "jtube_colour/style_scopes.json").apply {
        parentFile?.mkdirs()
    }
}

internal actual fun ytReadStyleScopesFile(): String? =
    runCatching {
        val f = jvmStyleScopesFile
        if (!f.isFile) return null
        f.readText(Charsets.UTF_8)
    }.getOrNull()

internal actual fun ytWriteStyleScopesFileAtomic(text: String): Boolean =
    runCatching {
        val target = jvmStyleScopesFile
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.new")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (tmp.renameTo(target)) return true
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }.getOrDefault(false)
