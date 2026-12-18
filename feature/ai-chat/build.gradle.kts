plugins {
    id("codeforge.android.library")
    id("codeforge.android.compose")
    id("codeforge.android.hilt")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.feature.aichat"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:storage"))
    implementation(project(":core:editor"))
    implementation(project(":core:ai"))
    implementation(project(":core:context"))
    implementation(project(":core:ai-actions"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    testImplementation(libs.junit)
}
