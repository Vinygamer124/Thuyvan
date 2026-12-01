import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Khoá ký CỐ ĐỊNH: mọi bản build (debug lẫn release, máy bạn lẫn GitHub Actions) dùng cùng một chữ ký → cài đè được.
val ks = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.creatortools.thuyvan"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.creatortools.thuyvan"
        minSdk = 26
        targetSdk = 35
        // versionCode tăng theo số lần chạy workflow (-PvCode=...) để bản mới luôn cài đè được bản cũ
        val vc = (project.findProperty("vCode") as String?)?.toIntOrNull() ?: 1
        versionCode = vc
        versionName = "1.0.$vc"
    }

    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("keystore/thuyvan-release.p12")
            storeType = "pkcs12"
            storePassword = ks.getProperty("storePassword")
            keyAlias = ks.getProperty("keyAlias")
            keyPassword = ks.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("fixed")
            isMinifyEnabled = false
        }
        debug {
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
