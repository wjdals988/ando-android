pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://repository.map.naver.com/archive/maven") }
            filter { includeGroup("com.naver.maps") }
        }
    }
}
rootProject.name = "Gilgyeot"
include(":app")
