import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    kotlin("jvm") version "2.5.0"
    id("io.gitlab.arturbosch.detekt") version "1.23.8"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("org.jetbrains.dokka") version "2.3.0"
    id("org.jetbrains.dokka-javadoc") version "2.3.0"
    `java-library`
    jacoco
    `maven-publish`
}

group = "org.seekerwing"
version = "0.1"

repositories {
    mavenCentral()
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("software.amazon.awssdk:sqs:2.59.16")
    implementation("org.apache.logging.log4j:log4j-api-kotlin:1.5.0")
    implementation(platform("org.apache.logging.log4j:log4j-bom:2.26.1"))
    implementation("org.apache.logging.log4j:log4j-api")
    runtimeOnly("org.apache.logging.log4j:log4j-core")

    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.mockk:mockk:1.14.13")
    testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
    testImplementation("org.mockito:mockito-core:5.25.0")
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmDefault.set(JvmDefaultMode.DISABLE)
}

java {
    withSourcesJar()
}

// Test libraries can use the toolchain version. Keep the published library on Java 8.
tasks.compileJava {
    options.release.set(8)
}

tasks.named<KotlinJvmCompile>("compileKotlin") {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        freeCompilerArgs.add("-Xjdk-release=8")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}

detekt {
    config.setFrom("config/detekt.yml")
}

ktlint {
    version.set("1.8.0")
}

jacoco {
    toolVersion = "0.8.16"
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.84".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                // Kotlin 2 emits three unreachable continuation-label edges in the original polling code.
                minimum = "0.83".toBigDecimal()
            }
            limit {
                counter = "COMPLEXITY"
                minimum = "0.79".toBigDecimal()
            }
        }
    }
}

val dokkaJavadocJar = tasks.register<Jar>("dokkaJavadocJar") {
    archiveClassifier.set("javadoc")
    from(tasks.dokkaGeneratePublicationJavadoc.flatMap { it.outputDirectory })
}

tasks.check {
    dependsOn(tasks.jacocoTestReport, tasks.jacocoTestCoverageVerification)
}

tasks.build {
    dependsOn(tasks.dokkaGenerate, dokkaJavadocJar)
}

val projectName = "aws-sqs-consumer"

publishing {
    publications {
        register<MavenPublication>("main") {
            artifactId = projectName
            from(components["java"])
            artifact(dokkaJavadocJar)

            pom {
                name.set(projectName)
                description.set(
                    "The AWS SQS Consumer reduces time to launch a SQS Message Consumer by empowering " +
                        "developers to focus on business logic of processing the message.",
                )
                url.set("https://seekerwing.github.io/aws-sqs-consumer/")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("SeekerWing")
                        name.set("Barun Ray")
                        email.set("ray.barunray@gmail.com")
                    }
                }
                scm {
                    connection.set("scm:git:https://github.com/SeekerWing/aws-sqs-consumer.git")
                    developerConnection.set("scm:git:ssh://github.com/SeekerWing/aws-sqs-consumer.git")
                    url.set("https://github.com/SeekerWing/aws-sqs-consumer")
                }
            }
        }
    }
}
