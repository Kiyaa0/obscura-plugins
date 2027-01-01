import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun signingProp(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }

base {
    archivesName.set("obscura-plugin-ocr")
}

android {
    namespace = "id.obscura.plugin.ocr"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "id.obscura.plugin.ocr"
        minSdk = 26
        targetSdk = 37
        versionCode = 7
        versionName = "1.0.0"
        resourceConfigurations += listOf("in", "en")
    }

    signingConfigs {
        create("release") {
            val keystorePath = signingProp("KEYSTORE_PATH")
            if (keystorePath != null) {
                val candidate = file(keystorePath)
                if (candidate.isFile) {
                    storeFile = candidate
                    storePassword = signingProp("KEYSTORE_PASSWORD")
                    keyAlias = signingProp("KEY_ALIAS")
                    keyPassword = signingProp("KEY_PASSWORD")
                }
            }
        }
    }

    buildTypes {
        release {
            val releaseSigning = signingConfigs.getByName("release")
            signingConfig = if (releaseSigning.storeFile != null) releaseSigning else signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin/**",
                "org/bouncycastle/pqc/**",
                "org/bouncycastle/x509/**",
            )
        }
    }
}

dependencies {
    implementation(project(":core-contract"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.pdfbox.android)
    testImplementation(libs.junit)
}
