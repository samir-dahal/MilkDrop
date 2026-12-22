import java.io.File as JavaFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Record the upstream source actually compiled, including CI's latest-master checkout.
// No network lookup at runtime: a newer upstream commit must not misidentify this APK.
val projectmSource = rootProject.layout.projectDirectory.dir("native/projectm")
val projectmVersion = providers.fileContents(projectmSource.file("CMakeLists.txt")).asText.map { source ->
    Regex("""project\(\s*libprojectM\b[\s\S]*?\bVERSION\s+(\d+\.\d+\.\d+)""")
        .find(source)?.groupValues?.get(1) ?: "Unknown"
}.get()
val projectmEvalVersion = providers.fileContents(projectmSource.file("vendor/projectm-eval/CMakeLists.txt")).asText.map { source ->
    Regex("""project\(\s*projectm-eval\b[\s\S]*?\bVERSION\s+(\d+\.\d+\.\d+)""")
        .find(source)?.groupValues?.get(1) ?: "Unknown"
}.get()
val projectmCommit = runCatching {
    val revision = providers.exec {
        workingDir(projectmSource.asFile)
        commandLine("git", "rev-parse", "--show-toplevel", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().lines()
    // An exported engine directory inside this Git repository must not report the app's SHA.
    if (revision.firstOrNull()?.let { JavaFile(it).canonicalFile } != projectmSource.asFile.canonicalFile) null
    else revision.getOrNull(1)?.takeIf { it.matches(Regex("(?:[0-9a-f]{40}|[0-9a-f]{64})")) }
}.getOrNull() ?: "Unknown"

val castReceiverAppId = providers.gradleProperty("milkdropCastReceiverAppId")
    .orElse(providers.environmentVariable("MILKDROP_CAST_RECEIVER_APP_ID"))
    .getOrElse("").trim().uppercase()
require(castReceiverAppId.isEmpty() || castReceiverAppId.matches(Regex("[0-9A-F]{8}"))) {
    "milkdropCastReceiverAppId must be an 8-digit hexadecimal Google Cast application ID"
}
val sideloadBuild = providers.gradleProperty("milkdropSideload").orNull == "true"
val sideloadVersionName = "3.0.0"
val compactVideo = providers.gradleProperty("milkdropCompactVideo").orNull == "true"
val supportedAbis = listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
val selectedAbi = providers.gradleProperty("milkdropAbi").orNull
require(selectedAbi == null || selectedAbi in supportedAbis) {
    "milkdropAbi must be one of ${supportedAbis.joinToString()}"
}

// Use the app's NDK runtime for both libraries. LibVLC's bundled copy is older.
val libVlcArchive by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
val packageLibVlc by tasks.registering(Zip::class) {
    archiveFileName.set("libvlc-3.6.5-milkdrop.aar")
    destinationDirectory.set(layout.buildDirectory.dir("preparedDependencies"))
    inputs.files(libVlcArchive)
    from({ zipTree(libVlcArchive.singleFile) })
    exclude("jni/**/libc++_shared.so")
}

android {
    namespace = "com.milkdrop.visualizer"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.milkdrop.visualizer"
        minSdk = 21
        targetSdk = 35
        versionCode = 5
        versionName = "2.2.0"
        if (sideloadBuild) {
            versionCode = 8
            versionName = sideloadVersionName
        }
        buildConfigField("String", "PROJECTM_VERSION", "\"$projectmVersion\"")
        buildConfigField("String", "PROJECTM_EVAL_VERSION", "\"$projectmEvalVersion\"")
        buildConfigField("String", "PROJECTM_COMMIT", "\"$projectmCommit\"")
        buildConfigField("String", "CAST_RECEIVER_APP_ID", "\"$castReceiverAppId\"")

        ndk {
            abiFilters += selectedAbi?.let(::listOf) ?: supportedAbis
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                // projectM evaluates every preset's per-frame/per-vertex equations on the CPU and
                // transpiles its shaders on each preset load; built at -O0 (AGP's default for the
                // debug variant) that alone makes heavy presets lag and preset switches stall for
                // hundreds of ms. Always build native code optimized, debug APK or not.
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Personal sideloaded app: sign release with the local debug key so the optimized APK
            // installs directly. Switch to a real keystore before distributing it anywhere.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    sourceSets {
        getByName("main").java.srcDir(if (compactVideo) "src/platformVideo/java" else "src/vlcVideo/java")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    if (!compactVideo) {
        libVlcArchive("org.videolan.android:libvlc-all:3.6.5@aar")
        implementation(files(packageLibVlc))
        implementation("androidx.legacy:legacy-support-v4:1.0.0")
    }
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.mediarouter:mediarouter:1.8.1")
    implementation("com.google.android.gms:play-services-cast-framework:22.1.0")

}
