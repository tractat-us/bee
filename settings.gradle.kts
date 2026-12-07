rootProject.name = "bee"

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Provisions the JDK 25 toolchain every module pins, when the Gradle JVM differs.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Tigris S3 credentials (Fly), used by the TigrisKuilt repository below. Copied from
// fireworks-compose's settings.gradle.kts. Source order: gradle.properties
// (~/.gradle/gradle.properties locally), then env vars (CI org secrets). Absent means
// us.tractat.kuilt cannot resolve; never paper over that with dummy credentials.
val tigrisAccessKey: String? = providers.gradleProperty("S3_BUILD_CACHE_ACCESS_KEY_ID").orNull
    ?: System.getenv("S3_BUILD_CACHE_ACCESS_KEY_ID")
val tigrisSecretKey: String? = providers.gradleProperty("S3_BUILD_CACHE_SECRET_KEY").orNull
    ?: System.getenv("S3_BUILD_CACHE_SECRET_KEY")

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven {
            name = "TigrisKuilt"
            // The s3:// URL deliberately omits the bucket: the bucket is in the endpoint
            // subdomain (systemProp.org.gradle.s3.endpoint in gradle.properties). Works
            // around gradle/gradle#16638 (path-style URLs, which Tigris rejects).
            url = uri("s3://maven/")
            credentials(AwsCredentials::class) {
                accessKey = tigrisAccessKey
                secretKey = tigrisSecretKey
            }
            mavenContent { includeGroup("us.tractat.kuilt") }
        }
    }
}

// bee builds against the published kuilt build its catalog pins, everywhere by default. Building
// against a kuilt clone beside this checkout is opt-in, for side-by-side work only:
// `./gradlew -Pbee.kuilt.local=true …` (Iain, 2026-12-07: no silent composite build).
if (providers.gradleProperty("bee.kuilt.local").orNull == "true") {
    require(file("../kuilt").exists()) { "-Pbee.kuilt.local=true needs a kuilt clone at ../kuilt" }
    includeBuild("../kuilt")
}

include(
    ":bee-a2ui",
    ":bee-core",
    ":bee-web",
    ":bee-host",
    ":bee-mcp",
    ":bee-companion",
    ":bee-dogfood",
)
