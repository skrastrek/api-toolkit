plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":ktor-errors"))
            api(libs.ktor.server.core)
            api(libs.ktor.server.routing.openapi)
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.ktor.server.test.host)
            implementation(libs.ktor.server.auth)
        }
    }
}
