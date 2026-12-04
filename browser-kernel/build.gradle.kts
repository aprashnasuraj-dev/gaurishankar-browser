plugins { kotlin("jvm") }

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core-model"))
    testImplementation(files("../app/libs/junit-4.13.2.jar"))
    testImplementation(files("../app/libs/hamcrest-core-1.3.jar"))
}
