import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Podpisový klíč se čte z keystore.properties (není v repozitáři) nebo z proměnných prostředí v CI.
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? = keystoreProps.getProperty(key) ?: System.getenv(env)

android {
    namespace = "cz.fotoramecek"
    compileSdk = 36

    defaultConfig {
        // ID balíčku se po registraci u Googlu nesmí měnit (viz zadání, kap. Sestavení).
        applicationId = "cz.fotoramecek"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("storeFile", "FRAME_KEYSTORE")
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = signingValue("storePassword", "FRAME_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "FRAME_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "FRAME_KEY_PASSWORD")
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val release = signingConfigs.getByName("release")
            signingConfig = if (release.storeFile != null) release else signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        // java.time apod. i na Androidu 7 (API 24–25).
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Jedna univerzální APK: aplikace nemá nativní kód.
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Nativní knihovny dekodéru HEIC komprimovat: APK je zhruba poloviční (rozbalí se při instalaci).
        jniLibs.useLegacyPackaging = true
    }
    lint {
        abortOnError = true
        // Volání API novějšího než minSdk musí build zastavit.
        error += "NewApi"
        warningsAsErrors = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.coil.compose)
    // Dekodér HEIC/AVIF pro Android 8 (platforma je umí až od 9 / 12). Volá se přes HeifAdapter.
    implementation(libs.avif.coder)

    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
}
