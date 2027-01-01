import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun signingProp(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }

base {
    archivesName.set("obscura-plugin-security")
}

android {
    namespace = "id.obscura.plugin.security"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "id.obscura.plugin.security"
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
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
    compileOnly(project(":core-contract"))
    implementation(project(":plugin-ui-kit"))
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.pdfbox.android)
    testImplementation(libs.junit)
}
