import java.util.Properties

plugins {
    id("com.android.application")
}

val ksProps = Properties()
val ksPropsFile = rootProject.file("keystore.properties")
if (ksPropsFile.exists()) {
    ksPropsFile.inputStream().use { ksProps.load(it) }
}

val resolvedPepper: String = (
    ksProps.getProperty("seyyedVpnPepper")
        ?: System.getenv("SEYYEDVPN_PEPPER")
        ?: "OPEN_SOURCE_DEV_PEPPER"
).replace("\"", "\\\"")

val signingStorePath: String? = ksProps.getProperty("storeFile") ?: System.getenv("SIGNING_STORE_FILE")
val signingStorePass: String? = ksProps.getProperty("storePassword") ?: System.getenv("SIGNING_STORE_PASSWORD")
val signingKeyAlias: String? = ksProps.getProperty("keyAlias") ?: System.getenv("SIGNING_KEY_ALIAS")
val signingKeyPass: String? = ksProps.getProperty("keyPassword") ?: System.getenv("SIGNING_KEY_PASSWORD")
val resolvedStoreFile = if (!signingStorePath.isNullOrBlank()) file(signingStorePath) else null
val hasReleaseKey = resolvedStoreFile != null &&
    resolvedStoreFile.exists() &&
    !signingStorePass.isNullOrBlank() &&
    !signingKeyAlias.isNullOrBlank() &&
    !signingKeyPass.isNullOrBlank()

android {
    namespace = "com.seyyedvpn.client"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.seyyedvpn.client.preview"
        minSdk = 21
        targetSdk = 35
        versionCode = 453
        versionName = "4.5.3"
        buildConfigField("String", "SEYYEDVPN_PEPPER", "\"$resolvedPepper\"")
    }

    buildFeatures {
        buildConfig = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = resolvedStoreFile
                storePassword = signingStorePass
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPass
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += "mp4"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(files("libs/libv2ray.aar"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.firebase:firebase-messaging:24.1.0")
}

if (android.defaultConfig.applicationId == "com.seyyedvpn.client" && file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}










