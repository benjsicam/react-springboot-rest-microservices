// The convention plugins of the build: one place for the Java toolchain, the compiler, the tests and their coverage
// gate, the code style, and the Spring Boot setup that the projects share.
dependencyResolutionManagement {
    // Maven Central serves the plugins' jars; the plugin portal is left for what only it has
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
