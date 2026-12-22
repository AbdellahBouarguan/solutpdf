import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val bundledModels = listOf(
    "det_small.onnx", "cls_line.onnx",
    "rec_latin.onnx", "rec_latin.dict.txt",
    "rec_arabic.onnx", "rec_arabic.dict.txt",
    "rec_v6_small.onnx", "rec_v6_small.dict.txt",
    "doc_ori.onnx",
)
val generatedAssets = layout.buildDirectory.dir("generated/solutpdfAssets")
val syncModels = tasks.register<Sync>("syncModels") {
    from(rootProject.file("models")) {
        include(bundledModels)
        into("models")
    }
    into(generatedAssets)
}

android {
    namespace = "solutpdf.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.abdellahbouarguan.solutpdf"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            // ONNX Runtime native library is shipped for 64-bit ARM phones (all current devices).
            abiFilters += listOf("arm64-v8a")
        }
        resourceConfigurations += listOf("en", "fr", "ar")
    }

    signingConfigs {
        create("release") {
            val propsFile = rootProject.file("keystore.properties")
            if (propsFile.isFile) {
                val props = Properties().apply { propsFile.inputStream().use { load(it) } }
                storeFile = rootProject.file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = if (rootProject.file("keystore.properties").isFile) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    sourceSets.getByName("main").assets.srcDir(generatedAssets)
    packaging {
        resources {
            excludes += setOf(
                "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module", "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) dependsOn(syncModels)
}

dependencies {
    implementation(project(":core")) {
        exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime")
    }
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
}
