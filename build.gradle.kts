plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.dynamic.feature) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ktlint) apply false
}

// Enforce architectural boundary: feature modules must never depend on other feature modules.
subprojects {
    if (path.startsWith(":feature:")) {
        configurations.configureEach {
            dependencies.whenObjectAdded {
                if (this is ProjectDependency && path.startsWith(":feature:") && path != project.path) {
                    error("Architecture violation: ${project.path} may not depend on sibling feature module $path")
                }
            }
        }
    }
}
