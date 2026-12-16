package io.codeforge.android.core.runtime

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/**
 * Streaming ANSI SGR parser supporting 0/1/3/4/22/23/24/30-37/40-47/90-97/38;5;n/38;2;r;g;b
 * and 48;5;n/48;2;r;g;b, including escape sequences split across arbitrary chunk boundaries.
 */
class AnsiStreamParser(
    private val defaultForeground: Color = Color(0xFFCDD6F4),
) {
    private val pendingEscape = StringBuilder()
    private var inEscape = false
    private var inCsi = false

    private var fg: Color? = null
    private var bg: Color? = null
    private var bold = false
    private var italic = false
    private var underline = false

    fun reset() {
        pendingEscape.clear()
        inEscape = false
        inCsi = false
        fg = null
        bg = null
        bold = false
        italic = false
        underline = false
    }

    fun parseChunk(chunk: String): AnnotatedString {
        val builder = AnnotatedString.Builder()
        var currentStart = builder.length
        var activeStyle = currentSpanStyle()

        fun flushSegment(text: String) {
            if (text.isEmpty()) return
            currentStart = builder.length
            builder.append(text)
            builder.addStyle(activeStyle, currentStart, builder.length)
        }

        val literalBuffer = StringBuilder()
        var i = 0
        while (i < chunk.length) {
            val ch = chunk[i]
            if (!inEscape) {
                if (ch == '\u001B') {
                    flushSegment(literalBuffer.toString())
                    literalBuffer.clear()
                    inEscape = true
                    inCsi = false
                    pendingEscape.clear()
                } else {
                    literalBuffer.append(ch)
                }
            } else if (!inCsi) {
                if (ch == '[') {
                    inCsi = true
                } else {
                    // Non-CSI escape: drop ESC + char
                    inEscape = false
                    inCsi = false
                }
            } else {
                // Inside CSI sequence ESC[...
                if (ch in '@'..'~') {
                    if (ch == 'm') {
                        applySgrParams(pendingEscape.toString())
                        activeStyle = currentSpanStyle()
                    }
                    pendingEscape.clear()
                    inEscape = false
                    inCsi = false
                } else {
                    pendingEscape.append(ch)
                    if (pendingEscape.length > 64) {
                        // Guard against malformed/unterminated sequences
                        pendingEscape.clear()
                        inEscape = false
                        inCsi = false
                    }
                }
            }
            i++
        }
        flushSegment(literalBuffer.toString())
        return builder.toAnnotatedString()
    }

    private fun currentSpanStyle(): SpanStyle = SpanStyle(
        color = fg ?: defaultForeground,
        background = bg ?: Color.Unspecified,
        fontWeight = if (bold) FontWeight.Bold else null,
        fontStyle = if (italic) FontStyle.Italic else null,
        textDecoration = if (underline) TextDecoration.Underline else null,
    )

    private fun applySgrParams(raw: String) {
        if (raw.isEmpty()) {
            resetStyle()
            return
        }
        val params = raw.split(';').map { it.toIntOrNull() ?: 0 }
        var idx = 0
        while (idx < params.size) {
            when (val code = params[idx]) {
                0 -> resetStyle()
                1 -> bold = true
                3 -> italic = true
                4 -> underline = true
                22 -> bold = false
                23 -> italic = false
                24 -> underline = false
                in 30..37 -> fg = standardColor(code - 30, bright = false)
                39 -> fg = null
                in 40..47 -> bg = standardColor(code - 40, bright = false)
                49 -> bg = null
                in 90..97 -> fg = standardColor(code - 90, bright = true)
                in 100..107 -> bg = standardColor(code - 100, bright = true)
                38, 48 -> {
                    val isBg = code == 48
                    val mode = params.getOrNull(idx + 1)
                    if (mode == 5 && idx + 2 < params.size) {
                        val color = xterm256(params[idx + 2])
                        if (isBg) bg = color else fg = color
                        idx += 2
                    } else if (mode == 2 && idx + 4 < params.size) {
                        val r = params[idx + 2].coerceIn(0, 255)
                        val g = params[idx + 3].coerceIn(0, 255)
                        val b = params[idx + 4].coerceIn(0, 255)
                        val color = Color(r, g, b)
                        if (isBg) bg = color else fg = color
                        idx += 4
                    }
                }
            }
            idx++
        }
    }

    private fun resetStyle() {
        fg = null
        bg = null
        bold = false
        italic = false
        underline = false
    }

    private fun standardColor(index: Int, bright: Boolean): Color = if (!bright) {
        when (index) {
            0 -> Color(0xFF45475A)
            1 -> Color(0xFFF38BA8)
            2 -> Color(0xFFA6E3A1)
            3 -> Color(0xFFF9E2AF)
            4 -> Color(0xFF89B4FA)
            5 -> Color(0xFFCBA6F7)
            6 -> Color(0xFF94E2D5)
            else -> Color(0xFFCDD6F4)
        }
    } else {
        when (index) {
            0 -> Color(0xFF6C7086)
            1 -> Color(0xFFF7768E)
            2 -> Color(0xFF9ECE6A)
            3 -> Color(0xFFE0AF68)
            4 -> Color(0xFF7AA2F7)
            5 -> Color(0xFFBB9AF7)
            6 -> Color(0xFF7DCFFF)
            else -> Color(0xFFFFFFFF)
        }
    }

    private fun xterm256(n: Int): Color {
        val code = n.coerceIn(0, 255)
        if (code < 8) return standardColor(code, bright = false)
        if (code < 16) return standardColor(code - 8, bright = true)
        if (code < 232) {
            val c = code - 16
            val r = (c / 36)
            val g = (c % 36) / 6
            val b = c % 6
            val map = intArrayOf(0, 95, 135, 175, 215, 255)
            return Color(map[r], map[g], map[b])
        }
        val gray = 8 + (code - 232) * 10
        return Color(gray, gray, gray)
    }
}

object ProblemLinkParser {
    private val colonLocation = Regex("""([^\s:()]+\.[a-zA-Z0-9]+):(\d+)(?::(\d+))?""")
    private val pythonFileLine = Regex("""File "([^"]+)", line (\d+)""")

    fun parseLine(line: String): ParsedProblemLocation? {
        pythonFileLine.find(line)?.let { m ->
            return ParsedProblemLocation(
                filePath = m.groupValues[1],
                line = m.groupValues[2].toIntOrNull() ?: 1,
                column = 1,
                message = line.trim(),
                isError = true,
            )
        }
        colonLocation.find(line)?.let { m ->
            return ParsedProblemLocation(
                filePath = m.groupValues[1],
                line = m.groupValues[2].toIntOrNull() ?: 1,
                column = m.groupValues[3].toIntOrNull() ?: 1,
                message = line.trim(),
                isError = !line.contains("warning", ignoreCase = true),
            )
        }
        return null
    }
}
