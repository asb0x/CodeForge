plugins {
    id("codeforge.android.dynamic.feature")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.dynamic.runtime_js"
}

dependencies {
    implementation(project(":app"))
}
