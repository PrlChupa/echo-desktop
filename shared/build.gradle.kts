import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Platform-free code shared by the Android app and the desktop app:
// YouTube search and audio links, the library (favorites, playlists, history) and "My wave".
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
    api("com.squareup.okhttp3:okhttp:5.5.1")
    // The JSON NewPipeExtractor answers in; it ships it at runtime, the audio fast path reads it.
    compileOnly("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    // The desktop app adds org.json itself.
    compileOnly("org.json:json:20260814")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    testImplementation("org.json:json:20260814")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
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
