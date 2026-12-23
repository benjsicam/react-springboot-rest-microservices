// The posts of the blog, over gRPC: in PostgreSQL, with a read cache in Redis and the search feed of their titles
// and bodies.
plugins {
    id("blog.service-conventions")
}

dependencies {
    implementation(project(":libs:data"))
    implementation("org.springframework.boot:spring-boot-starter-grpc-server")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // A span for each SQL query, under the call that runs it
    implementation(libs.datasource.micrometer)

    testImplementation("org.springframework.boot:spring-boot-starter-grpc-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-grpc-client")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("com.redis:testcontainers-redis")
}
