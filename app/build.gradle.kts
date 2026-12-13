plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

android {
    namespace = "com.foodcreator.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.foodcreator.app"
        minSdk = 26
        targetSdk = 36
        // Numéro de build de la CI : l'app le compare à la dernière version publiée pour proposer la mise à jour.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "build $versionCode"
    }
    // Clé de test commune (mot de passe Android par défaut) : l'APK compilé par GitHub et celui compilé ailleurs
    // ont la même signature, donc une mise à jour s'installe par-dessus sans effacer les données de l'app.
    // Clé de debug seulement : ne jamais s'en servir pour publier sur le Play Store.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "META-INF/*" }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // org.json fait partie d'Android.
    implementation(project(":core")) { exclude(group = "org.json") }
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
