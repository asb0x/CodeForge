plugins {
    id("codeforge.android.dynamic.feature")
}

android {
    namespace = "${providers.gradleProperty("codeforge.appId").get()}.dynamic.runtime_lua"
}

dependencies {
    implementation(project(":app"))
}
