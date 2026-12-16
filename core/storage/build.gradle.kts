plugins {
    id("codeforge.android.library")
    id("codeforge.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.core.storage"
}

dependencies {
    implementation(project(":core:common"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
}
