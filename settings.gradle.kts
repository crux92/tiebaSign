// Repository order: Aliyun mirrors first, official sources as fallback.
//
// Gradle tries repositories in declaration order, and an unreachable repository
// costs a full connection timeout before falling through. Putting google() and
// mavenCentral() first makes every dependency resolution stall on timeouts in
// mainland China. Once a mirror serves an artifact the later repos are not
// consulted, so listing extras costs nothing.
//
// If you build where the official sources are reachable (or via a corporate
// proxy), move google()/mavenCentral() to the top and drop the mirror lines.
pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")

        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")

        google()
        mavenCentral()
    }
}

rootProject.name = "tiebaSign"
include(":app")
