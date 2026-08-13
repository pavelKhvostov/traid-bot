plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.yoga.intervals"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yoga.intervals"
        // 26 (Android 8.0): адаптивные иконки и каналы уведомлений есть всегда,
        // покрытие устройств ~97%, зато нет ни одной legacy-ветки в коде
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

// Зависимостей нет намеренно: ни AndroidX, ни Compose, ни AppCompat.
// Сборка не тянет ничего сверх плагина, APK около 60 КБ,
// и нечему сломаться при обновлении сторонних библиотек.
dependencies { }
