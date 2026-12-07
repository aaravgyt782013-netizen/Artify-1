import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(17)

    jvm()

    listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach { target ->
        target.binaries.framework {
            baseName = "ArtifyKit"
            isStatic = true
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation(compose.materialIconsExtended)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
                implementation("io.ktor:ktor-client-core:3.0.3")
            }
        }
        val jvmMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("io.ktor:ktor-client-okhttp:3.0.3")
            }
        }
        configure(listOf(iosArm64Main, iosSimulatorArm64Main, iosX64Main)) {
            dependencies {
                implementation("io.ktor:ktor-client-darwin:3.0.3")
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.artify.multiplatform.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg)
            packageName = "Aaravune"
            packageVersion = "1.0.0"
            // ProGuard (default-on in CMP 1.7 for release packaging) chokes on
            // OkHttp's android.* / conscrypt references — ship unminified.
            proguard {
                isEnabled = false
            }
        }
    }
}
