package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import me.rerere.ui.toast.ToastType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.richtext.SelectableContent
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.webview.WebView
import me.rerere.ui.webview.rememberWebViewState
import me.rerere.workspace.WorkspaceStorageArea
import org.koin.compose.koinInject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * 工作区文本文件编辑/预览页.
 *
 * FILES 区文件可编辑并保存; LINUX (rootfs) 区文件仅只读预览 (readOnly), 避免误改系统文件.
 */
@Composable
fun WorkspaceFileEditorPage(
    id: String,
    area: WorkspaceStorageArea,
    path: String,
) {
    val repository = koinInject<WorkspaceRepository>()
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val loadFailedText = stringResource(R.string.workspace_file_load_failed)
    val savedText = stringResource(R.string.workspace_file_saved)
    val saveFailedText = stringResource(R.string.workspace_file_save_failed)
    val editable = area == WorkspaceStorageArea.FILES
    val fileName = path.substringAfterLast('/').ifBlank { path }
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val supportsMarkdownPreview = extension in setOf("md", "markdown")
    val isSvg = extension == "svg"
    val supportsPreview = supportsMarkdownPreview || isSvg || extension in setOf("html", "htm")
    var showPreview by rememberSaveable(id, area, path) { mutableStateOf(supportsPreview) }

    // SVG 预览通过虚拟域名拦截器解析工作区存储区内的相对图片，不开 file:// 访问权限；
    // 远程工作区没有本地目录，拦截器会拒绝全部外部与本地子资源请求。
    val previewRootState by produceState<PreviewRootState>(
        initialValue = PreviewRootState.Loading,
        id,
        area,
        isSvg,
        showPreview,
    ) {
        if (isSvg && showPreview) {
            value = PreviewRootState.Loading
            value = PreviewRootState.Ready(id, area, repository.resolveAreaRootDirectory(id, area))
        } else {
            value = PreviewRootState.Loading
        }
    }

    // 不能用 rememberTextFieldState: 它会把全文存进 saved state Bundle, 大文件切后台时触发 TransactionTooLargeException (#1953).
    // 内容本就由下方 LaunchedEffect 从磁盘加载, 无需 saveable.
    val textState = remember(id, area, path) { TextFieldState() }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var loadedText by remember { mutableStateOf("") }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    val navController = LocalNavController.current
    val showLineNumbers = LocalSettings.current.displaySetting.workspaceEditorLineNumbers
    val currentText = textState.text.toString()
    val dirty = editable && !loading && loadError == null && currentText != loadedText
    val scrollState = rememberScrollState()
    var savedScroll by rememberSaveable(id, area, path) { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusRequester = remember { FocusRequester() }
    var editorFocused by remember { mutableStateOf(false) }
    var restoreImeOnResume by remember { mutableStateOf(false) }
    val currentEditorFocused by rememberUpdatedState(editorFocused)
    val currentShowPreview by rememberUpdatedState(showPreview)

    // 切到 Recents 时主动收起焦点和输入法；回来时若之前正在源码编辑，恢复焦点和输入法
    DisposableEffect(lifecycleOwner, focusManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    savedScroll = scrollState.value
                    restoreImeOnResume = !currentShowPreview && currentEditorFocused
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                }
                Lifecycle.Event.ON_RESUME -> scope.launch {
                    scrollState.scrollTo(savedScroll)
                    if (restoreImeOnResume && !currentShowPreview) {
                        restoreImeOnResume = false
                        focusRequester.requestFocus()
                        keyboardController?.show()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(loading) {
        if (!loading && loadError == null) {
            scrollState.scrollTo(savedScroll)
        }
    }

    LaunchedEffect(id, area, path) {
        loading = true
        loadError = null
        runCatching {
            repository.readTextForPreview(id, area, path)
        }.onSuccess { content ->
            loadedText = content
            textState.setTextAndPlaceCursorAtEnd(content)
            loading = false
        }.onFailure {
            loadError = it.message ?: loadFailedText
            loading = false
        }
    }

    fun save(onSaved: (() -> Unit)? = null) {
        if (saving) return
        saving = true
        val text = textState.text.toString()
        scope.launch {
            try {
                runCatching {
                    repository.writeText(
                        id = id,
                        path = path,
                        text = text,
                        overwrite = true,
                    )
                }.onSuccess {
                    loadedText = text
                    toaster.show(savedText, type = ToastType.Success)
                    onSaved?.invoke()
                }.onFailure {
                    toaster.show(it.message ?: saveFailedText, type = ToastType.Error)
                }
            } finally {
                saving = false
            }
        }
    }

    fun requestExit() {
        if (dirty) {
            showUnsavedDialog = true
        } else {
            navController.popBackStack()
        }
    }

    BackHandler(enabled = dirty) {
        showUnsavedDialog = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (dirty) "* $fileName" else fileName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                navigationIcon = { BackButton(onClick = ::requestExit) },
                actions = {
                    if (supportsPreview && !loading && loadError == null) {
                        TextButton(onClick = { showPreview = !showPreview }) {
                            Text(
                                stringResource(
                                    if (showPreview) R.string.workspace_file_source else R.string.workspace_file_preview
                                )
                            )
                        }
                    }
                    if (editable && !loading && loadError == null && (!showPreview || dirty)) {
                        TextButton(
                            onClick = { save() },
                            enabled = dirty && !saving,
                        ) {
                            Text(stringResource(R.string.common_save))
                        }
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        when {
            loading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }

            loadError != null -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
            ) {
                Text(
                    text = loadError ?: "",
                    color = MaterialTheme.colorScheme.error,
                )
            }

            showPreview -> when {
                supportsMarkdownPreview && currentText.length > MAX_MARKDOWN_PREVIEW_CHARS -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.workspace_markdown_too_large),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                supportsMarkdownPreview -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    item {
                        SelectableContent {
                            MarkdownBlock(
                                content = currentText,
                                modifier = Modifier.padding(16.dp),
                                imageModelResolver = { url ->
                                    rememberWorkspaceMarkdownImageModel(
                                        workspaceId = id,
                                        area = area,
                                        markdownPath = path,
                                        rawUrl = url,
                                    )
                                },
                            )
                        }
                    }
                }

                else -> WorkspaceWebPreview(
                    workspaceId = id,
                    area = area,
                    content = currentText,
                    isSvg = isSvg,
                    relativePath = path,
                    previewRootState = previewRootState,
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                )
            }

            else -> {
                val editorTextStyle = LocalTextStyle.current.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = JetbrainsMono,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                val logicalLineStarts = remember(currentText, showLineNumbers) {
                    if (showLineNumbers) computeLogicalLineStarts(currentText) else IntArray(0)
                }
                var textLayoutResult by remember(id, area, path) { mutableStateOf<TextLayoutResult?>(null) }

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding()
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    if (showLineNumbers) {
                        EditorLineNumberGutter(
                            logicalLineStarts = logicalLineStarts,
                            textLayoutResult = textLayoutResult,
                            scrollState = scrollState,
                            verticalPadding = EDITOR_VERTICAL_PADDING,
                            textStyle = editorTextStyle,
                        )
                    }
                    BasicTextField(
                        state = textState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .focusRequester(focusRequester)
                            .onFocusChanged { editorFocused = it.isFocused },
                        readOnly = !editable,
                        lineLimits = TextFieldLineLimits.MultiLine(),
                        scrollState = scrollState,
                        textStyle = editorTextStyle,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        onTextLayout = { getResult -> textLayoutResult = getResult() },
                        decorator = { innerTextField ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp, vertical = EDITOR_VERTICAL_PADDING),
                            ) {
                                innerTextField()
                            }
                        },
                    )
                }
            }
        }
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text(stringResource(R.string.workspace_file_unsaved_title)) },
            text = { Text(stringResource(R.string.workspace_file_unsaved_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        save {
                            showUnsavedDialog = false
                            navController.popBackStack()
                        }
                    },
                    enabled = !saving,
                ) {
                    Text(stringResource(R.string.common_save))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showUnsavedDialog = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    TextButton(
                        onClick = {
                            showUnsavedDialog = false
                            navController.popBackStack()
                        },
                        enabled = !saving,
                    ) {
                        Text(stringResource(R.string.workspace_file_unsaved_discard))
                    }
                }
            },
        )
    }
}

private sealed interface PreviewRootState {
    data object Loading : PreviewRootState
    data class Ready(
        val workspaceId: String,
        val area: WorkspaceStorageArea,
        val dir: File?,
    ) : PreviewRootState
}

@Composable
private fun WorkspaceWebPreview(
    workspaceId: String,
    area: WorkspaceStorageArea,
    content: String,
    isSvg: Boolean,
    relativePath: String,
    previewRootState: PreviewRootState,
    modifier: Modifier = Modifier,
) {
    // SVG 预览按静态图片看待：工作区文件是模型可写的，不能当可执行文档加载
    if (isSvg && content.length > MAX_SVG_PREVIEW_CHARS) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.workspace_preview_too_large),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }

    val readyRoot = (previewRootState as? PreviewRootState.Ready)
        ?.takeIf { it.workspaceId == workspaceId && it.area == area }
    if (isSvg && readyRoot == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val allowedRootDir = readyRoot?.dir
    val baseUrl = if (isSvg) {
        WorkspacePreviewGuard.buildBaseUrl(relativePath)
    } else {
        WorkspacePreviewGuard.PREVIEW_ORIGIN
    }

    // 始终关闭 file:// 与 content:// 访问：SVG 通过虚拟域名拦截器严格限制在当前存储区根目录内，
    // 并拒绝所有外部网络与导航跳转；HTML 保持脚本能力，但禁止访问本地文件与共享 domStorage。
    key(isSvg, allowedRootDir, baseUrl) {
        val state = rememberWebViewState(
            data = content,
            baseUrl = baseUrl,
            mimeType = if (isSvg) "image/svg+xml" else "text/html",
            settings = {
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
            },
            onInterceptRequest = { request ->
                if (isSvg) {
                    WorkspacePreviewGuard.interceptSvgRequest(allowedRootDir, request)
                } else {
                    WorkspacePreviewGuard.interceptHtmlRequest(request)
                }
            },
            onShouldOverrideUrlLoading = if (isSvg) {
                { true }
            } else {
                null
            },
        ).also { webViewState ->
            // 必须在组合期间就定死：AndroidView 的 update 会同步读这个字段并立即加载内容，
            // 放到 SideEffect 里就晚了一步，首帧仍可能执行 SVG 里的脚本
            if (isSvg) webViewState.javaScriptEnabled = false
        }
        WebView(state = state, modifier = modifier)
    }
}

/** SVG 预览上限，超过后只给提示，不把整份文件交给 WebView。 */
private const val MAX_SVG_PREVIEW_CHARS = 1_000_000

private val EDITOR_VERTICAL_PADDING = 12.dp

/** Markdown 预览上限，和 workspace 文件大小上限对齐；超过后保留源码入口。 */
private const val MAX_MARKDOWN_PREVIEW_CHARS = 512_000

/** 远程工作区 Markdown 相对图片缓存导出的单张上限。 */
private const val MAX_MARKDOWN_IMAGE_BYTES = 8L * 1024 * 1024

@Composable
private fun rememberWorkspaceMarkdownImageModel(
    workspaceId: String,
    area: WorkspaceStorageArea,
    markdownPath: String,
    rawUrl: String,
): String? {
    val workspaceRepository: WorkspaceRepository = koinInject()
    val context = LocalContext.current
    val resolved by produceState<String?>(
        initialValue = null,
        workspaceId,
        area,
        markdownPath,
        rawUrl,
    ) {
        val trimmedUrl = rawUrl.trim()
        val needsLayout = trimmedUrl.startsWith("/") && !trimmedUrl.startsWith("//")
        val layout = if (needsLayout) workspaceRepository.layout(workspaceId) else null
        val target = WorkspacePreviewGuard.resolveMarkdownImageTarget(
            rawUrl = rawUrl,
            area = area,
            markdownFilePath = markdownPath,
            layout = layout,
        )
        value = when (target) {
            is WorkspaceMarkdownImageTarget.RemoteUrl -> target.url
            WorkspaceMarkdownImageTarget.Blocked -> null
            is WorkspaceMarkdownImageTarget.AreaRelative -> {
                val rootDir = workspaceRepository.resolveAreaRootDirectory(workspaceId, target.area)
                if (rootDir != null) {
                    WorkspacePreviewGuard.resolveBoundedImageFile(rootDir, target.path)?.absolutePath
                } else {
                    exportRemoteMarkdownImageToCache(
                        workspaceRepository = workspaceRepository,
                        cacheDir = context.cacheDir,
                        workspaceId = workspaceId,
                        area = target.area,
                        path = target.path,
                    )?.absolutePath
                }
            }
        }
    }
    return resolved
}

private suspend fun exportRemoteMarkdownImageToCache(
    workspaceRepository: WorkspaceRepository,
    cacheDir: File,
    workspaceId: String,
    area: WorkspaceStorageArea,
    path: String,
): File? {
    var tempFile: File? = null
    return try {
        val size = workspaceRepository.fileSize(workspaceId, area, path)
        if (size <= 0L || size > MAX_MARKDOWN_IMAGE_BYTES) return null
        val dir = withContext(Dispatchers.IO) {
            File(cacheDir, "workspace_md_images").apply { mkdirs() }
        }
        val hash = sha256Hex("$workspaceId:${area.name}:$path")
        val ext = path.substringAfterLast('/', path).substringAfterLast('.', "").lowercase()
        val dest = File(dir, if (ext.isNotEmpty()) "$hash.$ext" else hash)
        withContext(Dispatchers.IO) {
            val tmp = File.createTempFile("$hash-", ".tmp", dir)
            tempFile = tmp
            BoundedOutputStream(tmp.outputStream(), MAX_MARKDOWN_IMAGE_BYTES).use { out ->
                workspaceRepository.exportFile(workspaceId, area, path, out)
            }
            try {
                Files.move(
                    tmp.toPath(),
                    dest.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    dest.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            tempFile = null
            dest
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } finally {
        tempFile?.let { stale ->
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { stale.delete() }
            }
        }
    }
}

private fun sha256Hex(input: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
