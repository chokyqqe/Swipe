plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "org.example.swipe"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.example.swipe"
        minSdk = 30
        targetSdk = 36
        versionCode = 6
        versionName = "0.1.5"
    }
    flavorDimensions += "edition"
    productFlavors {
        create("mainline") {
            dimension = "edition"
            resValue("string", "swipe_app_name", "Swipe")
        }
        create("existing") {
            dimension = "edition"
            applicationIdSuffix = ".preview"
            resValue("string", "swipe_app_name", "Swipe Preview")
        }
        create("violet") {
            dimension = "edition"
            applicationIdSuffix = ".preview.violet"
            resValue("string", "swipe_app_name", "Swipe Violet")
        }
        create("design") {
            dimension = "edition"
            applicationIdSuffix = ".preview.design"
            resValue("string", "swipe_app_name", "Swipe Design")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
