import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.1.0"
    kotlin("plugin.serialization") version "2.1.0"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
}

repositories {
    mavenCentral()
    google()
    maven("https://jitpack.io")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.ui)
    implementation(compose.materialIconsExtended)
    implementation(compose.desktop.currentOs)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")

    // Audio playback engine: FFmpeg decode -> Java sound. Bundled natives
    // cover Windows (x86_64), macOS (x86_64 + arm64) and Linux (x86_64).
    implementation("org.bytedeco:javacv:1.5.11")
    implementation("org.bytedeco:javacpp:1.5.11")
    implementation("org.bytedeco:ffmpeg-platform:7.1-1.5.11")
}

// Portable distribution: jars + launcher scripts. Runs on any OS that has
// Java 17+ installed (macOS included) — no jpackage needed.
tasks.register<Zip>("portableDist") {
    group = "distribution"
    archiveBaseName.set("Aaravune")
    archiveVersion.set("1.0.0")
    archiveClassifier.set("portable")
    destinationDirectory.set(layout.buildDirectory.dir("portable"))

    // app jar + every runtime dependency into lib/
    from(tasks.named("jar")) { into("lib") } // auto-wires the jar dependency
    from(configurations.runtimeClasspath) { into("lib") }

    from(file("portable/run.sh")) { filePermissions { unix("rwxr-xr-x") } }
    from(file("portable/run.bat"))
    from(file("portable/README.txt"))
}

compose.desktop {
    application {
        mainClass = "com.artify.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.AppImage, TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg)
            packageName = "Aaravune"
            packageVersion = "1.0.0"
            description = "Aaravune — Artify for Desktop"
            vendor = "Artify"
            modules("java.naming", "java.management", "jdk.crypto.ec", "jdk.unsupported", "java.net.http")
            includeAllModules = true
        }
    }
}
