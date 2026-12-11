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
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    // Android ships org.json; the desktop app adds the real jar itself.
    compileOnly("org.json:json:20260814")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
