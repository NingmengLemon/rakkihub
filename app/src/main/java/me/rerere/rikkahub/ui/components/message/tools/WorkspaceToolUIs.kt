package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.metadataAs
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.rikkahub.ui.components.richtext.CodeHighlightText
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.FileAdd
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.FileView
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.richtext.HighlightCodeBlock
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceDetailTab
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceFileTargets
import me.rerere.rikkahub.ui.pages.extensions.workspace.isWorkspaceRasterImagePath
import me.rerere.rikkahub.ui.pages.extensions.workspace.resolveWorkspaceFileTargets
import me.rerere.rikkahub.utils.generateUnifiedDiff
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull
import me.rerere.ui.richtext.DiffAddedColor
import me.rerere.ui.richtext.DiffRemovedColor
import me.rerere.ui.richtext.DiffView
import me.rerere.ui.richtext.parseDiffStats
import org.koin.compose.koinInject

/**
 * 工作空间编辑文件: 摘要显示增删统计与精简 diff, 详情为完整 diff view
 */
object EditFileToolUI : ToolUIRenderer {
    private const val SUMMARY_MAX_LINES = 10

    override val toolName: String = "workspace_edit_file"

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.FileEdit

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path")
        val running = context.loading && context.tool.callComplete && !context.tool.isPending
        return when {
            path == null -> stringResource(
                if (running) R.string.tool_ui_edit_file_running_default else R.string.tool_ui_edit_file_default
            )
            running -> stringResource(R.string.tool_ui_edit_file_running, path)
            else -> stringResource(R.string.tool_ui_edit_file, path)
        }
    }

    /**
     * 执行后读取输出部件 metadata 中的全文件 diff;
     * 未执行 (如等待审批) 时基于入参的 old_text/new_text 片段生成预览 diff
     */
    private fun diffOf(context: ToolUIContext): String? {
        if (context.tool.isExecuted) {
            return context.tool.output.firstOrNull()?.metadataAs<DiffMetadata>()?.diff
        }
        val path = context.arguments.getStringContent("path") ?: return null
        val oldText = context.arguments.getStringContent("old_text") ?: return null
        val newText = context.arguments.getStringContent("new_text") ?: return null
        return generateUnifiedDiff(oldText, newText, path)
    }

    override fun hasSummary(context: ToolUIContext): Boolean = diffOf(context) != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        val diff = remember(context) { diffOf(context) } ?: return
        val stats = remember(diff) { parseDiffStats(diff) }
        val autoWrap = LocalSettings.current.displaySetting.diffAutoWrap
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "+${stats.additions}",
                style = MaterialTheme.typography.labelSmall,
                color = DiffAddedColor,
            )
            Text(
                text = "-${stats.deletions}",
                style = MaterialTheme.typography.labelSmall,
                color = DiffRemovedColor,
            )
        }
        DiffView(
            diff = diff,
            modifier = Modifier.fillMaxWidth(),
            maxLines = SUMMARY_MAX_LINES,
            autoWrap = autoWrap,
            showLineNumbers = context.tool.isExecuted,
        )
    }

    @Composable
    override fun FallbackHeaderActions(context: ToolUIContext, onDismissRequest: () -> Unit) {
        WorkspaceFileNavigationActions(
            workspaceId = context.completedWorkspaceId(),
            path = context.arguments.getStringContent("path"),
            canOpenFile = true,
            iconOnly = true,
            onDismissRequest = onDismissRequest,
        )
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val path = context.arguments.getStringContent("path")
        val workspaceId = context.completedWorkspaceId()
        val diff = remember(context) { diffOf(context) }
        if (diff == null) {
            DefaultToolPreview(
                context = context,
                headerActions = { FallbackHeaderActions(context = context, onDismissRequest = onDismissRequest) },
            )
            return
        }
        val stats = remember(diff) { parseDiffStats(diff) }
        val autoWrap = LocalSettings.current.displaySetting.diffAutoWrap
        Column(
            modifier = Modifier
                .fillMaxHeight(0.8f)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = path ?: toolName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "+${stats.additions}",
                    style = MaterialTheme.typography.labelMedium,
                    color = DiffAddedColor,
                )
                Text(
                    text = "-${stats.deletions}",
                    style = MaterialTheme.typography.labelMedium,
                    color = DiffRemovedColor,
                )
            }
            WorkspaceFileNavigationActions(
                workspaceId = workspaceId,
                path = path,
                canOpenFile = true,
                iconOnly = false,
                onDismissRequest = onDismissRequest,
            )
            DiffView(
                diff = diff,
                modifier = Modifier.fillMaxWidth(),
                autoWrap = autoWrap,
                showLineNumbers = context.tool.isExecuted,
            )
        }
    }
}

/**
 * 工作空间读取文件: 摘要显示内容首部预览, 详情为带语法高亮的完整内容
 */
object ReadFileToolUI : ToolUIRenderer {
    override val toolName: String = "workspace_read_file"

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.FileView

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path")
        return if (path != null) stringResource(R.string.tool_ui_read_file, path) else stringResource(R.string.tool_ui_read_file_default)
    }

    /** 已执行时从输出 JSON 读取文件内容 */
    private fun textOf(context: ToolUIContext): String? =
        context.content.getStringContent("text")

    override fun hasSummary(context: ToolUIContext): Boolean = textOf(context) != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        val text = remember(context) { textOf(context) } ?: return
        FileContentSummary(
            text = text,
            path = context.arguments.getStringContent("path"),
            loading = context.loading,
        )
    }

    @Composable
    override fun FallbackHeaderActions(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val path = context.arguments.getStringContent("path")
        WorkspaceFileNavigationActions(
            workspaceId = context.completedWorkspaceId(),
            path = path,
            canOpenFile = path != null && !isWorkspaceRasterImagePath(path),
            iconOnly = true,
            onDismissRequest = onDismissRequest,
        )
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val path = context.arguments.getStringContent("path")
        val workspaceId = context.completedWorkspaceId()
        val canOpenFile = path != null && !isWorkspaceRasterImagePath(path)
        val text = remember(context) { textOf(context) }
        if (text == null) {
            DefaultToolPreview(
                context = context,
                headerActions = { FallbackHeaderActions(context = context, onDismissRequest = onDismissRequest) },
            )
            return
        }
        FileContentPreview(
            path = path,
            code = text,
            workspaceId = workspaceId,
            canOpenFile = canOpenFile,
            onDismissRequest = onDismissRequest,
        )
    }
}

/**
 * 工作空间写入文件: 内容取自入参 (未执行也可预览), 摘要为内容首部, 详情为完整内容
 */
object WriteFileToolUI : ToolUIRenderer {
    override val toolName: String = "workspace_write_file"

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.FileAdd

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path")
        val running = context.loading && context.tool.callComplete && !context.tool.isPending
        return when {
            path == null -> stringResource(
                if (running) R.string.tool_ui_write_file_running_default else R.string.tool_ui_write_file_default
            )
            running -> stringResource(R.string.tool_ui_write_file_running, path)
            else -> stringResource(R.string.tool_ui_write_file, path)
        }
    }

    private fun textOf(context: ToolUIContext): String? =
        context.arguments.getStringContent("text")

    override fun hasSummary(context: ToolUIContext): Boolean = textOf(context) != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        val text = remember(context) { textOf(context) } ?: return
        FileContentSummary(
            text = text,
            path = context.arguments.getStringContent("path"),
            loading = context.loading,
        )
    }

    @Composable
    override fun FallbackHeaderActions(context: ToolUIContext, onDismissRequest: () -> Unit) {
        WorkspaceFileNavigationActions(
            workspaceId = context.completedWorkspaceId(),
            path = context.arguments.getStringContent("path"),
            canOpenFile = context.tool.isExecuted,
            iconOnly = true,
            onDismissRequest = onDismissRequest,
        )
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val path = context.arguments.getStringContent("path")
        val workspaceId = context.completedWorkspaceId()
        val canOpenFile = context.tool.isExecuted
        val text = remember(context) { textOf(context) }
        if (text == null) {
            DefaultToolPreview(
                context = context,
                headerActions = { FallbackHeaderActions(context = context, onDismissRequest = onDismissRequest) },
            )
            return
        }
        FileContentPreview(
            path = path,
            code = text,
            workspaceId = workspaceId,
            canOpenFile = canOpenFile,
            onDismissRequest = onDismissRequest,
        )
    }
}

/** 内联摘要: 按扩展名语法高亮展示文件内容首部若干行 */
@Composable
private fun FileContentSummary(text: String, path: String?, loading: Boolean) {
    val preview = remember(text) {
        text.lineSequence().take(FILE_SUMMARY_MAX_LINES).joinToString("\n")
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .shimmer(isLoading = loading),
    ) {
        CodeHighlightText(
            code = preview,
            language = languageOf(path),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = FILE_SUMMARY_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** BottomSheet 详情: 文件路径 + 工作区快捷跳转 + 按扩展名语法高亮的完整内容 */
@Composable
private fun FileContentPreview(
    path: String?,
    code: String,
    workspaceId: String?,
    canOpenFile: Boolean,
    onDismissRequest: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight(0.8f)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = path ?: stringResource(R.string.tool_ui_file),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        WorkspaceFileNavigationActions(
            workspaceId = workspaceId,
            path = path,
            canOpenFile = canOpenFile,
            iconOnly = false,
            onDismissRequest = onDismissRequest,
        )
        HighlightCodeBlock(
            code = code,
            language = languageOf(path),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun ToolUIContext.completedWorkspaceId(): String? =
    assistant?.workspaceId?.toString()?.takeIf { tool.callComplete }

@Composable
internal fun rememberWorkspaceFileTargets(
    workspaceId: String?,
    path: String?,
): WorkspaceFileTargets? {
    if (workspaceId == null || path.isNullOrBlank()) return null
    val workspaceRepository: WorkspaceRepository = koinInject()
    val targets by produceState<WorkspaceFileTargets?>(
        initialValue = null,
        workspaceId,
        path,
    ) {
        val layout = workspaceRepository.layout(workspaceId)
        value = resolveWorkspaceFileTargets(path, layout)
    }
    return targets
}

@Composable
private fun WorkspaceFileNavigationActions(
    workspaceId: String?,
    path: String?,
    canOpenFile: Boolean,
    iconOnly: Boolean,
    onDismissRequest: () -> Unit,
) {
    if (workspaceId == null) return
    val targets = rememberWorkspaceFileTargets(workspaceId = workspaceId, path = path) ?: return
    val navController = LocalNavController.current
    val fileTarget = targets.file.takeIf { canOpenFile }
    val onOpenFile = fileTarget?.let { target ->
        {
            onDismissRequest()
            navController.navigate(
                Screen.WorkspaceFileEditor(
                    id = workspaceId,
                    area = target.area.name,
                    path = target.path,
                )
            )
        }
    }
    val onOpenFolder = {
        onDismissRequest()
        navController.navigate(
            Screen.WorkspaceDetail(
                id = workspaceId,
                initialTab = WorkspaceDetailTab.FILES.name,
                initialArea = targets.parentDirectory.area.name,
                initialPath = targets.parentDirectory.path,
            )
        )
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenFile != null) {
            WorkspaceNavActionButton(
                icon = HugeIcons.File02,
                label = stringResource(R.string.tool_ui_open_file),
                iconOnly = iconOnly,
                onClick = onOpenFile,
            )
        }
        WorkspaceNavActionButton(
            icon = HugeIcons.FolderOpen,
            label = stringResource(R.string.tool_ui_open_folder),
            iconOnly = iconOnly,
            onClick = onOpenFolder,
        )
    }
}

@Composable
private fun WorkspaceFolderNavigationAction(
    workspaceId: String?,
    cwd: String?,
    iconOnly: Boolean,
    onDismissRequest: () -> Unit,
) {
    if (workspaceId == null || cwd.isNullOrBlank()) return
    val navController = LocalNavController.current
    WorkspaceNavActionButton(
        icon = HugeIcons.FolderOpen,
        label = stringResource(R.string.tool_ui_open_folder),
        iconOnly = iconOnly,
        onClick = {
            onDismissRequest()
            navController.navigate(
                Screen.WorkspaceDetail(
                    id = workspaceId,
                    initialTab = WorkspaceDetailTab.FILES.name,
                    initialPath = cwd,
                )
            )
        },
    )
}

@Composable
private fun WorkspaceNavActionButton(
    icon: ImageVector,
    label: String,
    iconOnly: Boolean,
    onClick: () -> Unit,
) {
    if (iconOnly) {
        FilledTonalIconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp),
            )
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(label)
        }
    }
}

/**
 * 工作空间执行 Shell: 有 description 时标题用它, 命令放进摘要; 摘要显示退出状态与输出首部, 详情为命令 + stdout/stderr
 */
object ShellToolUI : ToolUIRenderer {
    private const val TITLE_MAX_CHARS = 40
    private const val SUMMARY_MAX_LINES = 8
    private const val SUMMARY_COMMAND_MAX_LINES = 3

    private fun descriptionOf(context: ToolUIContext): String? =
        context.arguments.getStringContent("description")?.trim()?.takeIf { it.isNotEmpty() }

    override val toolName: String = "workspace_shell"

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.ComputerTerminal01

    @Composable
    override fun title(context: ToolUIContext): String {
        descriptionOf(context)?.let { return it }
        val command = context.arguments.getStringContent("command") ?: return stringResource(R.string.tool_ui_shell_default)
        val preview = command.replace("\n", " ").trim()
        val truncated = if (preview.length > TITLE_MAX_CHARS) preview.take(TITLE_MAX_CHARS) + "…" else preview
        return stringResource(R.string.tool_ui_shell, truncated)
    }

    // 标题换成 description 后命令要在摘要里露出来, 等待审批时用户才看得到要执行什么
    override fun hasSummary(context: ToolUIContext): Boolean =
        context.content != null || descriptionOf(context) != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        val content = context.content
        val command = context.arguments.getStringContent("command")?.trim()
            .takeIf { descriptionOf(context) != null && !it.isNullOrEmpty() }
        val combined = remember(content) {
            listOf(content?.getStringContent("stdout"), content?.getStringContent("stderr"))
                .filterNot { it.isNullOrBlank() }
                .joinToString("\n")
                .trim()
        }
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (command != null) {
                    Text(
                        text = command,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = SUMMARY_COMMAND_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (content != null) ShellExitStatus(content, MaterialTheme.typography.labelSmall)
                if (combined.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .shimmer(isLoading = context.loading),
                    ) {
                        Text(
                            text = combined.lineSequence().take(SUMMARY_MAX_LINES).joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            maxLines = SUMMARY_MAX_LINES,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    @Composable
    override fun FallbackHeaderActions(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val cwd = context.arguments.getStringContent("cwd")?.trim()?.takeIf { it.isNotEmpty() }
        WorkspaceFolderNavigationAction(
            workspaceId = context.completedWorkspaceId(),
            cwd = cwd,
            iconOnly = true,
            onDismissRequest = onDismissRequest,
        )
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val content = context.content
        if (content == null) {
            DefaultToolPreview(
                context = context,
                headerActions = { FallbackHeaderActions(context = context, onDismissRequest = onDismissRequest) },
            )
            return
        }
        val command = context.arguments.getStringContent("command").orEmpty()
        val cwd = context.arguments.getStringContent("cwd")?.trim()?.takeIf { it.isNotEmpty() }
        val workspaceId = context.completedWorkspaceId()
        val stdout = content.getStringContent("stdout").orEmpty()
        val stderr = content.getStringContent("stderr").orEmpty()
        Column(
            modifier = Modifier
                .fillMaxHeight(0.8f)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = descriptionOf(context) ?: stringResource(R.string.tool_ui_shell_default),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                ShellExitStatus(content, MaterialTheme.typography.labelMedium)
            }
            WorkspaceFolderNavigationAction(
                workspaceId = workspaceId,
                cwd = cwd,
                iconOnly = false,
                onDismissRequest = onDismissRequest,
            )
            HighlightCodeBlock(
                code = if (cwd == null) command else "# cwd: $cwd\n$command",
                language = "bash",
                modifier = Modifier.fillMaxWidth(),
            )
            if (stdout.isNotEmpty()) {
                Text(text = "stdout", style = MaterialTheme.typography.labelMedium)
                HighlightCodeBlock(
                    code = stdout,
                    language = "plaintext",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (stderr.isNotEmpty()) {
                Text(
                    text = "stderr",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                HighlightCodeBlock(
                    code = stderr,
                    language = "plaintext",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Shell 退出状态文本: exit code 为 0 显示绿色, 超时或非零显示错误色 */
@Composable
private fun ShellExitStatus(content: JsonElement, style: androidx.compose.ui.text.TextStyle) {
    val exitCode = content.int("exitCode")
    val timedOut = content.boolean("timedOut") ?: false
    val ok = !timedOut && exitCode == 0
    Text(
        text = when {
            timedOut -> stringResource(R.string.tool_ui_shell_timeout)
            else -> stringResource(R.string.tool_ui_shell_exit, exitCode?.toString() ?: "?")
        },
        style = style,
        color = if (ok) DiffAddedColor else MaterialTheme.colorScheme.error,
    )
}

/** 从工具输出 JSON 读取布尔字段 */
private fun JsonElement?.boolean(key: String): Boolean? =
    this?.jsonObjectOrNull?.get(key)?.jsonPrimitiveOrNull?.booleanOrNull

/** 从工具输出 JSON 读取整型字段 */
private fun JsonElement?.int(key: String): Int? =
    this?.jsonObjectOrNull?.get(key)?.jsonPrimitiveOrNull?.intOrNull

/** 从工具输出 JSON 读取长整型字段 */
private fun JsonElement?.long(key: String): Long? =
    this?.jsonObjectOrNull?.get(key)?.jsonPrimitiveOrNull?.longOrNull

private const val FILE_SUMMARY_MAX_LINES = 10

/** 由文件扩展名推断语法高亮语言 */
private fun languageOf(path: String?): String = when (
    path?.substringAfterLast('.', "")?.lowercase().orEmpty()
) {
    "kt", "kts" -> "kotlin"
    "java" -> "java"
    "js", "mjs", "cjs" -> "javascript"
    "ts" -> "typescript"
    "tsx" -> "tsx"
    "jsx" -> "jsx"
    "py" -> "python"
    "rb" -> "ruby"
    "go" -> "go"
    "rs" -> "rust"
    "c", "h" -> "c"
    "cpp", "cc", "cxx", "hpp", "hxx" -> "cpp"
    "cs" -> "csharp"
    "swift" -> "swift"
    "php" -> "php"
    "sh", "bash", "zsh" -> "bash"
    "json" -> "json"
    "xml" -> "xml"
    "html", "htm" -> "html"
    "css" -> "css"
    "scss" -> "scss"
    "yaml", "yml" -> "yaml"
    "toml" -> "toml"
    "md", "markdown" -> "markdown"
    "sql" -> "sql"
    "gradle" -> "groovy"
    else -> "plaintext"
}
