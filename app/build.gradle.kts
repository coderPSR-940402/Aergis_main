import java.time.temporal.ChronoUnit
import java.net.URI
import java.util.Properties
import java.time.Instant
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val product = Properties().apply { rootProject.file("baseline.properties").inputStream().use { load(it) } }
val milestone = product.getProperty("product.version")
require(milestone.matches(Regex("""(0|[1-9][0-9]*)(\.(0|[1-9][0-9]*)){2}""")))
val channel = product.getProperty("product.channel")
require(channel in listOf("preview", "beta", "rc", "stable"))
val productionCode = System.getenv("AERGIS_PRODUCTION_VERSION_CODE")?.toInt()
val ci = System.getenv("GITHUB_ACTIONS") == "true"
fun runField(key: String): String = if (!ci) "unavailable" else
    requireNotNull(System.getenv(key)).also { require(it.matches(Regex("[1-9][0-9]*"))) }
val number = runField("GITHUB_RUN_NUMBER")
val runId = runField("GITHUB_RUN_ID")
val attempt = runField("GITHUB_RUN_ATTEMPT")
val origin = when {
    productionCode != null -> "Production"
    !ci -> "Local"
    System.getenv("GITHUB_EVENT_NAME") == "pull_request" -> "PR"
    System.getenv("GITHUB_REF") == "refs/heads/main" -> "Main"
    else -> "Manual"
}
val repository = if (ci) requireNotNull(System.getenv("GITHUB_REPOSITORY")) else "unavailable"
require(repository.matches(Regex("[a-zA-Z0-9_./-]+")))
val buildDate = System.getenv("AERGIS_BUILD_DATE")?.let { Instant.parse(it) }
    ?: Instant.now().truncatedTo(ChronoUnit.SECONDS)
fun git(vararg args: String) = providers.exec {
    workingDir(rootProject.projectDir)
    commandLine("git", *args)
}.standardOutput.asText.get().trim()
val revision = if (ci) {
    requireNotNull(System.getenv(if (productionCode == null) "GITHUB_SHA" else "SOURCE_SHA"))
        .also { require(it.matches(Regex("[0-9a-f]{40}")) && git("rev-parse", "HEAD") == it) }
} else runCatching {
    git("rev-parse", "HEAD") + if (git("status", "--porcelain").isEmpty()) "" else "-dirty"
}.getOrDefault("unknown")
val floorCode = product.getProperty("product.versionCode.floor").toInt()
val previewCode = if (ci) Math.addExact(floorCode, number.toInt())
    else System.getenv("AERGIS_LOCAL_VERSION_CODE")?.toInt() ?: floorCode
require(previewCode in floorCode..2_000_000_000)
val developmentName = "$milestone-${if (channel == "stable") "preview" else channel}." +
    if (ci) number else "local"
val displayChannel = if (channel == "stable" && productionCode == null) "preview" else channel

android {
    namespace = "com.airgesture.control"
    compileSdk = 36

    signingConfigs {
        create("preview") {
            // Public test identity only. Never use this key for production releases.
            storeFile = rootProject.file("ci/aergis-preview.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    defaultConfig {
        applicationId = product.getProperty("product.applicationId")
        minSdk = 26
        targetSdk = 36
        versionCode = previewCode
        versionName = developmentName
        mapOf("SOURCE_COMMIT" to revision, "PRODUCT_VERSION" to milestone,
            "CHANNEL" to displayChannel, "CI_NUMBER" to number, "CI_RUN_ID" to runId,
            "CI_ATTEMPT" to attempt, "BUILD_DATE" to buildDate.toString(),
            "ORIGIN" to origin, "REPOSITORY" to repository).forEach { (key, value) ->
            buildConfigField("String", key, "\"$value\"")
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Production and rollback use their own monotonic version namespace. Signing
    // occurs in a separate job: no private key or password is exposed to Gradle.
    productionCode?.let { code ->
        require(code in 2_000_000_001..2_100_000_000) { "Invalid production version code" }
        defaultConfig.versionCode = code
        val name = providers.environmentVariable("AERGIS_PRODUCTION_VERSION_NAME").get()
        require(name.matches(Regex("[0-9A-Za-z.+-]+"))) { "Invalid production version name" }
        defaultConfig.versionName = name
    }

    buildFeatures { compose = true; buildConfig = true }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("preview")
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("arm64") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            ndk { abiFilters += "arm64-v8a" }
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("preview")
        }
        configureEach {
            val architecture = if (name == "arm64") "arm64-v8a" else "universal"
            buildConfigField("String", "ARCHITECTURE", "\"$architecture\"")
            manifestPlaceholders["buildIdentity"] = listOf("Aergis", milestone, displayChannel,
                number, runId, attempt, name, architecture, buildDate, revision, origin, repository)
                .joinToString("|")
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

fun validModel(file: File, size: Long, sha256: String): Boolean {
    if (!file.isFile || file.length() != size) return false
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } == sha256
}

fun downloadModel(url: String, destination: File, size: Long) {
    val connection = URI.create(url).toURL().openConnection().apply {
        connectTimeout = 30_000
        readTimeout = 120_000
    }
    connection.getInputStream().use { input ->
        val advertisedSize = connection.contentLengthLong
        check(advertisedSize < 0 || advertisedSize == size) {
            "Expected $size model bytes, server advertised $advertisedSize"
        }
        destination.outputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var remaining = size
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                check(read >= 0) { "Model download ended before $size bytes" }
                output.write(buffer, 0, read)
                remaining -= read
            }
            check(input.read() < 0) { "Model download exceeded $size bytes" }
        }
    }
}

fun registerPinnedModel(taskName: String, label: String, url: String, asset: String, size: Long, sha256: String) {
    val destination = layout.projectDirectory.file("src/main/assets/$asset").asFile
    val offline = gradle.startParameter.isOffline
    val preparation = tasks.register(taskName) {
        outputs.file(destination)
        outputs.upToDateWhen { validModel(destination, size, sha256) }
        doLast {
            if (!validModel(destination, size, sha256)) {
                check(!offline) { "Missing or invalid pinned $label model at $destination. Restore the verified asset or build online." }
                destination.parentFile.mkdirs()
                val temporary = File.createTempFile("$asset-", ".partial", destination.parentFile)
                logger.lifecycle("Downloading and verifying the pinned MediaPipe $label model")
                try {
                    downloadModel(url, temporary, size)
                    check(validModel(temporary, size, sha256)) { "Model failed size/SHA-256 verification" }
                    Files.move(temporary.toPath(), destination.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (e: Exception) {
                    throw GradleException("Could not prepare $label model: ${e.message}", e)
                } finally {
                    temporary.delete()
                }
            }
            check(validModel(destination, size, sha256)) { "$label model verification failed; refusing to build" }
        }
    }
    tasks.named("preBuild").configure { dependsOn(preparation) }
}

registerPinnedModel(
    "prepareGestureModel", "gesture",
    "https://storage.googleapis.com/mediapipe-models/gesture_recognizer/gesture_recognizer/float16/1/gesture_recognizer.task",
    "gesture_recognizer.task", 8_373_440L,
    "97952348cf6a6a4915c2ea1496b4b37ebabc50cbbf80571435643c455f2b0482",
)

// Opt-in gaze lab uses a separate pinned model.
registerPinnedModel(
    "prepareFaceModel", "face",
    "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task",
    "face_landmarker.task", 3_758_596L,
    "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff",
)

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-service:2.10.0")
    implementation("androidx.core:core-ktx:1.18.0")

    val cameraX = "1.6.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")

    implementation("com.google.mediapipe:tasks-vision:1.0.0")
    // MediaPipe references javax.annotation.Nullable, which newer Guava releases no longer supply.
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    constraints {
        implementation("com.google.guava:guava:33.7.2-android") {
            because("MediaPipe requests a version affected by GHSA-xxph-c9ww-hj94")
        }
        implementation("com.google.protobuf:protobuf-javalite:4.27.5") {
            because("MediaPipe requests a version affected by GHSA-735f-pc8j-v9w8")
        }
    }

    debugImplementation("androidx.compose.ui:ui-tooling")
    // Native Compose navigation and mapping-draft regression tests (no runtime dependency).
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}
