package io.codeforge.android.core.runtime

import io.codeforge.android.core.storage.CodeLanguage
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RunnerRegistry @Inject constructor(
    private val nativeExecRunner: NativeExecRunner,
    private val termuxRunner: TermuxRunner,
) {
    fun selectRunner(language: CodeLanguage, preferTermux: Boolean): CodeRunner? {
        if (preferTermux && termuxRunner.isAvailable() && termuxRunner.supports(language)) {
            return termuxRunner
        }
        if (nativeExecRunner.supports(language)) {
            return nativeExecRunner
        }
        if (termuxRunner.isAvailable() && termuxRunner.supports(language)) {
            return termuxRunner
        }
        return null
    }
}
