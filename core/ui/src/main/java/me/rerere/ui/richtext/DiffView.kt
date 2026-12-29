package me.rerere.ui.richtext

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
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
 * 横向滚动模式仍需要避免超长单行把内容宽度推到 Compose Constraints 的 18 位上限之外；换行模式
 * 也需要避免单行折成大量视觉行。显示层截断既避免崩溃，也让这种行至少还能看。
 * 2000 字符在 11sp 等宽字体、4x 密度、2x 字体缩放下仍远低于 262143px。
 */
internal const val MAX_DIFF_LINE_CHARS = 2000

/** 截断超长 diff 行，保留可读的前缀并加省略号。 */
internal fun truncateDiffLine(line: String, maxChars: Int = MAX_DIFF_LINE_CHARS): String =
    if (line.length <= maxChars) line else line.take(maxChars) + "…"

private val DiffRowPadding = 8.dp
private val DiffGutterGap = 6.dp
private val DiffGutterTrailingGap = 8.dp
private val DiffLineHeight = 16.sp

private data class DiffGutterMetrics(
    val oldWidth: Dp,
    val newWidth: Dp,
    val markerWidth: Dp,
    val gap: Dp,
    val trailingGap: Dp,
    val lineHeight: Dp,
) {
    val hasOld: Boolean get() = oldWidth.value > 0f
    val hasNew: Boolean get() = newWidth.value > 0f
    val hasMarker: Boolean get() = markerWidth.value > 0f

    val totalWidth: Dp
        get() {
            var width = 0.dp
            var columns = 0
            if (hasOld) {
                width += oldWidth
                columns++
            }
            if (hasNew) {
                width += newWidth
                columns++
            }
            if (hasMarker) {
                width += markerWidth
                columns++
            }
            if (columns > 1) width += gap * (columns - 1).toFloat()
            if (columns > 0) width += trailingGap
            return width
        }
}

/**
 * 渲染 unified diff 文本，行号、增删标记和代码分列展示，纵向滚动由调用方容器提供。
 *
 * 行号与 +/- 标记画在 Canvas 上，不进入文本选择；每行只有代码正文是可选择的 Text，复制结果
 * 不包含行号或 diff 标记。`autoWrap` 打开时在可用宽度内折行，否则由代码列横向滚动。
 *
 * @param maxLines 最多渲染的正文行数，超出部分折叠为一行提示
 * @param autoWrap true 时按可用宽度折行，false 时保持横向滚动
 * @param showLineNumbers 是否显示旧/新行号；审批前基于参数片段生成的 diff 不应把片段行号当成
 * 文件行号，可传 false
 */
@Composable
fun DiffView(
    diff: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    autoWrap: Boolean = false,
    showLineNumbers: Boolean = true,
) {
    val parsed = remember(diff) { parseUnifiedDiff(diff) }
    val displayEntries = remember(parsed, maxLines) {
        if (maxLines >= parsed.lineCount) {
            parsed.entries
        } else {
            val shown = mutableListOf<DiffEntry>()
            var shownLines = 0
            parsed.entries.forEach { entry ->
                if (shownLines >= maxLines) return@forEach
                shown += entry
                if (entry is DiffEntry.Line) shownLines++
            }
            shown
        }
    }
    val hiddenLines = parsed.lineCount - displayEntries.count { it is DiffEntry.Line }

    val baseTextStyle = LocalTextStyle.current
    val codeStyle = remember(baseTextStyle) {
        baseTextStyle.merge(
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = DiffLineHeight,
            )
        )
    }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val metrics = remember(displayEntries, codeStyle, textMeasurer, density, showLineNumbers) {
        measureGutterMetrics(displayEntries, codeStyle, textMeasurer, density, showLineNumbers)
    }
    val maxContentWidth = remember(displayEntries, codeStyle, textMeasurer, density, autoWrap) {
        if (autoWrap) {
            0.dp
        } else {
            val maxPx = displayEntries
                .asSequence()
                .filterIsInstance<DiffEntry.Line>()
                .maxOfOrNull { entry ->
                    textMeasurer.measure(
                        text = entry.content,
                        style = codeStyle,
                        softWrap = false,
                        maxLines = 1,
                    ).size.width
                } ?: 0
            with(density) { maxPx.toDp() } + 1.dp
        }
    }
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(vertical = 4.dp),
    ) {
        SelectionContainer {
            Column(modifier = Modifier.fillMaxWidth()) {
                displayEntries.fastForEach { entry ->
                    when (entry) {
                        is DiffEntry.Line -> DiffLineRow(
                            entry = entry,
                            autoWrap = autoWrap,
                            metrics = metrics,
                            codeStyle = codeStyle,
                            textMeasurer = textMeasurer,
                            scrollState = scrollState,
                            maxContentWidth = maxContentWidth,
                        )
                        is DiffEntry.HunkGap -> DiffHunkGap()
                        is DiffEntry.Note -> DiffNoteRow(
                            text = entry.text,
                            metrics = metrics,
                            codeStyle = codeStyle,
                            textMeasurer = textMeasurer,
                        )
                    }
                }
            }
        }
        if (hiddenLines > 0) {
            Text(
                text = "… +$hiddenLines lines",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = DiffLineHeight,
                modifier = Modifier.padding(horizontal = DiffRowPadding),
            )
        }
    }
}

private fun measureGutterMetrics(
    entries: List<DiffEntry>,
    style: TextStyle,
    textMeasurer: TextMeasurer,
    density: Density,
    showLineNumbers: Boolean,
): DiffGutterMetrics {
    val lines = entries.filterIsInstance<DiffEntry.Line>()
    val oldDigits = if (showLineNumbers) {
        lines.mapNotNull { it.oldLine }.maxOrNull()?.toString()?.length ?: 0
    } else {
        0
    }
    val newDigits = if (showLineNumbers) {
        lines.mapNotNull { it.newLine }.maxOrNull()?.toString()?.length ?: 0
    } else {
        0
    }
    val hasMarker = lines.any { it.kind != DiffLineKind.CONTEXT }
    val digitPx = textMeasurer.measure(
        text = "0",
        style = style,
        softWrap = false,
        maxLines = 1,
    ).size.width
    val markerPx = textMeasurer.measure(
        text = "+",
        style = style,
        softWrap = false,
        maxLines = 1,
    ).size.width
    return with(density) {
        DiffGutterMetrics(
            oldWidth = digitPx.toDp() * oldDigits.toFloat(),
            newWidth = digitPx.toDp() * newDigits.toFloat(),
            markerWidth = if (hasMarker) markerPx.toDp() else 0.dp,
            gap = DiffGutterGap,
            trailingGap = DiffGutterTrailingGap,
            lineHeight = style.lineHeight.toDp(),
        )
    }
}

@Composable
private fun DiffLineRow(
    entry: DiffEntry.Line,
    autoWrap: Boolean,
    metrics: DiffGutterMetrics,
    codeStyle: TextStyle,
    textMeasurer: TextMeasurer,
    scrollState: ScrollState,
    maxContentWidth: Dp,
) {
    val colorScheme = MaterialTheme.colorScheme
    val background = when (entry.kind) {
        DiffLineKind.ADDED -> DiffAddedColor.copy(alpha = 0.12f)
        DiffLineKind.REMOVED -> DiffRemovedColor.copy(alpha = 0.12f)
        DiffLineKind.CONTEXT -> Color.Transparent
    }
    val numberColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val markerColor = when (entry.kind) {
        DiffLineKind.ADDED -> DiffAddedColor
        DiffLineKind.REMOVED -> DiffRemovedColor
        DiffLineKind.CONTEXT -> Color.Transparent
    }
    val numberStyle = remember(codeStyle, numberColor) {
        codeStyle.copy(color = numberColor, fontSize = 10.sp)
    }
    val markerStyle = remember(codeStyle, markerColor) {
        codeStyle.copy(color = markerColor)
    }
    val oldNumber = remember(entry.oldLine, numberStyle, textMeasurer) {
        entry.oldLine?.let {
            textMeasurer.measure(it.toString(), numberStyle, softWrap = false, maxLines = 1)
        }
    }
    val newNumber = remember(entry.newLine, numberStyle, textMeasurer) {
        entry.newLine?.let {
            textMeasurer.measure(it.toString(), numberStyle, softWrap = false, maxLines = 1)
        }
    }
    val marker = remember(entry.kind, markerStyle, textMeasurer) {
        val text = when (entry.kind) {
            DiffLineKind.ADDED -> "+"
            DiffLineKind.REMOVED -> "-"
            DiffLineKind.CONTEXT -> null
        }
        text?.let { textMeasurer.measure(it, markerStyle, softWrap = false, maxLines = 1) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .padding(horizontal = DiffRowPadding),
        verticalAlignment = Alignment.Top,
    ) {
        Canvas(
            modifier = Modifier
                .width(metrics.totalWidth)
                .height(metrics.lineHeight),
        ) {
            drawGutter(metrics, oldNumber, newNumber, marker)
        }
        if (autoWrap) {
            Text(
                text = entry.content,
                color = colorScheme.onSurface,
                style = codeStyle,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = metrics.lineHeight),
            )
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(scrollState),
            ) {
                Text(
                    text = entry.content,
                    color = colorScheme.onSurface,
                    style = codeStyle,
                    softWrap = false,
                    modifier = Modifier
                        .width(maxContentWidth)
                        .heightIn(min = metrics.lineHeight),
                )
            }
        }
    }
}

private fun DrawScope.drawGutter(
    metrics: DiffGutterMetrics,
    oldNumber: TextLayoutResult?,
    newNumber: TextLayoutResult?,
    marker: TextLayoutResult?,
) {
    var x = 0f
    if (metrics.hasOld) {
        oldNumber?.let { layout ->
            drawText(
                layout,
                topLeft = Offset(x + metrics.oldWidth.toPx() - layout.size.width, 0f),
            )
        }
        x += metrics.oldWidth.toPx() + metrics.gap.toPx()
    }
    if (metrics.hasNew) {
        newNumber?.let { layout ->
            drawText(
                layout,
                topLeft = Offset(x + metrics.newWidth.toPx() - layout.size.width, 0f),
            )
        }
        x += metrics.newWidth.toPx() + metrics.gap.toPx()
    }
    if (metrics.hasMarker) {
        marker?.let { layout ->
            drawText(layout, topLeft = Offset(x, 0f))
        }
    }
}

@Composable
private fun DiffHunkGap() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DiffRowPadding, vertical = 4.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)),
    )
}

@Composable
private fun DiffNoteRow(
    text: String,
    metrics: DiffGutterMetrics,
    codeStyle: TextStyle,
    textMeasurer: TextMeasurer,
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    val style = remember(codeStyle, color) {
        codeStyle.copy(color = color, fontSize = 10.sp)
    }
    val layout = remember(text, style, textMeasurer) {
        textMeasurer.measure(text, style, softWrap = false, maxLines = 1)
    }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.lineHeight)
            .padding(horizontal = DiffRowPadding),
    ) {
        drawText(
            layout,
            topLeft = Offset(metrics.totalWidth.toPx(), 0f),
        )
    }
}
