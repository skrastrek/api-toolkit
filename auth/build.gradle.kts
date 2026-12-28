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
            implementation(libs.cryptography.core)
            // The JDK provider on the JVM; a statically linked OpenSSL 3 on Linux native, so binaries
            // do not depend on the libssl of the Lambda image.
            implementation(libs.cryptography.provider.optimal)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
