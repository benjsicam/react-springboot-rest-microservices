// What every service of the blog shares: request ids, logging and tracing defaults, and the gRPC plumbing (call
// logging, error statuses, health checks, client deadlines).
plugins {
    id("blog.library-conventions")
}

dependencies {
    api("org.springframework.boot:spring-boot-autoconfigure")
    api("org.springframework.grpc:spring-grpc-core")
    api("io.grpc:grpc-services")
    api("io.grpc:grpc-stub")
    api("org.slf4j:slf4j-api")
    // Optional: the services that trace their calls bring it, and the request id then tags the call's span
    compileOnly("io.micrometer:micrometer-tracing")
    compileOnly("org.springframework.boot:spring-boot-grpc-server")
    // Optional: the services that observe their gRPC calls bring it, and the probes' calls are then left out
    compileOnly("io.micrometer:micrometer-core")

    testImplementation("io.micrometer:micrometer-tracing")
    testImplementation("io.micrometer:micrometer-core")
    testImplementation("org.springframework.boot:spring-boot-starter-grpc-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-grpc-client")
    testImplementation("io.grpc:grpc-inprocess")
    testImplementation("io.grpc:grpc-testing")
}
