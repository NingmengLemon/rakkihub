package me.rerere.rikkahub.data.sync.official

import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.search.SearchServiceOptions

/**
 * 官方客户端不认识 `NOTSET` 这个枚举值，未知枚举不像未知字段那样能被 `ignoreUnknownKeys` 吞掉。
 * 官方兼容出口统一归一化成 `OFF`，保持官方能解码；自家备份不动。
 */
internal fun Settings.forOfficialExport(): Settings {
    val httpMcpIds = mcpServers.mapTo(HashSet()) { it.id }
    // 官方 3.1.1 / v32 兼容基线不认识 Kimi 与 AnySearch 这两个多态子类，未知类型不能靠 ignoreUnknownKeys 吞掉
    val officialSearchServices = searchServices.filterNot { it.isUnsupportedByOfficialExport() }
    val exportedSearchServices = officialSearchServices.ifEmpty { listOf(SearchServiceOptions.DEFAULT) }
    val selectedSearchService = searchServices.getOrNull(searchServiceSelected)
    val exportedSearchSelected = officialSearchServices.indexOfFirst { it == selectedSearchService }
        .takeIf { it >= 0 } ?: 0
    return copy(
        fastModelReasoningLevel = fastModelReasoningLevel.forOfficialExport(),
        memoryModelReasoningLevel = memoryModelReasoningLevel.forOfficialExport(),
        // 官方客户端无法运行 stdio MCP，同时清掉 assistant 对这些 id 的引用
        stdioMcpServers = emptyList(),
        stoppedMcpServerIds = emptySet(),
        // 工作区文件不进官方出口，工作区多选也没有意义
        webDavConfig = webDavConfig.copy(workspaceIds = null),
        searchServices = exportedSearchServices,
        searchServiceSelected = exportedSearchSelected,
        assistants = assistants.map { assistant ->
            assistant.copy(
                reasoningLevel = assistant.reasoningLevel.forOfficialExport(),
                mcpServers = assistant.mcpServers.filterTo(mutableSetOf()) { id -> id in httpMcpIds },
            )
        },
    )
}

private fun ReasoningLevel.forOfficialExport(): ReasoningLevel =
    if (this == ReasoningLevel.NOTSET) ReasoningLevel.OFF else this

private fun SearchServiceOptions.isUnsupportedByOfficialExport(): Boolean =
    this is SearchServiceOptions.KimiOptions || this is SearchServiceOptions.AnySearchOptions
