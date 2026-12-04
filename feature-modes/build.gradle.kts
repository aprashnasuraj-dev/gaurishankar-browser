plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gaurishankar.browser.modes"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core-model"))
    testImplementation(files("../app/libs/junit-4.13.2.jar"))
    testImplementation(files("../app/libs/hamcrest-core-1.3.jar"))
}
