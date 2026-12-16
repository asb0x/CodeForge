plugins {
    id("codeforge.android.library")
    id("codeforge.android.hilt")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.core.common"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
