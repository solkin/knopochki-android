import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

android {
    namespace = "com.tomclaw.knopochki"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
        resValues = false
    }

    sourceSets.getByName("main") {
        java.srcDirs("src/main/kotlin")
    }
    sourceSets.getByName("test") {
        java.srcDirs("src/test/kotlin")
    }

    // Публикуем release-вариант; исходники прикладываем для потребителей.
    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// В рантайме зависимостей нет и не должно быть: только android.jar.
dependencies {
    testImplementation("junit:junit:4.13.2")
}

// Координаты для JitPack. Репозиторий многомодульный, поэтому группа —
// com.github.<user>.<repo>, артефакт — имя модуля; тег релиза должен
// совпадать с этой версией (напр. тег 0.1.0).
group = "com.github.solkin.knopochki-android"
version = "0.1.0"

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "knopochki"
            }
        }
    }
}
