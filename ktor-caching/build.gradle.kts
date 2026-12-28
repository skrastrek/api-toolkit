plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            api(libs.ktor.server.core)
            api(libs.ktor.server.conditional.headers)
            // The API only: the application chooses the provider that implements it.
            implementation(libs.cryptography.core)
        }
        commonTest.dependencies {
            implementation(libs.ktor.server.test.host)
            implementation(libs.cryptography.provider.optimal)
            implementation(libs.ktor.server.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
    }
}
