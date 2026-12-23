import com.android.build.api.artifact.SingleArtifact
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// ---- Release settings: version and links live in gradle.properties (openpitchai.*) ----
fun prop(name: String): String = providers.gradleProperty("openpitchai.$name").get()
val appVersionName = prop("versionName")
val appVersionCode = prop("versionCode").toInt()

// Signing: keystore.properties (git-ignored) or environment variables. Nothing secret is in this file.
// See docs/RELEASE.md for how to create the key and why it must be backed up.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signing(key: String, env: String): String? =
    keystoreProps.getProperty(key)?.takeIf { it.isNotBlank() } ?: providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
val releaseStoreFile = signing("storeFile", "OPENPITCHAI_KEYSTORE")

android {
    namespace = "com.openpitchai.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.openpitchai.app"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "UPDATE_URL", "\"${prop("updateUrl")}\"")
        buildConfigField("String", "DOWNLOAD_URL", "\"${prop("downloadUrl")}\"")
        buildConfigField("String", "PRIVACY_URL", "\"${prop("privacyUrl")}\"")
        buildConfigField("String", "SOURCE_URL", "\"${prop("sourceUrl")}\"")
        buildConfigField("String", "WEB_APP_URL", "\"${prop("webAppUrl")}\"")
        // Optional: an empty value hides the "Support Future Stars" entries.
        buildConfigField("String", "DONATE_URL", "\"${providers.gradleProperty("openpitchai.donateUrl").getOrElse("")}\"")
        manifestPlaceholders["webHost"] = prop("webAppUrl").substringAfter("://").substringBefore('/').substringBefore(':')

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseStoreFile != null) create("release") {
            storeFile = rootProject.file(releaseStoreFile)
            storePassword = signing("storePassword", "OPENPITCHAI_KEYSTORE_PASSWORD")
            keyAlias = signing("keyAlias", "OPENPITCHAI_KEY_ALIAS")
            keyPassword = signing("keyPassword", "OPENPITCHAI_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            // Unsigned when no key is configured; distReleaseApk then refuses to publish it.
            signingConfig = signingConfigs.findByName("release")
            optimization {
                enable = true
                // kotlin.** stays out: optimising it moved a subclass of a package-private kotlin.text class out of its
                // package (IllegalAccessError at startup in the R8 check).
                packageScope = setOf("androidx.**", "kotlinx.**")
            }
        }
        // "Check the release build before publishing" (docs/RELEASE.md): the release build's R8 settings, but debuggable
        // and signed with the debug key, so it installs beside the real app (com.openpitchai.app.qa) and run-as,
        // logcat stack traces and an emulator all work. Never publish it.
        create("qa") {
            initWith(getByName("release"))
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".qa"
            versionNameSuffix = "-qa"
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The in-app guide reads docs/help-content.json (shared with the web app) from assets; see copyHelpContent below.
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.get().asFile.resolve("generated/help"))
}

/**
 * Copies the release APK (universal: one APK for every ABI and screen) to build/dist/OpenPitchAI-<version>.apk and
 * writes OpenPitchAI-<version>.apk.sha256 next to it. Run: ./gradlew :app:distReleaseApk
 */
abstract class DistApk : DefaultTask() {
    @get:InputFiles abstract val apkDir: DirectoryProperty
    @get:Input abstract val version: Property<String>
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val apk = apkDir.get().asFile.listFiles { f -> f.extension == "apk" }?.singleOrNull()
            ?: throw GradleException("Expected exactly one release APK in ${apkDir.get().asFile}")
        if (apk.name.contains("unsigned")) throw GradleException(
            "The release APK is unsigned. Configure keystore.properties or the OPENPITCHAI_KEYSTORE* variables (docs/RELEASE.md)."
        )
        val name = "OpenPitchAI-${version.get()}.apk"
        val out = outDir.get().asFile.resolve(name)
        apk.copyTo(out, overwrite = true)
        val hash = MessageDigest.getInstance("SHA-256").digest(out.readBytes()).joinToString("") { "%02x".format(it) }
        outDir.get().asFile.resolve("$name.sha256").writeText("$hash  $name\n")
        logger.lifecycle("Release APK: ${out.absolutePath}\nSHA-256: $hash")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        tasks.register<DistApk>("distReleaseApk") {
            group = "distribution"
            description = "Builds the signed universal APK as build/dist/OpenPitchAI-<version>.apk with a SHA-256 file."
            apkDir.set(variant.artifacts.get(SingleArtifact.APK))
            version.set(appVersionName)
            outDir.set(layout.buildDirectory.dir("dist"))
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    // AI providers (bring your own key). Anthropic uses its official SDK; the others are plain REST over OkHttp.
    implementation("com.anthropic:anthropic-java:3.19.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-device Gemini Nano (ML Kit GenAI Prompt API); only offered where AICore reports it available.
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // Team sync and device linking: QR codes (made and read with ZXing core, no Play services) and the camera.
    implementation("com.google.zxing:core:3.5.4")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    testImplementation(libs.junit)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
/** Copies the shared help copy (docs/help-content.json) into the generated assets folder, so the guide and the docs never drift. */
val copyHelpContent = tasks.register<Copy>("copyHelpContent") {
    from(rootProject.file("docs/help-content.json"))
    into(layout.buildDirectory.dir("generated/help"))
}
tasks.named("preBuild") { dependsOn(copyHelpContent) }
