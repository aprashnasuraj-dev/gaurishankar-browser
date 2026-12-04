import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

val echoOnlyBuild = providers.gradleProperty("echoOnly").orNull == "true"

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gaurishankar.pantheon"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.gaurishankar.browser"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "5.1.0-proofshield-rebuild"
        ndk { abiFilters += "arm64-v8a" }
        vectorDrawables.useSupportLibrary = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isDebuggable = true
            isMinifyEnabled = false
        }
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        viewBinding = false
    }

    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf(
            "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES",
            "META-INF/LICENSE*", "META-INF/NOTICE*"
        )
    }

    testOptions.unitTests.isIncludeAndroidResources = false

    if (!echoOnlyBuild) {
        sourceSets.getByName("main").java.srcDir("src/prime/java")
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

tasks.register("verifyChecksum") {
    doLast {
        val apk = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk").get().asFile
        check(apk.isFile) { "Debug APK not found: ${apk.absolutePath}" }
        val md = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                md.update(buffer, 0, read)
            }
        }
        println(md.digest().joinToString("") { byte -> "%02x".format(byte) } + "  " + apk.absolutePath)
    }
}

dependencies {
    // Runtime dependency versions are pinned and verified; no AndroidX UI dependency.
    implementation(project(":core-model"))
    implementation(project(":browser-kernel"))
    implementation(project(":engine-gecko"))
    implementation(project(":feature-hud"))
    implementation(project(":feature-modes"))
    implementation(project(":data-local"))
    implementation(project(":security"))
    implementation(project(":webext-core"))
    // Room already resolves coroutines 1.8.1. A second vendored version causes duplicate classes.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation(files("libs/snakeyaml-engine-2.3.jar"))

    testImplementation(files("libs/junit-4.13.2.jar"))
    testImplementation(files("libs/hamcrest-core-1.3.jar"))
}
