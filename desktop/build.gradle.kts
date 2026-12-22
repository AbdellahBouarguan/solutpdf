import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val bundledModels = listOf(
    "det_small.onnx", "cls_line.onnx",
    "rec_latin.onnx", "rec_latin.dict.txt",
    "rec_arabic.onnx", "rec_arabic.dict.txt",
    "rec_v6_small.onnx", "rec_v6_small.dict.txt",
    "doc_ori.onnx",
)

val modelsDir = rootProject.file("models")

tasks.processResources {
    from(modelsDir) {
        include(bundledModels)
        into("solutpdf/models")
    }
}

dependencies {
    implementation(project(":core"))
    implementation("org.apache.pdfbox:pdfbox:3.0.8")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "2g"
    systemProperty("solutpdf.fixtures", rootProject.file("fixtures").absolutePath)
    systemProperty("solutpdf.models", modelsDir.absolutePath)
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

compose.desktop {
    application {
        mainClass = "solutpdf.desktop.MainKt"
        jvmArgs += listOf("-Xmx2g", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi)
            packageName = "SolutPDF"
            packageVersion = "0.1.0"
            description = "Local PDF OCR: searchable PDF, TXT, and area extraction"
            vendor = "Abdellah Bouarguan"
            copyright = "© 2026 Abdellah Bouarguan. Apache-2.0"
            // Trimmed runtime: enough for Compose Desktop, PDFBox and ONNX Runtime (keeps downloads smaller)
            modules("java.desktop", "java.logging", "java.xml", "java.naming", "jdk.unsupported", "jdk.crypto.ec")
            licenseFile.set(rootProject.file("LICENSE"))
            linux {
                menuGroup = "Office"
                shortcut = true
                appCategory = "Office"
            }
            windows {
                menuGroup = "SolutPDF"
                shortcut = true
                upgradeUuid = "8f0c2a54-3c1e-4c3f-9d5e-6a8f0b7c1d2e"
            }
        }
    }
}

// Headless CLI for testing/CI: ./gradlew :desktop:run --args="convert --help"
tasks.register<JavaExec>("cli") {
    group = "application"
    description = "Run the SolutPDF headless CLI (convert / ocr-image)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("solutpdf.desktop.MainKt")
    workingDir = rootProject.projectDir
    jvmArgs("-Xmx2g", "-Dfile.encoding=UTF-8")
    systemProperty("solutpdf.models", modelsDir.absolutePath)
}
