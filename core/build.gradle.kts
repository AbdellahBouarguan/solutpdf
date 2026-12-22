plugins {
    kotlin("jvm")
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

dependencies {
    // Same API on desktop JVM and Android (android swaps in onnxruntime-android).
    api("com.microsoft.onnxruntime:onnxruntime:1.32.0")

    testImplementation(kotlin("test"))
    testImplementation("org.apache.pdfbox:pdfbox:3.0.8")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    // Tests use the downloaded model packs in <repo>/models.
    systemProperty("solutpdf.models", rootProject.file("models").absolutePath)
}
