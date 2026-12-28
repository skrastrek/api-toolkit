plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.datetime)
            // The API only: the application chooses the provider that implements it.
            implementation(libs.cryptography.core)
        }
        commonTest.dependencies {
            implementation(libs.cryptography.provider.optimal)
        }
    }
}
