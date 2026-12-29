package me.rerere.ui.richtext

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEach

val DiffAddedColor = Color(0xFF4CAF50)
val DiffRemovedColor = Color(0xFFEF5350)

/** unified diff 的增删行数统计 */
data class DiffStats(val additions: Int, val deletions: Int)

fun parseDiffStats(diff: String): DiffStats {
    var additions = 0
    var deletions = 0
    diff.lineSequence().forEach { line ->
        when {
            line.startsWith("+++") || line.startsWith("---") -> {}
            line.startsWith("+") -> additions++
            line.startsWith("-") -> deletions++
        }
    }
    return DiffStats(additions, deletions)
}

/**
 * 单行 diff 最多渲染这么多字符。
 *
 * 横向滚动模式用 `Modifier.width(IntrinsicSize.Max)` 让每行的背景铺满最宽的一行，横向滚动由
 * 外层提供。Intrinsic 宽度最终会变成 `Constraints` 的 maxWidth，而 Compose 的 Constraints 只有
 * 18 位，超过 262143px 会直接抛 `IllegalArgumentException`；压缩过的 JS、base64、超长 JSON 单行
 * 很容易越过这个上限。换行模式不使用 IntrinsicSize，但同样保留截断，避免单行折成大量视觉行。
 * 显示层截断既避免崩溃，也让这种行至少还能看。
 * 2000 字符在 11sp 等宽字体、4x 密度、2x 字体缩放下仍远低于 262143px。
 */
internal const val MAX_DIFF_LINE_CHARS = 2000

/** 截断超长 diff 行，保留可读的前缀并加省略号。 */
internal fun truncateDiffLine(line: String, maxChars: Int = MAX_DIFF_LINE_CHARS): String =
    if (line.length <= maxChars) line else line.take(maxChars) + "…"

/** 是否是带 `+`/`-`/空格前缀的 diff 正文行（而不是文件头、hunk 头或无换行提示）。 */
internal fun diffLineHasPrefix(line: String): Boolean = when {
    line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") -> false
    line.startsWith("+") || line.startsWith("-") || line.startsWith(" ") -> true
    else -> false
}

/**
 * 渲染 unified diff 文本, 按行前缀着色; 纵向滚动由调用方容器提供
 *
 * @param maxLines 最多渲染的行数, 超出部分折叠为一行提示
 * @param showFileHeader 是否渲染开头的 `---`/`+++` 文件头
 * @param autoWrap true 时按可用宽度折行，并把 `+`/`-`/空格前缀留在固定宽度的悬挂缩进列；
 * false 时保持横向滚动，由最宽一行决定内容宽度
 */
@Composable
fun DiffView(
    diff: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    showFileHeader: Boolean = true,
    autoWrap: Boolean = false,
) {
    val allLines = remember(diff, showFileHeader) {
        val lines = diff.lines()
        if (!showFileHeader && lines.size >= 2 &&
            lines[0].startsWith("---") && lines[1].startsWith("+++")
        ) {
            lines.drop(2)
        } else {
            lines
        }
    }
    val lines = remember(allLines, maxLines) { allLines.take(maxLines) }
    val truncated = allLines.size - lines.size
    val baseTextStyle = LocalTextStyle.current
    val codeStyle = remember(baseTextStyle) {
        baseTextStyle.merge(
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        )
    }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    // 用实际的等宽字形宽度算悬挂缩进，避免把字体或字体缩放写死
    val prefixIndent = remember(textMeasurer, codeStyle, density) {
        val widthPx = textMeasurer.measure(
            text = "+",
            style = codeStyle,
            softWrap = false,
            maxLines = 1,
        ).size.width
        with(density) { widthPx.toSp() }
    }
    val scrollState = rememberScrollState()
    val widthModifier = if (autoWrap) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.horizontalScroll(scrollState).width(IntrinsicSize.Max)
    }

    SelectionContainer {
        Column(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .then(widthModifier)
                .padding(vertical = 4.dp),
        ) {
            lines.fastForEach { line ->
                DiffLine(
                    line = truncateDiffLine(line),
                    autoWrap = autoWrap,
                    prefixIndent = prefixIndent,
                    codeStyle = codeStyle,
                )
            }
            if (truncated > 0) {
                Text(
                    text = "… +$truncated lines",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun DiffLine(
    line: String,
    autoWrap: Boolean,
    prefixIndent: TextUnit,
    codeStyle: TextStyle,
) {
    val (textColor, background) = when {
        line.startsWith("+++") || line.startsWith("---") ->
            MaterialTheme.colorScheme.onSurfaceVariant to Color.Transparent

        line.startsWith("@@") ->
            MaterialTheme.colorScheme.primary to Color.Transparent

        line.startsWith("+") ->
            DiffAddedColor to DiffAddedColor.copy(alpha = 0.12f)

        line.startsWith("-") ->
            DiffRemovedColor to DiffRemovedColor.copy(alpha = 0.12f)

        else ->
            MaterialTheme.colorScheme.onSurface to Color.Transparent
    }
    Text(
        text = line.ifEmpty { " " },
        color = textColor,
        style = codeStyle.copy(
            textIndent = if (autoWrap && diffLineHasPrefix(line)) {
                TextIndent(restLine = prefixIndent)
            } else {
                TextIndent(restLine = 0.sp)
            }
        ),
        softWrap = autoWrap,
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .padding(horizontal = 8.dp),
    )
}
