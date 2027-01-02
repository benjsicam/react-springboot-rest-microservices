// The Java side of the blog: the gRPC contracts, the shared libraries, the microservices and the REST API gateway.
// The web app (web-app/) is built with npm, apart from Gradle.
pluginManagement {
    includeBuild("build-logic")
    // Maven Central serves the plugins' jars; the plugin portal is left for what only it has (plugin markers)
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "react-springboot-rest-microservices"

include(
    "proto",
    "libs:platform",
    "libs:data",
    "microservices:users-svc",
    "microservices:posts-svc",
    "microservices:comments-svc",
    "microservices:search-svc",
    "microservices:mailer-svc",
    "api-gateway",
)
