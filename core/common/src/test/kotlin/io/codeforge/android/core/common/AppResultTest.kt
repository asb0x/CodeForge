package io.codeforge.android.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppResultTest {
    @Test
    fun `success and error preserve payloads`() {
        val ok: AppResult<Int> = AppResult.Success(42)
        val err: AppResult<Int> = AppResult.Error("boom")
        assertTrue(ok is AppResult.Success)
        assertEquals(42, (ok as AppResult.Success).value)
        assertTrue(err is AppResult.Error)
        assertEquals("boom", (err as AppResult.Error).message)
    }
}
