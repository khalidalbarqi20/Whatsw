plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.wawidget"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.wawidget"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("verCode") as String?)?.toInt() ?: 1
        versionName = "build-" + versionCode
    }
    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("whatsw.keystore")
            storePassword = "whatsw123"
            keyAlias = "whatsw"
            keyPassword = "whatsw123"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("fixed") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
