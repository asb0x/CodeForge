package io.codeforge.android.core.runtime

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RuntimeTests {

    @Test
    fun `ansi parser handles split escape sequences across chunks`() {
        val parser = AnsiStreamParser(defaultForeground = Color.White)
        val first = parser.parseChunk("Hello \u001B[1;3")
        val second = parser.parseChunk("1mWorld\u001B[0m!")

        assertEquals("Hello ", first.text)
        assertEquals("World!", second.text)
        val worldSpan = second.spanStyles.first { it.start == 0 && it.end == 5 }.item
        assertEquals(FontWeight.Bold, worldSpan.fontWeight)
        assertEquals(Color(0xFFF38BA8), worldSpan.color)
        val bangSpan = second.spanStyles.first { it.start == 5 && it.end == 6 }.item
        assertEquals(Color.White, bangSpan.color)
        assertEquals(null, bangSpan.fontWeight)
    }

    @Test
    fun `ansi parser supports 256-color, truecolor, italic, underline, and reset codes`() {
        val parser = AnsiStreamParser(defaultForeground = Color.White)
        val parsed = parser.parseChunk(
            "\u001B[3;4;38;2;12;34;56mRGB\u001B[23;24;38;5;196;48;2;1;2;3mX\u001B[0m",
        )
        assertEquals("RGBX", parsed.text)
        val rgbSpan = parsed.spanStyles.first { it.start == 0 && it.end == 3 }.item
        assertEquals(FontStyle.Italic, rgbSpan.fontStyle)
        assertEquals(TextDecoration.Underline, rgbSpan.textDecoration)
        assertEquals(Color(12, 34, 56), rgbSpan.color)

        val xSpan = parsed.spanStyles.first { it.start == 3 && it.end == 4 }.item
        assertEquals(null, xSpan.fontStyle)
        assertEquals(null, xSpan.textDecoration)
        assertEquals(Color(1, 2, 3), xSpan.background)
    }

    @Test
    fun `problem link parser extracts file line and column`() {
        val cErr = ProblemLinkParser.parseLine("src/hello.c:12:5: error: expected ';'")
        assertNotNull(cErr)
        assertEquals("src/hello.c", cErr!!.filePath)
        assertEquals(12, cErr.line)
        assertEquals(5, cErr.column)
        assertTrue(cErr.isError)

        val pyErr = ProblemLinkParser.parseLine("  File \"src/main.py\", line 42, in <module>")
        assertNotNull(pyErr)
        assertEquals("src/main.py", pyErr!!.filePath)
        assertEquals(42, pyErr.line)
    }

    @Test
    fun `c runner uses tinycc in-memory -run flag`() {
        val args = NativeExecRunner.buildCommandArgs(
            executablePath = "/data/app/lib/arm64/libtcc_exec.so",
            kind = RuntimeKind.C,
            targetFile = File("/tmp/hello.c"),
            tccIncludeDir = File("/tmp/inc"),
            tccLibDir = File("/tmp/lib"),
        )
        assertEquals(
            listOf(
                "/data/app/lib/arm64/libtcc_exec.so",
                "-nostdinc",
                "-I/tmp/inc",
                "-B/tmp/lib",
                "-L/tmp/lib",
                "-run",
                "/tmp/hello.c",
            ),
            args,
        )
    }

    @Test
    fun `terminateProcessGracefully stops stubborn subprocess`() = runBlocking {
        val proc = ProcessBuilder("/bin/sh", "-c", "sleep 20").start()
        assertTrue(proc.isAlive)
        NativeExecRunner.terminateProcessGracefully(proc)
        assertTrue(!proc.isAlive)
    }
}
