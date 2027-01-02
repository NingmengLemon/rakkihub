package me.rerere.rikkahub.ui.pages.extensions.workspace

import kotlinx.coroutines.CancellationException
import me.rerere.workspace.WorkspaceFileEntry
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceStorageArea

/**
 * 工作区文件浏览器内的目标位置: 存储区 + 相对该存储区根目录的规范路径 (空串表示根目录)
 */
data class WorkspaceLocation(
    val area: WorkspaceStorageArea,
    val path: String,
) {
    fun parentDirectory(): WorkspaceLocation =
        copy(path = path.substringBeforeLast('/', missingDelimiterValue = ""))

    companion object {
        val ROOT = WorkspaceLocation(WorkspaceStorageArea.FILES, "")
    }
}

/**
 * 路由传入的初始浏览定位.
 *
 * - [area] 非空时, [path] 视为相对该存储区根目录的路径;
 * - [area] 为空且 [path] 非空时, [path] 视为工作区执行环境内的路径 (如 `conversation.workspaceCwd`),
 *   需在加载 [WorkspaceLayout] 后解析为存储区与相对路径.
 */
data class WorkspaceInitialLocation(
    val area: WorkspaceStorageArea? = null,
    val path: String? = null,
)

/**
 * 单个工作区文件路径解析出的跳转目标: 文件本身与所在目录
 */
data class WorkspaceFileTargets(
    val file: WorkspaceLocation?,
    val parentDirectory: WorkspaceLocation,
)

private val RASTER_IMAGE_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif", "ico",
)

/** 是否为应用内文本编辑器无法打开的光栅图片扩展名 (SVG 可编辑/预览, 不在此列) */
fun isWorkspaceRasterImagePath(path: String): Boolean {
    val fileName = path.replace('\\', '/').substringAfterLast('/')
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext.isNotEmpty() && ext in RASTER_IMAGE_EXTENSIONS
}

/**
 * 规范化相对存储区根目录的路径: 统一分隔符、去除首尾斜杠、折叠 `.` 与 `..` (越过根的 `..` 被截断).
 * 含 NUL 字节或为空时返回空串.
 */
fun normalizeRelativeWorkspacePath(rawPath: String?): String {
    val cleaned = rawPath?.replace('\\', '/')?.trim().orEmpty()
    if (cleaned.isEmpty() || '\u0000' in cleaned) return ""
    val normalized = WorkspaceLayout.normalizeAbsolutePath("/$cleaned") ?: return ""
    return normalized.removePrefix("/")
}

/**
 * 将执行环境内的绝对路径映射为工作区存储区与相对路径.
 *
 * 位于 [WorkspaceLayout.workspaceDir] 下的路径映射到 [WorkspaceStorageArea.FILES],
 * 其余绝对路径映射到 [WorkspaceStorageArea.LINUX].
 * 非绝对路径、含非法字符或缺少 [layout] 时返回 null.
 */
fun resolveAbsoluteWorkspaceLocation(
    rawPath: String?,
    layout: WorkspaceLayout?,
): WorkspaceLocation? {
    if (rawPath.isNullOrBlank() || layout == null) return null
    val normalized = WorkspaceLayout.normalizeAbsolutePath(rawPath) ?: return null
    val workspaceDir = WorkspaceLayout.normalizeAbsolutePath(layout.workspaceDir) ?: return null
    return when {
        normalized == workspaceDir -> WorkspaceLocation.ROOT
        workspaceDir == "/" -> WorkspaceLocation(
            area = WorkspaceStorageArea.FILES,
            path = normalized.removePrefix("/"),
        )
        normalized.startsWith("$workspaceDir/") -> WorkspaceLocation(
            area = WorkspaceStorageArea.FILES,
            path = normalized.removePrefix("$workspaceDir/"),
        )
        else -> WorkspaceLocation(
            area = WorkspaceStorageArea.LINUX,
            path = normalized.removePrefix("/"),
        )
    }
}

/**
 * 解析目录路径 (支持绝对路径与相对文件区的路径), 无法解析时回落到文件区根目录.
 */
fun resolveWorkspaceDirectoryLocation(
    rawPath: String?,
    layout: WorkspaceLayout?,
): WorkspaceLocation {
    val cleaned = rawPath?.replace('\\', '/')?.trim().orEmpty()
    if (cleaned.isEmpty() || '\u0000' in cleaned) return WorkspaceLocation.ROOT
    if (cleaned.startsWith("/")) {
        return resolveAbsoluteWorkspaceLocation(cleaned, layout) ?: WorkspaceLocation.ROOT
    }
    if (layout != null) {
        val workspaceDir = WorkspaceLayout.normalizeAbsolutePath(layout.workspaceDir)
        if (workspaceDir != null) {
            val combined = if (workspaceDir == "/") "/$cleaned" else "$workspaceDir/$cleaned"
            return resolveAbsoluteWorkspaceLocation(combined, layout) ?: WorkspaceLocation.ROOT
        }
    }
    return WorkspaceLocation(
        area = WorkspaceStorageArea.FILES,
        path = normalizeRelativeWorkspacePath(cleaned),
    )
}

/**
 * 解析 [WorkspaceDetailVM] 的初始定位参数, 无法解析时回落到文件区根目录.
 */
fun resolveInitialWorkspaceLocation(
    initialLocation: WorkspaceInitialLocation?,
    layout: WorkspaceLayout?,
): WorkspaceLocation {
    if (initialLocation == null) return WorkspaceLocation.ROOT
    if (initialLocation.area != null) {
        return WorkspaceLocation(
            area = initialLocation.area,
            path = normalizeRelativeWorkspacePath(initialLocation.path),
        )
    }
    return resolveWorkspaceDirectoryLocation(initialLocation.path, layout)
}

/**
 * 解析工具调用或编辑列表中的文件路径, 得到可打开的文件目标和所在目录目标.
 */
fun resolveWorkspaceFileTargets(
    rawPath: String?,
    layout: WorkspaceLayout?,
): WorkspaceFileTargets? {
    val location = resolveAbsoluteWorkspaceLocation(rawPath, layout) ?: return null
    val file = location.takeIf { it.path.isNotBlank() }
    return WorkspaceFileTargets(
        file = file,
        parentDirectory = location.parentDirectory(),
    )
}

/**
 * 列出指定目录; 当 [allowFallbackToRoot] 为真且非根目录列举失败时, 回落到文件区根目录重试一次.
 * [CancellationException] 直接透传.
 */
internal suspend fun loadWorkspaceEntriesWithFallback(
    target: WorkspaceLocation,
    allowFallbackToRoot: Boolean,
    listFiles: suspend (WorkspaceStorageArea, String) -> List<WorkspaceFileEntry>,
): Pair<WorkspaceLocation, List<WorkspaceFileEntry>> {
    return try {
        target to listFiles(target.area, target.path)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        if (allowFallbackToRoot && target != WorkspaceLocation.ROOT) {
            WorkspaceLocation.ROOT to listFiles(WorkspaceStorageArea.FILES, "")
        } else {
            throw error
        }
    }
}
