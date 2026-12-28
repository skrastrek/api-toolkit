plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            // api: HmacAuthToken* take a KSerializer, and JwtClaims exposes the raw claims as a JsonObject.
            api(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
            // The API only: the application chooses the provider that implements it.
            implementation(libs.cryptography.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.cryptography.provider.optimal)
        }
    }
}
