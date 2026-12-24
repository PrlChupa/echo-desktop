import java.util.Base64
import org.jetbrains.compose.desktop.application.dsl.AotMode
import org.jetbrains.compose.desktop.application.dsl.JvmApplicationBuildType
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
val echoVersion = "1.0.50"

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
    // Frosted glass for the player bar, the same library as on Android.
    implementation("dev.chrisbanes.haze:haze:2.2.0")
    implementation("dev.chrisbanes.haze:haze-blur:2.2.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.compose.ui:ui-test-junit4:$composeVersion")
}

/**
 * The VLC plugins Echo uses. Echo only plays audio (--no-video): YouTube's webm/opus and
 * m4a/aac over https, the same files from its own cache server on http://127.0.0.1, through
 * Windows' audio output, with an equalizer (the crossfade gain is its preamp). Everything else
 * VLC has (video, subtitles, its own windows, discs, streaming out, Lua) stays out: 130 MB less
 * to download and install. A plugin missing here means "no sound" for that kind of file, so
 * check with the live tests (PlayerLiveTest, LevelsLiveTest) after changing the list.
 */
val vlcPlugins = listOf(
    // Where the audio comes from: the cache server (http), YouTube (https), files on disk.
    "access/libhttp_plugin.dll", "access/libhttps_plugin.dll", "access/libfilesystem_plugin.dll",
    // TLS for https, and the keystores https asks for credentials (none are kept).
    "misc/libgnutls_plugin.dll", "keystore/*",
    // Buffering and tag skipping between the network and the demuxer.
    "stream_filter/libprefetch_plugin.dll", "stream_filter/libcache_read_plugin.dll",
    "stream_filter/libcache_block_plugin.dll", "stream_filter/libskiptags_plugin.dll",
    "stream_filter/libinflate_plugin.dll",
    // Containers: webm (mkv), m4a (mp4), ogg, raw mp3/aac (es), wav, flac.
    "demux/libmkv_plugin.dll", "demux/libmp4_plugin.dll", "demux/libogg_plugin.dll",
    "demux/libes_plugin.dll", "demux/libwav_plugin.dll", "demux/libflacsys_plugin.dll",
    "packetizer/libpacketizer_mpeg4audio_plugin.dll", "packetizer/libpacketizer_mpegaudio_plugin.dll",
    "packetizer/libpacketizer_flac_plugin.dll", "packetizer/libpacketizer_copy_plugin.dll",
    // Decoders: opus, vorbis, aac, mp3, flac, plain PCM (also the encoder for the levels' WAV).
    "codec/libopus_plugin.dll", "codec/libvorbis_plugin.dll", "codec/libfaad_plugin.dll",
    "codec/libmpg123_plugin.dll", "codec/libflac_plugin.dll", "codec/libaraw_plugin.dll",
    // The sound path: format and rate converters, channel mixers, the equalizer, tempo, the mixer.
    "audio_filter/libaudio_format_plugin.dll", "audio_filter/libsamplerate_plugin.dll",
    "audio_filter/libspeex_resampler_plugin.dll", "audio_filter/libugly_resampler_plugin.dll",
    "audio_filter/libtrivial_channel_mixer_plugin.dll", "audio_filter/libsimple_channel_mixer_plugin.dll",
    "audio_filter/libremap_plugin.dll", "audio_filter/libequalizer_plugin.dll",
    "audio_filter/libscaletempo_plugin.dll", "audio_mixer/*",
    // Windows' audio outputs (mmdevice with wasapi first, the older ones as a fallback).
    "audio_output/*",
    // The equalizer's levels (Player.levels): transcode to 16-bit PCM, written as a WAV file.
    "stream_out/libstream_out_transcode_plugin.dll", "stream_out/libstream_out_standard_plugin.dll",
    "mux/libmux_wav_plugin.dll", "access_output/libaccess_output_file_plugin.dll",
)

/**
 * VLC inside the app: libVLC and the plugins above, plus its licence and credits. Taken from an
 * installed 64-bit VLC 3 (VLC_HOME, or the usual folder); the app looks for this copy first (see
 * BundledVlc), so a listener needs nothing but Echo's installer. Its plugin list (plugins.dat) is
 * made on the listener's computer, for these files (BundledVlc.refreshPluginList).
 * VLC is free software (LGPL/GPL): it may be passed on like this, with COPYING.txt alongside.
 */
val appResources = layout.buildDirectory.dir("app-resources")
val vlcHome = providers.environmentVariable("VLC_HOME").orElse("C:/Program Files/VideoLAN/VLC")
val bundleVlc by tasks.registering(Sync::class) {
    val home = file(vlcHome.get())
    inputs.property("plugins", vlcPlugins)
    doFirst {
        check(File(home, "libvlc.dll").isFile) {
            "VLC 3 (64-bit) not found in $home: install it (winget install VideoLAN.VLC) or set VLC_HOME"
        }
        val missing = vlcPlugins.filter { !it.endsWith("*") && !File(home, "plugins/$it").isFile }
        check(missing.isEmpty()) { "Not in this VLC ($home): $missing" }
    }
    from(home) {
        include("libvlc.dll", "libvlccore.dll")
        include(vlcPlugins.map { "plugins/$it" })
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
            "-Xms32m",
            "-Xmx768m",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=30",
            "-XX:G1PeriodicGCInterval=60000",
            // What Java keeps for itself beside the heap: it sizes that by the number of cores (20
            // threads' worth of collector on a big laptop), far more than a heap this small needs.
            "-XX:ReservedCodeCacheSize=64m",
            "-XX:ParallelGCThreads=4",
            "-XX:ConcGCThreads=1",
            // Skia keeps textures and shapes it might need again: no more than this many bytes of them.
            "-Dskiko.gpu.resourceCacheLimit=67108864",
        )
        // Faster start (AppCDS): on its first run the app writes the classes it loaded, already
        // parsed and checked, to app/app.jsa (the install folder is the user's own, so writable);
        // later starts map that file instead of reading and verifying hundreds of jars again.
        // The runtime also gets the JDK's own archive (lib/server/classes.jsa), which this needs.
        // After an update the old file no longer matches the jars, and Java then only ignores it
        // (JDK 21 doesn't write a new one over it), so the installer deletes it (close-echo.ps1):
        // the new version starts the usual way once and writes its own as it exits.
        // The plugin offers this only for the release build type (with ProGuard); ours is set on
        // the default one, which packageExe builds, through the plugin's internal getter.
        val defaultBuildType = buildTypes.javaClass.getMethod("getDefault\$compose").invoke(buildTypes) as JvmApplicationBuildType
        defaultBuildType.aot { mode = AotMode.AppCdsAuto }
        // The installer is built from the release build (packageReleaseExe): ProGuard leaves out the
        // library code Echo never calls. Names stay as they are, so error reports stay readable,
        // and nothing is rewritten: only whole unused classes and methods go.
        buildTypes.release {
            aot { mode = AotMode.AppCdsAuto }
            proguard {
                obfuscate = false
                optimize = false
                configurationFiles.from(file("packaging/echo.pro"))
            }
        }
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
                // The dialogs are Echo's own (packaging/main.wxs): the folder, each shortcut,
                // starting with Windows. dirChooser only makes jpackage link WiX's dialog library.
                perUserInstall = true
                menu = true
                menuGroup = "Echo"
                shortcut = true
                dirChooser = true
                // Fixed, so a newer installer replaces the old version instead of adding a second one.
                upgradeUuid = "5b0c8a3e-7f2d-4c61-9e8a-3d1f6b2a9c47"
            }
        }
    }
}

// The bundled Java's classes are kept zipped: 28 MB less on the listener's disk. They are unzipped
// once: later starts take them from the archive of loaded classes (see AppCDS above). The plugin's
// setting for it is internal, hence the reflection.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask>().configureEach {
    val zip = Class.forName("org.jetbrains.compose.desktop.application.internal.RuntimeCompressionLevel").enumConstants.first { "$it" == "ZIP" }
    @Suppress("UNCHECKED_CAST")
    (javaClass.getMethod("getCompressionLevel\$compose").invoke(this) as Property<Any>).set(zip)
}

// The installer's own dialogs (in Russian, packaging/echo-ru.wxl, dark, pictures in packaging/art) and the closing of a running
// Echo before its files are replaced: see packaging/main.wxs.
// jpackage takes the last --resource-dir it is given, and on Windows the plugin's own is empty.
val installerResources = layout.buildDirectory.dir("installer-resources")
val prepareInstallerResources by tasks.registering {
    val template = file("packaging/main.wxs")
    val script = file("packaging/close-echo.ps1")
    val texts = file("packaging/echo-ru.wxl")
    // The dialogs' pictures, drawn by packaging/InstallerArt.java.
    val art = file("packaging/art")
    val app = compose.desktop.application.nativeDistributions.packageName ?: "Echo"
    val vendor = compose.desktop.application.nativeDistributions.vendor ?: "Echo"
    inputs.files(template, script, texts)
    inputs.dir(art)
    inputs.property("app", app)
    inputs.property("vendor", vendor)
    outputs.dir(installerResources)
    doLast {
        val filled = script.readText().replace("@APP@", app).replace("@VENDOR@", vendor)
        // -EncodedCommand wants UTF-16LE in Base64; it spares the script every quoting rule of MSI.
        val encoded = Base64.getEncoder().encodeToString(filled.toByteArray(Charsets.UTF_16LE))
        val out = installerResources.get().asFile.apply { deleteRecursively(); mkdirs() }
        art.copyRecursively(File(out, "art"), overwrite = true)
        val artPath = File(out, "art").absolutePath + File.separator
        File(out, "main.wxs").writeText(
            template.readText().replace("@CLOSE_ECHO@", encoded).replace("@ART@", artPath)
        )
        texts.copyTo(File(out, texts.name), overwrite = true)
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
    // The live tests play with the VLC that goes into the installer (only its chosen plugins),
    // not the whole one installed on this computer.
    dependsOn(bundleVlc)
    systemProperty("compose.application.resources.dir", appResources.get().dir("windows").asFile.absolutePath)
    doFirst {
        scratch.deleteRecursively()
        scratch.mkdirs()
    }
}

// The app's own resources (VLC) are copied in before every run and every installer.
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(bundleVlc) }

// The JDK's archive comes twice (see aot above): classes_nocoops.jsa is for heaps over 32 GB,
// which -Xmx768m never is. 12 MB less to install.
// jvm.lib is only for compiling against Java.
for ((task, build) in listOf("createRuntimeImage" to "main", "createReleaseRuntimeImage" to "main-release")) {
    tasks.matching { it.name == task }.configureEach {
        doLast {
            fileTree(layout.buildDirectory.dir("compose/tmp/$build/runtime")) { include("bin/server/classes_nocoops.jsa", "lib/jvm.lib") }
                .forEach { it.delete() }
        }
    }
}
