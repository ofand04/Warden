plugins {
    alias(libs.plugins.android.application)
}

android {

    namespace = "io.github.ofand04.warden"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.ofand04.warden"
        minSdk = 27
        targetSdk = 37
        versionCode = ((project.findProperty("versionCode") as String?) ?: "1").toInt()
        versionName = (project.findProperty("versionName") as String?) ?: "1.0.0"
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    signingConfigs {
        val keystorePath: String? = System.getenv("KEYSTORE_PATH")
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // keep the build straightforward: no code shrinking, nothing for R8 to strip by mistake
            optimization {
                enable = false
            }
            signingConfig = if (System.getenv("KEYSTORE_PATH") != null) {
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
        viewBinding = true
        buildConfig = true
    }

    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        includeInApk = false
        // Disables dependency metadata when building Android App Bundles.
        includeInBundle = false
    }

}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.navigation.ui.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.localbroadcastmanager)
}
