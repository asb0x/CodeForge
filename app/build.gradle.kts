plugins {
    id("codeforge.android.application")
    id("codeforge.android.compose")
    id("codeforge.android.hilt")
}

val appId: String = providers.gradleProperty("codeforge.appId").get()

android {
    namespace = appId
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = appId
        versionCode = 1
        versionName = "0.1.0"
    }

    dynamicFeatures += setOf(
        ":dynamic:runtime_python",
        ":dynamic:runtime_js",
        ":dynamic:runtime_c",
        ":dynamic:runtime_lua",
    )

    signingConfigs {
        val ksPath = System.getenv("CODEFORGE_KEYSTORE_PATH")
        if (!ksPath.isNullOrBlank()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("CODEFORGE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CODEFORGE_KEY_ALIAS")
                keyPassword = System.getenv("CODEFORGE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
            )
        }
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:storage"))
    implementation(project(":core:editor"))
    implementation(project(":core:runtime"))
    implementation(project(":core:git"))
    implementation(project(":core:ai"))
    implementation(project(":core:context"))
    implementation(project(":core:ai-actions"))
    implementation(project(":feature:explorer"))
    implementation(project(":feature:terminal"))
    implementation(project(":feature:palette"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:ai-chat"))
    implementation(project(":feature:ai-review"))
    implementation(project(":feature:ai-settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.google.material)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.play.feature.delivery.ktx)

    debugImplementation(libs.leakcanary.android)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.sora.bom))
    androidTestImplementation(libs.sora.editor)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}

tasks.register("auditManifestPermissions") {
    doLast {
        val manifestText = file("src/main/AndroidManifest.xml").readText()
        val forbidden = listOf(
            "MANAGE_EXTERNAL_STORAGE",
            "QUERY_ALL_PACKAGES",
            "READ_EXTERNAL_STORAGE",
            "WRITE_EXTERNAL_STORAGE",
            "REQUEST_INSTALL_PACKAGES",
        )
        val found = forbidden.filter { it in manifestText }
        if (found.isNotEmpty()) {
            error("Forbidden permissions detected in AndroidManifest.xml: $found")
        }
        println("Manifest permissions audit passed (zero forbidden permissions).")
    }
}

