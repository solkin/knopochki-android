import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tomclaw.knopochki.demo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tomclaw.knopochki.demo"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            // Демо подписываем отладочным ключом, чтобы release-сборку
            // можно было ставить и проверять как есть.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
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

    buildFeatures {
        buildConfig = false
    }

    sourceSets.getByName("main") {
        java.srcDirs("src/main/kotlin")
    }
    // Замерочные стенды — только в отладочной сборке.
    sourceSets.getByName("debug") {
        java.srcDirs("src/debug/kotlin")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":knopochki"))

    // Только для замерочных стендов: настоящие виджеты Material Components
    // ставятся рядом с нашими и служат эталоном при сверке. В релизной
    // сборке демо и в самой библиотеке зависимостей по-прежнему нет.
    debugImplementation("com.google.android.material:material:1.12.0")
}
