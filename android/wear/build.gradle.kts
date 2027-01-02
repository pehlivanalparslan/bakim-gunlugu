import java.util.Properties

// Wear OS uygulaması: kutucuk, saat kadranı bileşeni ve tek ekran. Ölçümü telefondaki uygulamadan alır; kendisi internete çıkmaz.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Saat ile telefon ancak aynı kimlik ve aynı anahtarla imzalanmışsa veri paylaşır; app/build.gradle.kts ile aynı dosya okunur.
val signingFile = file(providers.gradleProperty("imza").orElse(providers.environmentVariable("ANDROID_IMZA"))
    .getOrElse("${System.getProperty("user.home")}/.bakim-gunlugu/android-imza.properties"))
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use(::load) }

android {
    namespace = "org.bakimgunlugu.wear"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "org.bakimgunlugu.app"
        // Wear OS 3.
        minSdk = 30
        targetSdk = 36
        // Aynı uygulamanın telefon sürümüyle çakışmasın diye 100000'den başlar.
        versionCode = 100002
        versionName = "0.2.0"
    }
    if (signingFile.exists()) {
        signingConfigs.create("release") {
            storeFile = signingFile.resolveSibling(signing.getProperty("dosya"))
            storePassword = signing.getProperty("sifre")
            keyAlias = signing.getProperty("ad")
            keyPassword = signing.getProperty("sifre")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.core)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.play.services.wearable)
    implementation(libs.wear.tiles)
    implementation(libs.concurrent.futures)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.complications)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
    // Testte kutucuğu çizer.
    debugImplementation(libs.wear.tiles.renderer)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
