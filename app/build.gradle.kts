import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// 签名信息不入库；没有 keystore.properties 时 release 照常构建，只是不签名
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "io.github.littlemiaoo.passkeyswitch"
    // Compose 1.13.1（BOM 2026.12.00）要求 compileSdk ≥ 37.1，取 37.2（仍是 API 37）
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.littlemiaoo.passkeyswitch"
        minSdk = 34
        // 不上架 Play；取 36 可避开 Android 17 对 targetSdk ≥ 37 强制的局域网权限
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (!keystoreProperties.isEmpty) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                // keytool 默认生成的 PKCS12 密钥库里，密钥和密钥库用同一个密码
                keyPassword = keystoreProperties.getProperty("storePassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            // BouncyCastle 的几个 jar 带有同名文件
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/NOTICE.md",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    androidResources {
        localeFilters += listOf("en", "zh-rCN")
        generateLocaleConfig = true
    }
}

// release 的文件名带上应用名和版本号，未签名的包要能从名字看出来
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val suffix = if (keystoreProperties.isEmpty) "-unsigned" else ""
        variant.outputs.forEach { output ->
            output.outputFileName.set(output.versionName.map { "CredSwitcher-$it$suffix.apk" })
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kadb)
    implementation(libs.kadb.mdns)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
