import java.io.File
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.know.owlhud"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.know.owlhud"
        minSdk = 24
        targetSdk = 34
        versionCode = 3
        versionName = "1.0.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // CI 는 ~/.android/debug.keystore 를 캐시로 유지해 모든 버전이 같은 인증서로 서명되게 한다.
    // AGP 의 기본 경로 추론에 맡기지 않고 실제 파일 경로를 못박아 서명 키가 바뀌지 않게 한다.
    signingConfigs {
        getByName("debug").apply {
            val candidates = listOfNotNull(
                System.getenv("OWL_DEBUG_KEYSTORE"),
                System.getenv("HOME")?.let { "$it/.android/debug.keystore" },
                System.getProperty("user.home")?.let { "$it/.android/debug.keystore" }
            ).map { File(it) }
            val picked = candidates.firstOrNull { it.isFile }
            println("[owl] debug keystore 후보: " + candidates.joinToString { "${it.absolutePath}(exists=${it.isFile})" })
            if (picked != null) {
                storeFile = picked
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                println("[owl] debug 서명 키 = ${picked.absolutePath}")
                runCatching {
                    val ks = KeyStore.getInstance(picked, "android".toCharArray())
                    val cert = ks.getCertificate("androiddebugkey")
                    val md = MessageDigest.getInstance("SHA-256")
                    val fp = md.digest(cert.encoded).joinToString(":") { "%02X".format(it) }
                    println("[owl] debug keystore cert SHA-256 = $fp")
                }.onFailure { println("[owl] debug keystore 읽기 실패: ${it.message}") }
            }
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
        buildConfig = false
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    // 전면 카메라 시선 추적
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("com.google.mlkit:face-detection:16.1.6")

    // PC 에이전트(WebSocket) + 클라우드 AI REST
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
