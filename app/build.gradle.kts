plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.rashaforward.capture"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.rashaforward.capture"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
        buildConfigField("String", "COMMIT", "\"${System.getenv("CM_COMMIT")?.take(7) ?: "local"}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${System.getenv("SUPABASE_KEY") ?: ""}\"")
    }
    signingConfigs {
        // Codemagic injects the uploaded keystore through these variables; nothing secret lives in the repo.
        val ksPath = System.getenv("CM_KEYSTORE_PATH")
        if (ksPath != null) create("fixed") {
            storeFile = file(ksPath)
            storePassword = System.getenv("CM_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("CM_KEY_ALIAS")
            keyPassword = System.getenv("CM_KEY_PASSWORD")
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfigs.findByName("fixed")?.let { signingConfig = it }
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
