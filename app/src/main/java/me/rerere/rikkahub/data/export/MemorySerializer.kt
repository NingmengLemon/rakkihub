package me.rerere.rikkahub.data.export

import android.content.Context
import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import me.rerere.rikkahub.data.model.MemoryFile

/** 一个记忆库的 JSON 导入导出，保持旧版 ExportData 信封以便与上游文件互通 */
object MemorySerializer {
    private const val TYPE = "memory"
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    @Serializable
    private data class ExportData(
        val version: Int = 1,
        val type: String,
        val data: JsonElement,
    )

    @Serializable
    private data class MemoryArchive(val files: List<MemoryArchiveFile>)

    @Serializable
    private data class MemoryArchiveFile(
        val path: String,
        val content: String,
        val updatedAt: Long = 0,
    )

    fun exportToJson(files: List<MemoryFile>): String {
        val data = json.encodeToJsonElement(
            MemoryArchive(files.map { MemoryArchiveFile(it.path, it.content, it.updatedAt) })
        )
        return json.encodeToString(
            ExportData.serializer(),
            ExportData(type = TYPE, data = data),
        )
    }

    fun import(context: Context, uri: Uri): Result<List<MemoryFile>> =
        runCatching { decode(readUri(context, uri)) }

    internal fun decode(json: String): List<MemoryFile> {
        val archive = runCatching {
            val exportData = MemorySerializer.json.decodeFromString(ExportData.serializer(), json)
            require(exportData.type == TYPE)
            MemorySerializer.json.decodeFromJsonElement<MemoryArchive>(exportData.data)
        }.getOrElse { throw IllegalArgumentException("Unsupported format", it) }
        return archive.files.map { MemoryFile(it.path, it.content, it.updatedAt) }
    }

    private fun readUri(context: Context, uri: Uri): String =
        context.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Failed to read file")
}
