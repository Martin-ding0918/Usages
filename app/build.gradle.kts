plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseKeystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
    ?: providers.gradleProperty("RELEASE_KEYSTORE_PATH").orNull
val releaseKeystorePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
    ?: providers.gradleProperty("RELEASE_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
    ?: providers.gradleProperty("RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
    ?: providers.gradleProperty("RELEASE_KEY_PASSWORD").orNull

val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank() &&
    file(releaseKeystorePath).exists()

val antigravityClientId = System.getenv("ANTIGRAVITY_CLIENT_ID")
    ?: providers.gradleProperty("ANTIGRAVITY_CLIENT_ID").orNull
    ?: ""
val antigravityClientSecret = System.getenv("ANTIGRAVITY_CLIENT_SECRET")
    ?: providers.gradleProperty("ANTIGRAVITY_CLIENT_SECRET").orNull
    ?: ""

android {
    namespace = "com.usages.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.usages.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.4.2"

        buildConfigField("String", "ANTIGRAVITY_CLIENT_ID", "\"${antigravityClientId.replace("\"", "\\\"")}\"")
        buildConfigField("String", "ANTIGRAVITY_CLIENT_SECRET", "\"${antigravityClientSecret.replace("\"", "\\\"")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Optional sing-box libbox.aar placed in app/libs/
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    implementation(libs.okhttp)
    implementation(libs.androidx.webkit)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)
    implementation(libs.tink.android)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
