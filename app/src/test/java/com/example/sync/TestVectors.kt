package com.example.sync

import java.io.File

/** sync/test-vectors.json, the cases every implementation must pass (SPEC). */
object TestVectors {
    val root: Map<String, Any?> by lazy {
        // Gradle runs unit tests in the module folder (app/); allow the repository root too.
        val file = listOf("../sync/test-vectors.json", "sync/test-vectors.json", "../../sync/test-vectors.json")
            .map(::File).firstOrNull { it.isFile }
            ?: error("sync/test-vectors.json not found from ${File(".").absolutePath}")
        SyncJson.parseObject(file.readText(Charsets.UTF_8))
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(name: String): Map<String, Any?> = root[name] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun list(name: String): List<Map<String, Any?>> = root[name] as List<Map<String, Any?>>

    fun record(value: Any?): SyncRecord? = value?.let { SyncRecord.fromJson(it) ?: error("bad record in vectors: $it") }
}
