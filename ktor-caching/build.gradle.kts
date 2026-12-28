plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            api(libs.ktor.server.core)
            api(libs.ktor.server.conditional.headers)
            implementation(libs.okio)
        }
        commonTest.dependencies {
            implementation(libs.ktor.server.test.host)
            implementation(libs.ktor.server.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
    }
}
