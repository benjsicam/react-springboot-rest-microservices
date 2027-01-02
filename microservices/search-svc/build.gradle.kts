// Full-text search of the blog over gRPC: an OpenSearch index that it keeps up to date with the search feeds of the
// users, posts and comments services.
plugins {
    id("blog.service-conventions")
}

dependencies {
    implementation(project(":libs:platform"))
    implementation(project(":proto"))
    implementation("org.springframework.boot:spring-boot-starter-grpc-server")
    implementation("org.springframework.boot:spring-boot-starter-grpc-client")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation(libs.opensearch.java)
    // Optional dependencies of opensearch-java that its Apache HttpClient 5 transport needs
    implementation("org.apache.httpcomponents.client5:httpclient5")
    implementation("org.reactivestreams:reactive-streams")

    testImplementation("org.springframework.boot:spring-boot-starter-grpc-server-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation(libs.opensearch.testcontainers)
    testImplementation("io.grpc:grpc-inprocess")
}
