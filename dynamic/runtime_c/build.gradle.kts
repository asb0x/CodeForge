plugins {
    id("codeforge.android.dynamic.feature")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.dynamic.runtime_c"
}

dependencies {
    implementation(project(":app"))
}
