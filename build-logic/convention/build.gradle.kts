plugins {
    `kotlin-dsl`
}

group = "io.codeforge.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.hilt.gradlePlugin)
    compileOnly(libs.ksp.gradlePlugin)
    compileOnly(libs.detekt.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "codeforge.android.application"
            implementationClass = "CodeForgeApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "codeforge.android.library"
            implementationClass = "CodeForgeLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = "codeforge.android.compose"
            implementationClass = "CodeForgeComposeConventionPlugin"
        }
        register("androidHilt") {
            id = "codeforge.android.hilt"
            implementationClass = "CodeForgeHiltConventionPlugin"
        }
        register("androidDynamicFeature") {
            id = "codeforge.android.dynamic.feature"
            implementationClass = "CodeForgeDynamicFeatureConventionPlugin"
        }
    }
}
