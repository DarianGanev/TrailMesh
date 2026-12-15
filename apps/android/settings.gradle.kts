pluginManagement {
    repositories {
        google {
            content {
                excludeGroup("org.jetbrains.kotlin")
                excludeGroup("org.jetbrains.kotlin.android")
                excludeGroup("com.google.devtools.ksp")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "TrailMesh"
include(":app")
