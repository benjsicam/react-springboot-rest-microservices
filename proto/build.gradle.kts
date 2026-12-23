// The gRPC contracts between the gateway and the microservices: the .proto files in src/main/proto, compiled into
// Java messages and stubs at build time.
plugins {
    id("blog.library-conventions")
    alias(libs.plugins.protobuf)
}

dependencies {
    api("com.google.protobuf:protobuf-java")
    api("com.google.protobuf:protobuf-java-util")
    api("io.grpc:grpc-protobuf")
    api("io.grpc:grpc-stub")
    api("io.grpc:grpc-services")
}

protobuf {
    protoc {
        artifact = libs.protobuf.compiler.get().toString()
    }
    plugins {
        create("grpc") {
            artifact = libs.grpc.compiler.get().toString()
        }
    }
    generateProtoTasks {
        all().configureEach {
            plugins {
                // Without javax.annotation.Generated, which is not on the classpath
                create("grpc") {
                    option("@generated=omit")
                }
            }
        }
    }
}

// Generated code only: nothing to cover
tasks.named("jacocoTestCoverageVerification") {
    enabled = false
}
