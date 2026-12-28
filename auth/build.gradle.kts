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
            // Okio's digests and HMAC are the JDK's on the JVM and Kotlin on Native, and bignum is Kotlin, so nothing
            // native is linked that could clash with the application's own libcrypto, such as the AWS SDK's AWS-LC.
            implementation(libs.bignum)
            implementation(libs.okio)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
