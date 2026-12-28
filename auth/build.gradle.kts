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
            // Pure Kotlin, so nothing native is linked that could clash with the application's own libcrypto,
            // such as the AWS SDK's AWS-LC.
            implementation(libs.bignum)
            implementation(libs.kotlincrypto.hash.sha2)
            implementation(libs.kotlincrypto.macs.hmac.sha2)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
