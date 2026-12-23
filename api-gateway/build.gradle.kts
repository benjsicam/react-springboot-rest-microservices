// The REST API of the blog: auth with JWT cookies, posts, comments, search and live events over server-sent events,
// answered by the gRPC microservices.
plugins {
    id("blog.service-conventions")
}

dependencies {
    implementation(project(":libs:platform"))
    implementation(project(":proto"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    // Signs and verifies the JWTs of the cookies (Nimbus JOSE)
    implementation("org.springframework.security:spring-security-oauth2-jose")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-grpc-client")
    // The grpc.health.v1 client of the readiness probe
    implementation("io.grpc:grpc-services")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation(libs.springdoc.webmvc.ui)

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    // The fake microservices of the end-to-end tests are gRPC services, served in-process
    testImplementation("org.springframework.boot:spring-boot-starter-grpc-server")
    testImplementation("org.springframework.boot:spring-boot-starter-grpc-server-test")
    testImplementation("io.grpc:grpc-inprocess")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("com.redis:testcontainers-redis")
}

// The end-to-end tests serve their fake microservices over Spring gRPC's in-process test transport, whose server name
// is one per JVM: two application contexts in one JVM would take each other's server. So the tests of the production
// profile, which need a context of their own, run in a JVM of their own, after the others.
tasks.named<Test>("integrationTest") {
    exclude("**/ProductionE2eIT.class")
    // -Popenapi.update=true rewrites openapi.json from the code (see OpenApiDocumentE2eIT)
    systemProperty("openapi.update", providers.gradleProperty("openapi.update").getOrElse("false"))
}

val productionIntegrationTest = tasks.register<Test>("productionIntegrationTest") {
    description = "Runs the end-to-end tests of the production profile, in a JVM of their own."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/ProductionE2eIT.class")
    shouldRunAfter(tasks.named("integrationTest"))
}

tasks.named("check") {
    dependsOn(productionIntegrationTest)
}
