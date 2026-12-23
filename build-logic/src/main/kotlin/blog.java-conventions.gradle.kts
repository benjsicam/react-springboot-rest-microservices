// Every Java project: Java 27, Spring Boot's dependency versions, the compiler's lint warnings, the unit and
// integration tests, their coverage gate, and the code style.
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    java
    jacoco
    id("com.diffplug.spotless")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val springBootBom = libs.findLibrary("spring-boot-bom").get()

/** The share of lines and branches that the tests of each project must cover: `check` fails below it. */
val coverageMinimum = "0.85".toBigDecimal()

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(27)
    }
}

dependencies {
    // The Spring Boot BOM pins every library that it knows, in every configuration, the annotation processors' too
    implementation(platform(springBootBom))
    annotationProcessor(platform(springBootBom))
    testImplementation(platform(springBootBom))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 27
    // -parameters: Spring binds request parameters and configuration properties by parameter name
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial,-classfile"))
}

// The unit tests (*Test) run in `test`, and the integration tests (*IT), which start containers with Testcontainers,
// in `integrationTest` after them. Both run the same test classes and resources, and `check` runs both.
tasks.named<Test>("test") {
    description = "Runs the unit tests."
    exclude("**/*IT.class")
}

val integrationTest = tasks.register<Test>("integrationTest") {
    description = "Runs the integration tests (*IT), which need Docker."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/*IT.class")
    shouldRunAfter(tasks.test)
}

// Mockito's jar, which the tests load as an agent: the JDK warns about agents that attach themselves at run time
val mockitoAgent = configurations.testRuntimeClasspath.get().incoming.artifactView {
    componentFilter { it is ModuleComponentIdentifier && it.module == "mockito-core" }
}.files

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // A project may have unit tests only, or integration tests only
    failOnNoDiscoveredTests = false
    val agent = mockitoAgent
    inputs.files(agent).withPropertyName("mockitoAgent").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-javaagent:${agent.singleFile}") })
    jvmArgs("-XX:+EnableDynamicAgentLoading")
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

jacoco {
    toolVersion = libs.findVersion("jacoco").get().requiredVersion
}

// Coverage counts the unit and the integration tests together: every test task of the project writes its own data to
// build/jacoco, and the report and the check read them all, after every test task has run
val coverageData = layout.buildDirectory.dir("jacoco").map { dir -> dir.asFileTree.matching { include("*.exec") } }

tasks.named<JacocoReport>("jacocoTestReport") {
    executionData.setFrom(coverageData)
    mustRunAfter(tasks.withType<Test>())
    reports {
        xml.required = true
        html.required = true
    }
}

tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    executionData.setFrom(coverageData)
    dependsOn(tasks.withType<Test>())
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = coverageMinimum
            }
            limit {
                counter = "BRANCH"
                minimum = coverageMinimum
            }
        }
    }
    finalizedBy(tasks.named("jacocoTestReport"))
}

tasks.named("check") {
    dependsOn(integrationTest, tasks.named("jacocoTestCoverageVerification"))
}

spotless {
    java {
        // The sources only: never the gRPC code generated under build/
        target("src/*/java/**/*.java")
        // google-java-format in its 4-space style (palantir-java-format does not run on Java 27 yet)
        googleJavaFormat(libs.findVersion("google-java-format").get().requiredVersion).aosp()
        importOrder()
        formatAnnotations()
    }
}
