package io.codeforge.android.core.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeLanguageTest {
    @Test
    fun `detects languages by extension and shebang`() {
        assertEquals(CodeLanguage.PYTHON, CodeLanguage.detect("main.py"))
        assertEquals(CodeLanguage.C, CodeLanguage.detect("hello.c"))
        assertEquals(CodeLanguage.CPP, CodeLanguage.detect("engine.cpp"))
        assertEquals(CodeLanguage.JAVASCRIPT, CodeLanguage.detect("index.mjs"))
        assertEquals(CodeLanguage.LUA, CodeLanguage.detect("init.lua"))
        assertEquals(CodeLanguage.HTML, CodeLanguage.detect("index.html"))
        assertEquals(CodeLanguage.SHELL, CodeLanguage.detect("build.sh"))
        assertEquals(CodeLanguage.PYTHON, CodeLanguage.detect("script", "#!/usr/bin/env python3"))
        assertEquals(CodeLanguage.JAVASCRIPT, CodeLanguage.detect("run", "#!/usr/bin/env qjs"))
    }
}
