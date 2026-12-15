import java.util.Base64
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

/** The version of the app: the installer's and the one shown in settings. */
val echoVersion = "1.0.35"

// The app reads its version from a resource written here, so it is the same in tests and in the installer.
val writeVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    inputs.property("version", echoVersion)
    outputs.dir(out)
    doLast { File(out.get().asFile.apply { mkdirs() }, "echo-version.txt").writeText(echoVersion) }
}
sourceSets.main { resources.srcDir(writeVersion) }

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

/**
 * VLC, whole, inside the app: libVLC, every plugin and the Lua scripts, plus its licence and
 * credits. Taken from an installed 64-bit VLC 3 (VLC_HOME, or the usual folder); the app looks
 * for this copy first (see BundledVlc), so a listener needs nothing but Echo's installer.
 * VLC is free software (LGPL/GPL): it may be passed on like this, with COPYING.txt alongside.
 */
val appResources = layout.buildDirectory.dir("app-resources")
val vlcHome = providers.environmentVariable("VLC_HOME").orElse("C:/Program Files/VideoLAN/VLC")
val bundleVlc by tasks.registering(Sync::class) {
    val home = file(vlcHome.get())
    doFirst {
        check(File(home, "libvlc.dll").isFile) {
            "VLC 3 (64-bit) not found in $home: install it (winget install VideoLAN.VLC) or set VLC_HOME"
        }
    }
    from(home) {
        include("libvlc.dll", "libvlccore.dll", "plugins/**", "lua/**", "hrtfs/**")
        include("COPYING.txt", "AUTHORS.txt", "THANKS.txt", "README.txt", "NEWS.txt")
    }
    into(appResources.map { it.dir("windows/vlc") })
}

compose.desktop {
    application {
        mainClass = "dev.echo.desktop.MainKt"
        // A music player's heap is small: about 40 MB in use. Java would otherwise take 1/64 of
        // the computer's memory up front (380 MB on 24 GB). Start small and give memory back
        // when idle; the default collector (G1) stays, it keeps pauses short for smooth motion.
        // Pictures live outside this heap (in Skia), so the cap leaves plenty of room.
        jvmArgs += listOf(
            "-Xms64m",
            "-Xmx768m",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=30",
            "-XX:G1PeriodicGCInterval=60000",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            // VLC goes inside the installer (see bundleVlc): one setup, nothing else to install.
            appResourcesRootDir.set(appResources)
            packageName = "Echo"
            packageVersion = echoVersion
            // Latin only: the installer (WiX) uses code page 1252 and fails on Cyrillic.
            description = "Echo music player"
            vendor = "Echo"
            // The bundled Java has only the modules listed here; a missing one kills the app at start.
            // Check with `gradlew :desktop:suggestRuntimeModules` after adding a library.
            modules("java.instrument", "java.net.http", "jdk.dynalink", "jdk.unsupported", "java.naming", "jdk.management")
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

// The installer closes a running Echo before replacing its files (see packaging/main.wxs).
// jpackage takes the last --resource-dir it is given, and on Windows the plugin's own is empty.
val installerResources = layout.buildDirectory.dir("installer-resources")
val prepareInstallerResources by tasks.registering {
    val template = file("packaging/main.wxs")
    val script = file("packaging/close-echo.ps1")
    inputs.files(template, script)
    outputs.dir(installerResources)
    doLast {
        // -EncodedCommand wants UTF-16LE in Base64; it spares the script every quoting rule of MSI.
        val encoded = Base64.getEncoder().encodeToString(script.readText().toByteArray(Charsets.UTF_16LE))
        val out = installerResources.get().asFile.apply { mkdirs() }
        File(out, "main.wxs").writeText(template.readText().replace("@CLOSE_ECHO@", encoded))
    }
}
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>()
    .matching { it.name.startsWith("packageExe") || it.name.startsWith("packageMsi") || it.name.startsWith("packageReleaseExe") || it.name.startsWith("packageReleaseMsi") }
    .configureEach {
        dependsOn(prepareInstallerResources)
        // An input too, so a change to main.wxs builds the installer again.
        inputs.dir(installerResources)
        freeArgs.addAll("--resource-dir", installerResources.get().asFile.absolutePath)
    }

// Tests write their scratch files (libraries, caches, settings) under build/, not the system
// %TEMP%: it was left with thousands of them. Cleared before every run.
tasks.withType<Test>().configureEach {
    val scratch = layout.buildDirectory.dir("test-tmp").get().asFile
    systemProperty("java.io.tmpdir", scratch.absolutePath)
    doFirst {
        scratch.deleteRecursively()
        scratch.mkdirs()
    }
}

// The app's own resources (VLC) are copied in before every run and every installer.
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(bundleVlc) }
