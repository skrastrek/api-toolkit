plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            api(libs.ktor.server.core)
        }
        commonTest.dependencies {
            implementation(libs.ktor.server.test.host)
            implementation(libs.cryptography.provider.optimal)
        }
    }
}
