import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// 发布签名：仓库根目录 keystore.properties（已 .gitignore，不进 Git）存在时用正式证书；
// 不存在时（如他人 clone 后本地构建）回退 debug 签名，保证项目可直接跑起来。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) FileInputStream(keystorePropsFile).use { load(it) }
}

android {
    namespace = "com.muse.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.muse.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 5
        versionName = "0.2.0"
        vectorDrawables { useSupportLibrary = true }

        // 只打 arm64-v8a（ADR-013 用户确认）。模拟器调试用 -Pmuse.emulator 加 x86_64（APK +60MB）
        ndk {
            abiFilters += "arm64-v8a"
            if (providers.gradleProperty("muse.emulator").isPresent) abiFilters += "x86_64"
        }

        // Node 运行时 JNI 桥接（core:noderuntime 的 native 侧）
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_shared"
                // libnode.so 头文件不在仓库内，由 scripts/fetch-nodejs-mobile.ps1 放到 SDK 旁
                arguments += "-DMUSE_NODE_HEADERS=${nodeHeadersDir()}"
                cppFlags += "-std=c++17"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        if (keystorePropsFile.exists()) {
            signingConfigs {
                create("release") {
                    storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                    storePassword = keystoreProps.getProperty("storePassword")
                    keyAlias = keystoreProps.getProperty("keyAlias")
                    keyPassword = keystoreProps.getProperty("keyPassword")
                }
            }
        }
        release {
            // R8：缩体积 + 增加逆向难度；规则见 proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (keystorePropsFile.exists()) {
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
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
        // libnode.so 不压缩直接 mmap（manifest extractNativeLibs=false）
        jniLibs { useLegacyPackaging = false }
    }
}

fun nodeHeadersDir(): String {
    val env = System.getenv("MUSE_NODE_HEADERS")
    if (!env.isNullOrBlank()) return env
    val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: throw GradleException("设置 ANDROID_HOME 或 MUSE_NODE_HEADERS 以定位 nodejs-mobile 头文件")
    return File(sdk, "../nodejs-mobile-headers/node").absolutePath
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:design"))
    implementation(project(":core:database"))
    implementation(project(":core:provider"))
    implementation(project(":core:player"))
    implementation(project(":core:lyrics"))
    implementation(project(":core:noderuntime"))
    implementation(project(":core:plugin"))

    // AndroidX
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    // Compose
    val bom = platform(libs.compose.bom)
    implementation(bom)
    androidTestImplementation(bom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    // Media3
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.common)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // 网络
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)

    // 图片
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
}
