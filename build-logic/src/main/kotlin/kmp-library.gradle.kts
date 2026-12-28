import org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED
import org.gradle.api.tasks.testing.logging.TestLogEvent.PASSED
import org.gradle.api.tasks.testing.logging.TestLogEvent.SKIPPED
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

// Every module is published for the JVM and for Kotlin/Native on the provided.al2023 Lambda runtime
// (x86_64 and arm64), matching aws-lambda-kotlin.

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
    id("com.vanniktech.maven.publish")
}

kotlin {
    jvmToolchain {
        languageVersion = JavaLanguageVersion.of(25)
        vendor = JvmVendorSpec.AMAZON
    }

    jvm()
    linuxX64()
    linuxArm64()

    // platform.posix links libcrypt.so.1, which the provided.al2023 Lambda image lacks. Nothing
    // here calls into it, so --as-needed drops the dependency and test binaries run on AL2023.
    targets.withType<KotlinNativeTarget>().configureEach {
        binaries.all { linkerOpts("-Wl,--as-needed") }
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

group = "io.skrastrek"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

tasks.withType<AbstractTestTask>().configureEach {
    testLogging {
        events = setOf(FAILED, PASSED, SKIPPED)
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    filePermissions { unix("644") }
    dirPermissions { unix("755") }
}

ktlint {
    version = "1.8.0"
    outputToConsole = true
    verbose = true
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    coordinates("io.skrastrek", "api-toolkit-${project.name}", project.version.toString())

    pom {
        name = "api-toolkit-${project.name}"
        description =
            "Kotlin Multiplatform utilities for API development with Ktor — error handling, HTTP caching and JWT/HMAC authentication."
        url = "https://github.com/skrastrek/api-toolkit"
        inceptionYear = "2026"

        scm {
            url = "https://github.com/skrastrek/api-toolkit"
            connection = "scm:git://github.com:skrastrek/api-toolkit.git"
            developerConnection = "scm:git://github.com:skrastrek/api-toolkit.git"
        }

        licenses {
            license {
                name = "Apache-2.0"
                url = "https://opensource.org/licenses/Apache-2.0"
            }
        }

        developers {
            developer {
                id = "sebramsland"
                name = "Sebastian Ramsland"
                email = "sebastian@skrastrek.io"
                organizationUrl = "https://skrastrek.io"
            }
        }
    }
}
