package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.URI

internal object WorkspacePreviewGuard {
    const val PREVIEW_HOST = "workspace-preview.invalid"
    const val PREVIEW_ORIGIN = "https://$PREVIEW_HOST/"

    private val ALLOWED_STATIC_MIMES = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "ico" to "image/x-icon",
        "avif" to "image/avif",
        "svg" to "image/svg+xml",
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
        if (allowedRootDir == null) return null
        if (!scheme.equals("https", ignoreCase = true)) return null
        if (!host.equals(PREVIEW_HOST, ignoreCase = true)) return null
        val path = decodedPath ?: return null
        if (path.contains('\u0000') || path.contains('\\')) return null

        val segments = path.removePrefix("/").split('/')
        if (segments.isEmpty() || segments.any { it.isEmpty() || it == "." || it == ".." }) {
            return null
        }

        val canonicalRoot = runCatching { allowedRootDir.canonicalFile }.getOrNull() ?: return null
        if (!canonicalRoot.isDirectory) return null

        val target = runCatching {
            File(canonicalRoot, segments.joinToString("/")).canonicalFile
        }.getOrNull() ?: return null

        val rootPrefix = "${canonicalRoot.path}${File.separator}"
        if (!target.path.startsWith(rootPrefix)) return null
        if (!target.isFile) return null

        val mimeType = ALLOWED_STATIC_MIMES[target.extension.lowercase()] ?: return null
        return ResolvedPreviewAsset(file = target, mimeType = mimeType)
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
