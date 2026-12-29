pluginManagement {
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "api-toolkit"

include(
    "model",
    "auth",
    "ktor-errors",
    "ktor-caching",
    "ktor-auth",
    "ktor-openapi",
)
