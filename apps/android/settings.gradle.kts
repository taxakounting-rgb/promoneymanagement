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
    }
}

rootProject.name = "ProMoney"

// core/ is a separate pure-Kotlin/JVM build (no Android SDK): the domain rules
// every screen uses, tested with JUnit 5 against the same vectors as web and iOS.
// :app consumes it as com.promoney:core via dependency substitution.
// Run its tests on any JDK 17+ machine with:  ./gradlew -p core test
includeBuild("core")
include(":app")
