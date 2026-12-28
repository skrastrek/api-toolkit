plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":auth"))
            api(libs.ktor.server.auth)
            // api: JwkSetProvider.fromIssuer takes the caller's HttpClient, so the caller picks its engine.
            api(libs.ktor.client.core)
            implementation(project(":ktor-errors"))
        }
        commonTest.dependencies {
            implementation(libs.ktor.server.test.host)
            implementation(libs.ktor.client.mock)
            implementation(libs.bignum)
            implementation(libs.kotlincrypto.hash.sha2)
        }
    }
}
