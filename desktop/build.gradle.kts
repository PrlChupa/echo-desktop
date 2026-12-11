import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Echo for Windows: Compose for Desktop on top of the shared data layer.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":shared"))
    val composeVersion = "1.13.0"
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation("org.jetbrains.compose.material3:material3:$composeVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.json:json:20260814")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("uk.co.caprica:vlcj:4.12.1")
    // Frosted glass for the player bar and panels, the same library as on Android.
    implementation("dev.chrisbanes.haze:haze:2.2.0")
    implementation("dev.chrisbanes.haze:haze-blur:2.2.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.compose.ui:ui-test-junit4:$composeVersion")
}

compose.desktop {
    application {
        mainClass = "dev.echo.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Echo"
            packageVersion = "1.0.2"
            // Latin only: the installer (WiX) uses code page 1252 and fails on Cyrillic.
            description = "Echo music player"
            vendor = "Echo"
            // The bundled Java has only the modules listed here; a missing one kills the app at start.
            // Check with `gradlew :desktop:suggestRuntimeModules` after adding a library.
            modules("java.instrument", "java.net.http", "jdk.dynalink", "jdk.unsupported", "java.naming")
            windows {
                // The Echo mark, drawn by tools/IconGen.java (the same as the Android icon).
                iconFile.set(project.file("icons/icon.ico"))
                // Installs for the current user, no admin rights; Start menu and desktop shortcuts.
                perUserInstall = true
                menu = true
                menuGroup = "Echo"
                shortcut = true
                dirChooser = false
                // Fixed, so a newer installer replaces the old version instead of adding a second one.
                upgradeUuid = "5b0c8a3e-7f2d-4c61-9e8a-3d1f6b2a9c47"
            }
        }
    }
}
