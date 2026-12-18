import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing: `keystore.properties` at the project root (never committed), with
// storeFile / storePassword / keyAlias / keyPassword. Without it, release builds fall back
// to the debug key so anyone can still build the project from source.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKey = keystoreProps.getProperty("storeFile")?.let { file(it).exists() } == true

// Nocturne account (Firebase): `firebase.properties` at the project root (not committed), see
// docs/firebase-setup.md. Without it the app works as before, just without accounts.
val firebaseProps = Properties().apply {
    val f = rootProject.file("firebase.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun firebase(name: String): String =
    "\"" + firebaseProps.getProperty(name, "").trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "dev.spooteer"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.nocturne.music"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "2.0.0"
        // GitHub repo whose Releases the in-app updater checks ("owner/name").
        buildConfigField("String", "UPDATE_REPO", "\"rifqidyas/Nocturne\"")
        buildConfigField("String", "FIREBASE_API_KEY", firebase("apiKey"))
        buildConfigField("String", "FIREBASE_DATABASE_URL", firebase("databaseUrl"))
        buildConfigField("String", "FIREBASE_GOOGLE_WEB_CLIENT_ID", firebase("googleWebClientId"))
        // The Windows sign-in client is only used by the Windows app: not put in the APK.
        buildConfigField("String", "FIREBASE_GOOGLE_DESKTOP_CLIENT_ID", "\"\"")
        buildConfigField("String", "FIREBASE_GOOGLE_DESKTOP_CLIENT_SECRET", "\"\"")
    }

    signingConfigs {
        if (hasReleaseKey) create("release") {
            storeFile = file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
            // v1 for old installers, v2/v3 for Android 7+ (v3 allows key rotation later).
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            // R8 + resource shrinking keep the APK small and the app fast.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Your own release key when keystore.properties is present, otherwise the debug key.
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
        }
    }

    compileOptions {
        // NewPipeExtractor uses java.time and other APIs that need desugaring below API 33.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/CONTRIBUTORS.md", "META-INF/LICENSE.md")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    // "Hubungkan laptop": scans the QR code shown by Nocturne on Windows (camera + ZXing, no Google services).
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }
    implementation("com.google.zxing:core:3.5.4")
    // Drag and drop to put the queue and playlists in order (Android and Windows).
    implementation("sh.calvin.reorderable:reorderable:3.1.0")

    // Compose UI
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("androidx.browser:browser:1.10.0") // Custom Tabs for Spotify login
    // "Masuk dengan Google" for the Nocturne account (Google's own account sheet).
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1") // 1.2.x needs Kotlin 2.4

    // Playback, background media session, offline downloads
    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-database:$media3")

    // Networking & JSON
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Images (lightweight, memory + disk cache)
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    // Colour of the playing song's artwork (background gradients), ~50 KB.
    implementation("androidx.palette:palette:1.1.0")

    // Same audio source Spotube's built-in "NewPipe YouTube" plugin uses
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    // Installs the Compose/Media3 baseline profiles: faster startup, less jank on first runs
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    testImplementation("junit:junit:4.13.2")
    // Japanese romaji: offline dictionary for kanji readings (loaded only for Japanese lyrics).
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // Same ICU "Han-Latin" pinyin as Android's built-in android.icu, for unit tests.
    testImplementation("com.ibm.icu:icu4j:77.1")
    // MP3 decoding in tests only (real song clips for the music recognizer).
    testImplementation("javazoom:jlayer:1.0.1")
}
