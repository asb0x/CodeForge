plugins {
    id("codeforge.android.library")
    id("codeforge.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.core.aiactions"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:storage"))
    implementation(project(":core:editor"))
    implementation(project(":core:git"))
    implementation(project(":core:runtime"))
    implementation(project(":core:ai"))
    implementation(project(":core:context"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
}
