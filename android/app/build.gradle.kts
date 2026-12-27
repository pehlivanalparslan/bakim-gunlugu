plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "org.bakimgunlugu.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "org.bakimgunlugu.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // Boşsa örnek sunucu yalnız emülatörde aranır (DayViewModel.kt). Cihazda denemek için: -PapiUrl=http://<adres>:8080
        buildConfigField("String", "API_URL", "\"${providers.gradleProperty("apiUrl").getOrElse("")}\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Tasarım renkleri, yazı tipleri ve lisansları iPhone ile ortaktır.
    sourceSets["main"].assets.directories.add("../../design")
    androidResources.ignoreAssetsPattern = "tokens.json:README.md"
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Aynı testler her tasarımda çalışır: ./gradlew test -Pdesign=kadran
        unitTests.all { it.systemProperty("design", providers.gradleProperty("design").getOrElse("ufuk")) }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core)
    implementation(libs.health.connect)
    // Yazı tanıma modeli uygulamanın içindedir; fotoğraf telefondan çıkmaz.
    implementation(libs.text.recognition)
    implementation(libs.lifecycle.viewmodel.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
