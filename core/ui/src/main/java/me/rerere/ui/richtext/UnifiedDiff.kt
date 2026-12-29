package me.rerere.ui.richtext

internal enum class DiffLineKind { CONTEXT, ADDED, REMOVED }

internal sealed interface DiffEntry {
    data class Line(
        val kind: DiffLineKind,
        val oldLine: Int?,
        val newLine: Int?,
        val content: String,
    ) : DiffEntry

    data class HunkGap(val header: String) : DiffEntry

    data class Note(val text: String) : DiffEntry
}

internal data class ParsedDiff(val entries: List<DiffEntry>) {
    val lineCount: Int get() = entries.count { it is DiffEntry.Line }
}

private val HUNK_HEADER = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@.*$""")

internal fun parseUnifiedDiff(
    diff: String,
    maxLineChars: Int = MAX_DIFF_LINE_CHARS,
): ParsedDiff {
    if (diff.isEmpty()) return ParsedDiff(emptyList())

    val entries = mutableListOf<DiffEntry>()
    var hunkSeen = false
    var inHunk = false
    var oldLine = 0
    var newLine = 0
    var oldRemaining = 0
    var newRemaining = 0

    for (line in diff.lineSequence()) {
        val header = HUNK_HEADER.matchEntire(line)
        if (header != null) {
            val oldStart = header.groupValues[1].toInt()
            val oldCount = header.groupValues[2].toIntOrNull() ?: 1
            val newStart = header.groupValues[3].toInt()
            val newCount = header.groupValues[4].toIntOrNull() ?: 1
            if (hunkSeen) entries += DiffEntry.HunkGap(line)
            hunkSeen = true
            inHunk = true
            oldLine = oldStart
            newLine = newStart
            oldRemaining = oldCount
            newRemaining = newCount
            continue
        }

        if (line.startsWith("@@")) {
            inHunk = false
            continue
        }

        if (inHunk) {
            when {
                line.startsWith("\\") -> entries += DiffEntry.Note(line)
                line.startsWith("+") && newRemaining > 0 -> {
                    entries += DiffEntry.Line(
                        kind = DiffLineKind.ADDED,
                        oldLine = null,
                        newLine = newLine,
                        content = truncateDiffLine(line.substring(1), maxLineChars),
                    )
                    newLine++
                    newRemaining--
                }
                line.startsWith("-") && oldRemaining > 0 -> {
                    entries += DiffEntry.Line(
                        kind = DiffLineKind.REMOVED,
                        oldLine = oldLine,
                        newLine = null,
                        content = truncateDiffLine(line.substring(1), maxLineChars),
                    )
                    oldLine++
                    oldRemaining--
                }
                line.startsWith(" ") && oldRemaining > 0 && newRemaining > 0 -> {
                    entries += DiffEntry.Line(
                        kind = DiffLineKind.CONTEXT,
                        oldLine = oldLine,
                        newLine = newLine,
                        content = truncateDiffLine(line.substring(1), maxLineChars),
                    )
                    oldLine++
                    newLine++
                    oldRemaining--
                    newRemaining--
                }
                else -> inHunk = false
            }
            if (inHunk && oldRemaining == 0 && newRemaining == 0) inHunk = false
            continue
        }

        // hunk 之后的 "\ No newline at end of file" 仍属于这段 diff 的提示
        if (line.startsWith("\\")) {
            entries += DiffEntry.Note(line)
        }
    }

    if (!hunkSeen) {
        // 不是带 hunk 头的 unified diff 时保持可读，退回逐行文本，不伪造行号
        val rawLines = diff.lines()
        val lines = if (rawLines.lastOrNull().isNullOrEmpty() && diff.endsWith('\n')) {
            rawLines.dropLast(1)
        } else {
            rawLines
        }
        return ParsedDiff(
            lines.map { line ->
                DiffEntry.Line(
                    kind = DiffLineKind.CONTEXT,
                    oldLine = null,
                    newLine = null,
                    content = truncateDiffLine(line, maxLineChars),
                )
            }
        )
    }

    return ParsedDiff(entries)
}
