pluginManagement {
    val localM2 = file("${rootDir}/.gradle_home/local-m2")
    repositories {
        if (gradle.startParameter.isOffline && localM2.exists()) {
            maven {
                url = localM2.toURI()
                metadataSources {
                    gradleMetadata()
                    mavenPom()
                    artifact()
                }
            }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    val localM2 = file("${rootDir}/.gradle_home/local-m2")
    repositories {
        if (gradle.startParameter.isOffline && localM2.exists()) {
            maven {
                url = localM2.toURI()
                metadataSources {
                    gradleMetadata()
                    mavenPom()
                    artifact()
                }
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "KineticCap"
include(":app")
