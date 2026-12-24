import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

/** Same version as the Android app (app/build.gradle.kts). */
val nocturneVersion = "2.1.0"

/**
 * The Android app's sources that run unchanged on Windows (data layer, most screens).
 * Files tied to Android (player service, downloads, WebView login, music recognition, â€¦)
 * are left out; desktop/src has the Windows versions under different file names.
 */
val sharedAndroidOnly = listOf(
    "dev/spooteer/SpooteerApp.kt",
    "dev/spooteer/MainActivity.kt",
    "dev/spooteer/AppContainer.kt",
    "dev/spooteer/playback/**",
    "dev/spooteer/download/**",
    "dev/spooteer/data/recognize/MicListener.kt",
    "dev/spooteer/identify/**",
    // The phone's "Dengar bersama" screen; Windows has TogetherPage.kt.
    "dev/spooteer/ui/screens/ListenTogetherScreen.kt",
    // Phone side of "Hubungkan perangkat" (QR scanner, remote player); Windows has LinkUi.kt.
    "dev/spooteer/ui/screens/PhoneLink.kt",
    "dev/spooteer/data/update/**",
    // Google sign-in: Credential Manager on the phone, the browser on Windows.
    "dev/spooteer/data/account/GoogleSignIn.kt",
    // Choosing a profile photo: Android's photo picker / a file on Windows.
    "dev/spooteer/ui/screens/ProfilePhotoPicker.kt",
    "dev/spooteer/data/local/PlainStore.kt",
    "dev/spooteer/data/local/SecureStore.kt",
    "dev/spooteer/ui/navigation/**",
    "dev/spooteer/ui/screens/RecognizeScreen.kt",
    "dev/spooteer/ui/screens/YtmLoginScreen.kt",
    "dev/spooteer/ui/screens/SettingsScreen.kt",
    "dev/spooteer/ui/screens/UpdateDialog.kt",
    "dev/spooteer/ui/screens/PlatformViews.kt",
    "dev/spooteer/ui/theme/ArtworkColor.kt",
    "dev/spooteer/ui/theme/CustomBackground.kt",
    "dev/spooteer/ui/theme/DynamicColors.kt",
)

/** Nocturne account (Firebase) settings from firebase.properties (not committed). */
val firebaseProps = Properties().apply {
    val f = rootProject.file("firebase.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val firebaseKeys = listOf("apiKey", "databaseUrl", "googleWebClientId", "googleDesktopClientId", "googleDesktopClientSecret")
    .associateWith { firebaseProps.getProperty(it, "").trim() }

/** dev.spooteer.DesktopVersion.NAME from [nocturneVersion], and the Firebase settings. */
val generateVersion = tasks.register("generateDesktopVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val version = nocturneVersion
    val keys = firebaseKeys
    inputs.property("version", version)
    inputs.property("firebase", keys.toString())
    outputs.dir(out)
    doLast {
        fun lit(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\$", "\\\$") + "\""
        out.get().file("DesktopVersion.kt").asFile.apply {
            parentFile.mkdirs()
            writeText(
                "package dev.spooteer\n\nobject DesktopVersion {\n    const val NAME = \"$version\"\n" +
                    keys.entries.joinToString("") { (k, v) -> "    const val ${k.uppercase()} = ${lit(v)}\n" } + "}\n"
            )
        }
    }
}

// A source set's excludes would also hit desktop/src (same package paths), so the shared
// files are synced into build/ first, without the Android-only ones.
val syncSharedSources = tasks.register<Sync>("syncSharedSources") {
    from("../app/src/main/java") { exclude(sharedAndroidOnly) }
    into(layout.buildDirectory.dir("generated/shared"))
}

sourceSets.main {
    kotlin.srcDir(generateVersion)
    kotlin.srcDir(syncSharedSources)
}

// The app's vector drawables and logo, shared with the Android build.
tasks.processResources {
    from("../app/src/main/res/drawable") {
        include("ic_wave_mark.xml", "ic_launcher_background.xml", "ic_launcher_foreground.xml")
        into("drawable")
    }
    from("../docs/logo.png") { rename { "nocturne.png" } }
}

kotlin {
    jvmToolchain(21)
}

val javafx = "21.0.13.1"

dependencies {
    implementation(compose.desktop.windows_x64)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(compose.components.resources)
    implementation("org.jetbrains.androidx.navigation:navigation-compose:2.9.2")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.10.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    implementation("com.ibm.icu:icu4j:77.1")
    // Secrets encrypted with the Windows account (DPAPI).
    implementation("net.java.dev.jna:jna-platform:5.19.1")
    // QR code for "Hubungkan HP" (drawn by the app; encoding only).
    implementation("com.google.zxing:core:3.6.0")
    // Drag and drop to put the queue and playlists in order (Android and Windows).
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    // Title bar drawn by the app (JetBrains Runtime API; Compose already brings this version).
    implementation("org.jetbrains.runtime:jbr-api:1.5.0")

    // Audio playback: JavaFX Media (AAC/M4A through Windows' own decoders).
    listOf("base", "graphics", "media").forEach {
        implementation("org.openjfx:javafx-$it:$javafx:win") { isTransitive = false }
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    // Settings > "Akun Nocturne" is clicked through in a test (no window needed).
    testImplementation(compose.desktop.uiTestJUnit4)
}

tasks.test { testLogging.showStandardStreams = true }

/**
 * The Windows installer: build/inno/Nocturne-<version>.exe, made with Inno Setup 6 from the
 * app folder of createDistributable (see installer/Nocturne.iss for why not jpackage's MSI).
 * ISCC.exe is found in the usual install folders, or set the ISCC environment variable.
 */
val packageInno = tasks.register<Exec>("packageInno") {
    group = "compose desktop"
    description = "Builds the Windows installer with Inno Setup."
    dependsOn("createDistributable")
    val script = project.file("installer/Nocturne.iss")
    val app = layout.buildDirectory.dir("compose/binaries/main/app/Nocturne").get().asFile
    val out = layout.buildDirectory.dir("inno").get().asFile
    val iscc = listOfNotNull(
        System.getenv("ISCC"),
        System.getenv("LOCALAPPDATA")?.let { "$it\\Programs\\Inno Setup 6\\ISCC.exe" },
        "C:\\Program Files (x86)\\Inno Setup 6\\ISCC.exe",
        "C:\\Program Files\\Inno Setup 6\\ISCC.exe",
    ).map(::File).firstOrNull { it.isFile }
    inputs.file(script)
    inputs.dir(app)
    outputs.dir(out)
    executable = iscc?.path ?: "ISCC.exe"
    args(
        "/Q",
        "/DAppVersion=$nocturneVersion",
        "/DSourceDir=$app",
        "/DOutputDir=$out",
        "/DIconFile=${project.file("icons/nocturne.ico")}",
        script.path,
    )
}

compose.desktop {
    application {
        mainClass = "dev.spooteer.desktop.MainKt"
        jvmArgs += listOf("-Xmx768m", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            // The installer people download is made by packageInno (Inno Setup), not by these.
            targetFormats(TargetFormat.Msi)
            packageName = "Nocturne"
            packageVersion = nocturneVersion
            description = "Pemutar musik tanpa iklan"
            vendor = "Nocturne"
            // From suggestRuntimeModules, plus TLS ciphers, locales and modules used by reflection.
            modules(
                "java.instrument", "java.net.http", "jdk.dynalink", "jdk.jfr", "jdk.unsupported",
                "java.logging", "java.management", "java.naming", "java.scripting", "java.sql",
                "jdk.crypto.ec", "jdk.charsets", "jdk.localedata", "jdk.zipfs",
            )
            windows {
                iconFile.set(project.file("icons/nocturne.ico"))
                menuGroup = "Nocturne"
                shortcut = true
                menu = true
                dirChooser = true
                perUserInstall = true
                // Fixed id: a newer installer upgrades the installed app instead of adding a second one.
                upgradeUuid = "5b7f3c2e-8a41-4d6b-9f0e-2c1a7d93e4b8"
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}

