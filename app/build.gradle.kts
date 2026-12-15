import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 从 local.properties 读 release 签名配置（该文件已在 .gitignore）。
// 没有配置时 release 构建会报错，避免误产出未签名包。
val releaseProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.kuguatf.tvmediabridge"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kuguatf.tvmediabridge"
        minSdk = 26
        targetSdk = 34
        versionCode = 30
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(releaseProps.getProperty("RELEASE_STORE_FILE", "release.keystore"))
            keyAlias = releaseProps.getProperty("RELEASE_KEY_ALIAS", "tvmedia-bridge")
            storePassword = releaseProps.getProperty("RELEASE_STORE_PASSWORD")
            // PKCS12 keystore 的 key 密码与 store 密码相同（keytool 已忽略 -keypass）
            keyPassword = releaseProps.getProperty("RELEASE_KEY_PASSWORD")
                ?: releaseProps.getProperty("RELEASE_STORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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
        buildConfig = true
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.1")

    testImplementation("junit:junit:4.13.2")
}
