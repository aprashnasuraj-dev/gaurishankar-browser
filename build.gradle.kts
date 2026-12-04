import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.artifacts.dsl.LockMode

plugins {
    id("com.android.application") version "8.13.2" apply false
    id("com.android.library") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.kapt") version "2.4.21" apply false
}

allprojects {
    dependencyLocking {
        lockAllConfigurations()
        lockMode.set(LockMode.STRICT)
    }

    // Gradle 8.13 does not allow failOnDynamicVersions() together with dependency
    // locking. Enforce the same source-policy intent before resolution instead.
    configurations.configureEach {
        withDependencies {
            filterIsInstance<ExternalModuleDependency>().forEach { dependency ->
                val version = dependency.version.orEmpty()
                check(
                    version.isBlank() ||
                        (!version.contains("+") &&
                            !version.startsWith("latest.", ignoreCase = true) &&
                            !version.startsWith("[") &&
                            !version.startsWith("("))
                ) {
                    "Dynamic dependency versions are forbidden: ${dependency.group}:${dependency.name}:$version"
                }
                check(!dependency.isChanging) {
                    "Changing dependencies are forbidden: ${dependency.group}:${dependency.name}:$version"
                }
            }
        }
    }
}
