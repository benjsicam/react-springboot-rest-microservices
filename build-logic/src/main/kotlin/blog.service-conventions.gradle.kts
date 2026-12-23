// A deployable Spring Boot application: an executable jar whose layers the Dockerfile extracts.
plugins {
    id("blog.java-conventions")
    id("org.springframework.boot")
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName = "app.jar"
    // The version of the spans' service.version when SERVICE_VERSION is not set
    manifest {
        attributes("Implementation-Version" to project.version)
    }
}

// The executable jar is the only one: nothing depends on an application's plain jar
tasks.named<Jar>("jar") {
    enabled = false
}
