plugins {
    id("codeforge.android.library")
    id("codeforge.android.compose")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.core.designsystem"
}

dependencies {
    implementation(project(":core:common"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.material.icons.extended)
    testImplementation(libs.junit)
}
