plugins {
    id("codeforge.android.library")
    id("codeforge.android.compose")
    id("codeforge.android.hilt")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.feature.palette"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    testImplementation(libs.junit)
}
