plugins {
    id("codeforge.android.library")
    id("codeforge.android.compose")
    id("codeforge.android.hilt")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.core.runtime"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:storage"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    implementation(libs.play.feature.delivery.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
