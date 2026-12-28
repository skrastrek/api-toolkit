plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            api(libs.ktor.server.core)
            api(libs.ktor.server.status.pages)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.ktor.server.test.host)
        }
    }
}
