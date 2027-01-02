package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 统计文本中每个逻辑行的起始字符偏移量（至少包含第 1 行的偏移 0）。
 * 兼容 LF 与 CRLF（仅按 `\n` 切分，与 Compose 文本排版一致）。
 */
internal fun computeLogicalLineStarts(text: CharSequence): IntArray {
    var count = 1
    for (i in 0 until text.length) {
        if (text[i] == '\n') count++
    }
    val starts = IntArray(count)
    starts[0] = 0
    var idx = 1
    for (i in 0 until text.length) {
        if (text[i] == '\n') {
            starts[idx++] = i + 1
        }
    }
    return starts
}

/**
 * 给定视口可见字符偏移区间 [firstVisibleCharOffset]..[lastVisibleCharOffset]，
 * 通过二分查找定位需要检查绘制的逻辑行索引区间（左闭右闭）。
 *
 * 首行向左包含紧邻的逻辑行起点，避免软换行续行处于视口顶部时漏掉所属逻辑行。
 */
internal fun findVisibleLogicalLineRange(
    lineStarts: IntArray,
    firstVisibleCharOffset: Int,
    lastVisibleCharOffset: Int,
): IntRange {
    if (lineStarts.isEmpty()) return IntRange.EMPTY
    val clampedFirst = firstVisibleCharOffset.coerceAtLeast(0)
    val clampedLast = lastVisibleCharOffset.coerceAtLeast(clampedFirst)
    val firstLine = findFloorIndex(lineStarts, clampedFirst)
    val lastLine = findFloorIndex(lineStarts, clampedLast)
    return firstLine..lastLine
}

private fun findFloorIndex(sorted: IntArray, target: Int): Int {
    var low = 0
    var high = sorted.lastIndex
    var result = 0
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (sorted[mid] <= target) {
            result = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return result
}

/** 行号栏至少按 2 位数预留宽度，避免 9 → 10 行时频繁跳宽。 */
internal fun gutterDigitCount(lineCount: Int): Int =
    maxOf(2, lineCount.coerceAtLeast(1).toString().length)

private const val GUTTER_MEASURER_CACHE_SIZE = 128

/**
 * 工作区文本编辑器左侧行号栏。
 *
 * 依据 [TextLayoutResult] 定位每个逻辑行首字符对应的视觉行纵坐标，
 * 软换行时只在该逻辑行的首视觉行绘制行号；在 DrawScope 中读取 [scrollState]，
 * 滚动期间不触发重组。
 */
@Composable
internal fun EditorLineNumberGutter(
    logicalLineStarts: IntArray,
    textLayoutResult: TextLayoutResult?,
    scrollState: ScrollState,
    verticalPadding: Dp,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer(cacheSize = GUTTER_MEASURER_CACHE_SIZE)
    val numberColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    val gutterStyle = remember(textStyle, numberColor) {
        textStyle.copy(color = numberColor)
    }
    val horizontalPadding = 8.dp
    val digitCount = gutterDigitCount(logicalLineStarts.size)
    val sampleWidthPx = remember(textMeasurer, gutterStyle, digitCount) {
        textMeasurer.measure("8".repeat(digitCount), style = gutterStyle).size.width
    }
    val gutterWidth = with(density) { sampleWidthPx.toDp() } + horizontalPadding * 2

    Box(
        modifier = modifier
            .width(gutterWidth)
            .fillMaxHeight()
            .background(containerColor),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = verticalPadding)
                .clipToBounds(),
        ) {
            val layout = textLayoutResult ?: return@Canvas
            val scrollY = scrollState.value.toFloat()
            val viewportHeight = size.height
            if (viewportHeight <= 0f) return@Canvas

            val layoutLength = layout.layoutInput.text.length
            val firstVisualLine = layout.getLineForVerticalPosition(scrollY.coerceAtLeast(0f))
            val lastVisualLine = layout.getLineForVerticalPosition((scrollY + viewportHeight).coerceAtLeast(0f))
            val firstCharOffset = layout.getLineStart(firstVisualLine)
            val lastCharOffset = layout.getLineEnd(lastVisualLine, visibleEnd = false)
            val visibleLines = findVisibleLogicalLineRange(
                lineStarts = logicalLineStarts,
                firstVisibleCharOffset = firstCharOffset,
                lastVisibleCharOffset = lastCharOffset,
            )
            val rightPadPx = horizontalPadding.toPx()

            for (lineIndex in visibleLines) {
                val startOffset = logicalLineStarts[lineIndex]
                if (startOffset > layoutLength) break
                val visualLine = layout.getLineForOffset(startOffset)
                val lineTop = layout.getLineTop(visualLine) - scrollY
                val lineBottom = layout.getLineBottom(visualLine) - scrollY
                if (lineBottom < 0f || lineTop > viewportHeight) continue

                val measured = textMeasurer.measure(
                    text = (lineIndex + 1).toString(),
                    style = gutterStyle,
                )
                val x = (size.width - rightPadPx - measured.size.width).coerceAtLeast(0f)
                val y = lineTop + (lineBottom - lineTop - measured.size.height) / 2f
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(x = x, y = y),
                )
            }
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 1.dp.toPx()
            drawLine(
                color = dividerColor,
                start = Offset(size.width - strokePx / 2f, 0f),
                end = Offset(size.width - strokePx / 2f, size.height),
                strokeWidth = strokePx,
            )
        }
    }
}
