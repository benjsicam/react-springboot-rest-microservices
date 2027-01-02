// The mails of the blog over gRPC: templates rendered with Thymeleaf, sent over SMTP.
plugins {
    id("blog.service-conventions")
}

dependencies {
    implementation(project(":libs:platform"))
    implementation(project(":proto"))
    implementation("org.springframework.boot:spring-boot-starter-grpc-server")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    testImplementation("org.springframework.boot:spring-boot-starter-grpc-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-grpc-client")
    testImplementation(libs.greenmail.junit5)
}
