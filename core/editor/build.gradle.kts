plugins {
    id("codeforge.android.library")
    id("codeforge.android.compose")
    id("codeforge.android.hilt")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.core.editor"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:storage"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.sora.bom))
    implementation(libs.sora.editor)
    implementation(libs.sora.language.textmate)
    implementation(libs.sora.language.treesitter)
    implementation(libs.sora.editor.lsp)
    implementation(libs.android.tree.sitter)
    implementation(libs.tree.sitter.python)
    implementation(libs.tree.sitter.c)
    implementation(libs.tree.sitter.cpp)
    implementation(libs.tree.sitter.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
