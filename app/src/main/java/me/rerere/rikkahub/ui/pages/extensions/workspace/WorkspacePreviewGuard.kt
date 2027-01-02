package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceStorageArea
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal object WorkspacePreviewGuard {
    const val PREVIEW_HOST = "workspace-preview.invalid"
    const val PREVIEW_ORIGIN = "https://$PREVIEW_HOST/"

    private val SCHEME_REGEX = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")

    private val IMAGE_STATIC_MIMES = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "ico" to "image/x-icon",
        "avif" to "image/avif",
        "svg" to "image/svg+xml",
    )

    private val ALLOWED_IMAGE_EXTENSIONS = IMAGE_STATIC_MIMES.keys + setOf("heic", "heif")

    private val ALLOWED_STATIC_MIMES = IMAGE_STATIC_MIMES + mapOf(
        "css" to "text/css",
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "woff" to "font/woff",
        "woff2" to "font/woff2",
    )

    /**
     * 为工作区预览文件构造虚拟 baseUrl，保留相对目录结构以解析同目录或工作区内相对路径，
     * 避免给 WebView 打开 file:// 访问权限。
     */
    fun buildBaseUrl(relativeFilePath: String): String {
        val segments = relativeFilePath
            .replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .dropLast(1)
        if (segments.isEmpty()) return PREVIEW_ORIGIN
        val encodedPath = segments.joinToString(separator = "/", prefix = "/", postfix = "/") { segment ->
            URI(null, null, "/$segment", null).rawPath.removePrefix("/")
        }
        return "https://$PREVIEW_HOST$encodedPath"
    }

    /**
     * 将虚拟域名下的请求路径解析到 [allowedRootDir] 内部的真实文件。
     * 任何非白名单协议/域名、路径穿越、软链接逃逸或非允许的静态资源类型均返回 null。
     */
    fun resolveStaticAsset(
        allowedRootDir: File?,
        scheme: String?,
        host: String?,
        decodedPath: String?,
    ): ResolvedPreviewAsset? {
        if (!scheme.equals("https", ignoreCase = true)) return null
        if (!host.equals(PREVIEW_HOST, ignoreCase = true)) return null
        val relativePath = decodedPath?.removePrefix("/") ?: return null
        val target = resolveBoundedFile(allowedRootDir, relativePath) ?: return null
        val mimeType = ALLOWED_STATIC_MIMES[target.extension.lowercase()] ?: return null
        return ResolvedPreviewAsset(file = target, mimeType = mimeType)
    }

    /**
     * 解析工作区 Markdown 中的图片引用，区分远程 URL、工作区当前存储区内相对路径与被拦截的危险/越界引用。
     *
     * - 放行 `http://`、`https://`、`//...` 与 `data:image/...`；
     * - 拒绝 `file://`、`content://`、其他未知协议、含 `..` 的绝对路径、跨存储区访问、
     *   越出存储区根目录的相对 `..`、非法 UTF-8 百分号编码、NUL 字节与非图片扩展名；
     * - 相对路径基于 [markdownFilePath] 所在目录在 [area] 内解析；
     * - `/` 开头的绝对路径通过 [layout] 映射回 [area]（无 layout 或落在其他存储区时拒绝）。
     */
    fun resolveMarkdownImageTarget(
        rawUrl: String,
        area: WorkspaceStorageArea,
        markdownFilePath: String,
        layout: WorkspaceLayout?,
    ): WorkspaceMarkdownImageTarget {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || '\u0000' in trimmed) return WorkspaceMarkdownImageTarget.Blocked

        val schemeMatch = SCHEME_REGEX.find(trimmed)
        if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase()
            return when {
                scheme == "http" || scheme == "https" -> WorkspaceMarkdownImageTarget.RemoteUrl(trimmed)
                scheme == "data" && trimmed.startsWith("data:image/", ignoreCase = true) ->
                    WorkspaceMarkdownImageTarget.RemoteUrl(trimmed)
                else -> WorkspaceMarkdownImageTarget.Blocked
            }
        }

        if (trimmed.startsWith("//")) {
            return WorkspaceMarkdownImageTarget.RemoteUrl("https:$trimmed")
        }

        val pathPart = trimmed.substringBefore('#').substringBefore('?')
        if (pathPart.isEmpty() || '\\' in pathPart) return WorkspaceMarkdownImageTarget.Blocked
        val decoded = decodePercentPath(pathPart) ?: return WorkspaceMarkdownImageTarget.Blocked
        if (decoded.isEmpty() || '\u0000' in decoded || '\\' in decoded) {
            return WorkspaceMarkdownImageTarget.Blocked
        }

        val resolvedLocation = if (decoded.startsWith("/")) {
            // 绝对路径直接拒绝 `..` 段，并要求映射结果仍位于当前存储区内
            if (decoded.split('/').any { it == ".." }) return WorkspaceMarkdownImageTarget.Blocked
            resolveAbsoluteWorkspaceLocation(decoded, layout)
                ?.takeIf { it.area == area && it.path.isNotEmpty() }
                ?: return WorkspaceMarkdownImageTarget.Blocked
        } else {
            val relative = resolveRelativeWithinArea(markdownFilePath, decoded)
                ?: return WorkspaceMarkdownImageTarget.Blocked
            WorkspaceLocation(area = area, path = relative)
        }

        if (!isAllowedImageExtension(resolvedLocation.path)) {
            return WorkspaceMarkdownImageTarget.Blocked
        }
        return WorkspaceMarkdownImageTarget.AreaRelative(
            area = resolvedLocation.area,
            path = resolvedLocation.path,
        )
    }

    /**
     * 将存储区相对路径解析为受 [allowedRootDir] 边界保护的本地图片文件。
     * 经过 `canonicalFile` 校验，阻断任何路径穿越或软链接逃逸，且仅放行图片扩展名。
     */
    fun resolveBoundedImageFile(
        allowedRootDir: File?,
        relativePath: String,
    ): File? {
        if (!isAllowedImageExtension(relativePath)) return null
        return resolveBoundedFile(allowedRootDir, relativePath)
    }

    private fun resolveBoundedFile(
        allowedRootDir: File?,
        relativePath: String,
    ): File? {
        if (allowedRootDir == null || relativePath.isEmpty()) return null
        if ('\u0000' in relativePath || '\\' in relativePath) return null
        val segments = relativePath.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null

        val canonicalRoot = runCatching { allowedRootDir.canonicalFile }.getOrNull() ?: return null
        if (!canonicalRoot.isDirectory) return null

        val target = runCatching {
            File(canonicalRoot, segments.joinToString("/")).canonicalFile
        }.getOrNull() ?: return null

        val rootPrefix = "${canonicalRoot.path}${File.separator}"
        if (!target.path.startsWith(rootPrefix)) return null
        if (!target.isFile) return null
        return target
    }

    private fun resolveRelativeWithinArea(markdownFilePath: String, relativeImagePath: String): String? {
        val baseSegments = ArrayDeque<String>()
        markdownFilePath
            .replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .dropLast(1)
            .forEach { baseSegments.addLast(it) }

        for (segment in relativeImagePath.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    if (baseSegments.isEmpty()) return null
                    baseSegments.removeLast()
                }
                else -> baseSegments.addLast(segment)
            }
        }
        if (baseSegments.isEmpty()) return null
        return baseSegments.joinToString("/")
    }

    private fun isAllowedImageExtension(path: String): Boolean {
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext.isNotEmpty() && ext in ALLOWED_IMAGE_EXTENSIONS
    }

    private fun decodePercentPath(raw: String): String? {
        if ('%' !in raw) return raw
        val out = ByteArrayOutputStream(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '%') {
                if (i + 2 >= raw.length) return null
                val hi = raw[i + 1].digitToIntOrNull(16) ?: return null
                val lo = raw[i + 2].digitToIntOrNull(16) ?: return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                out.write(ch.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching {
            decoder.decode(ByteBuffer.wrap(out.toByteArray())).toString()
        }.getOrNull()
    }

    fun isForbiddenHtmlScheme(scheme: String?): Boolean =
        scheme.equals("file", ignoreCase = true) || scheme.equals("content", ignoreCase = true)

    fun interceptSvgRequest(
        allowedRootDir: File?,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val uri = request.url
        if (uri.scheme.equals("data", ignoreCase = true)) {
            return null
        }
        val resolved = resolveStaticAsset(
            allowedRootDir = allowedRootDir,
            scheme = uri.scheme,
            host = uri.host,
            decodedPath = uri.path,
        ) ?: return forbiddenResponse()

        val encoding = if (resolved.mimeType.startsWith("text/") || resolved.mimeType.endsWith("xml")) {
            "UTF-8"
        } else {
            null
        }
        return runCatching {
            WebResourceResponse(
                resolved.mimeType,
                encoding,
                200,
                "OK",
                mapOf("X-Content-Type-Options" to "nosniff"),
                FileInputStream(resolved.file),
            )
        }.getOrElse { forbiddenResponse() }
    }

    fun interceptHtmlRequest(request: WebResourceRequest): WebResourceResponse? {
        if (isForbiddenHtmlScheme(request.url.scheme)) {
            return forbiddenResponse()
        }
        return null
    }

    private fun forbiddenResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Forbidden",
        mapOf("X-Content-Type-Options" to "nosniff"),
        ByteArrayInputStream(ByteArray(0)),
    )
}

internal data class ResolvedPreviewAsset(
    val file: File,
    val mimeType: String,
)

internal sealed interface WorkspaceMarkdownImageTarget {
    data class RemoteUrl(val url: String) : WorkspaceMarkdownImageTarget
    data class AreaRelative(val area: WorkspaceStorageArea, val path: String) : WorkspaceMarkdownImageTarget
    data object Blocked : WorkspaceMarkdownImageTarget
}

/** 限制写入上限的包装流，防止远端文件在 `fileSize` 检查与实际下载之间膨胀撑爆缓存。 */
internal class BoundedOutputStream(
    private val delegate: OutputStream,
    private val maxBytes: Long,
) : OutputStream() {
    private var written: Long = 0L

    override fun write(b: Int) {
        checkCapacity(1)
        delegate.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || off > b.size - len) {
            throw IndexOutOfBoundsException("Invalid slice: off=$off, len=$len, size=${b.size}")
        }
        if (len == 0) return
        checkCapacity(len.toLong())
        delegate.write(b, off, len)
    }

    private fun checkCapacity(additional: Long) {
        written += additional
        if (written > maxBytes) {
            throw IOException("Preview image exceeds maximum size ($maxBytes bytes)")
        }
    }

    override fun flush() = delegate.flush()

    override fun close() = delegate.close()
}
