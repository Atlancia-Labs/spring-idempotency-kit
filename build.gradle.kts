plugins {
    java
    signing
    id("com.vanniktech.maven.publish") version "0.37.0"
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "io.github.atlancia-labs"
version = findProperty("version")?.toString()?.takeIf { it != "unspecified" } ?: "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-aspectj")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")

    compileOnly("org.springframework.boot:spring-boot-starter-webmvc")
    compileOnly("io.micrometer:micrometer-core")

    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("io.micrometer:micrometer-core")
    testImplementation("org.springframework.boot:spring-boot-micrometer-metrics")

    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    enabled = false
}

tasks.named<Jar>("jar") {
    enabled = true
    // The Spring Boot plugin would otherwise name it "-plain", leaving Maven users without a jar
    archiveClassifier.set("")
}

tasks.withType<GenerateModuleMetadata> {
    suppressedValidationErrors.add("enforced-platform")
    suppressedValidationErrors.add("dependencies-without-versions")
}

signing {
    val signingKeyId = findProperty("signingInMemoryKeyId") as String?
    val signingKey = findProperty("signingInMemoryKey") as String?
    val signingPassword = findProperty("signingInMemoryKeyPassword") as String?
    if (signingKey != null) {
        useInMemoryPgpKeys(signingKeyId, signingKey, signingPassword)
    }
    isRequired = signingKey != null
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    pom {
        name.set("Spring Idempotency Kit")
        description.set("Spring Boot starter for idempotent REST API operations")
        url.set("https://github.com/Atlancia-Labs/spring-idempotency-kit")

        licenses {
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0")
            }
        }

        developers {
            developer {
                id.set("atlancia")
                name.set("Atlancia Labs")
                url.set("https://github.com/Atlancia-Labs")
            }
        }

        scm {
            connection.set("scm:git:git://github.com/Atlancia-Labs/spring-idempotency-kit.git")
            developerConnection.set("scm:git:ssh://github.com/Atlancia-Labs/spring-idempotency-kit.git")
            url.set("https://github.com/Atlancia-Labs/spring-idempotency-kit")
        }
    }
}

publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/Atlancia-Labs/spring-idempotency-kit")
            credentials {
                username = System.getenv("GITHUB_ACTOR") ?: ""
                password = System.getenv("GITHUB_TOKEN") ?: ""
            }
        }
    }
}
