import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// İmza anahtarı depoya girmez: dosyanın yolu -Pimza=... ile, ANDROID_IMZA ile veya ~/.bakim-gunlugu/android-imza.properties olarak verilir.
// Aynı anahtarla imzalanmayan sürüm telefondaki uygulamayı güncelleyemez. Dosya yoksa yayın sürümü imzasız çıkar.
val signingFile = file(providers.gradleProperty("imza").orElse(providers.environmentVariable("ANDROID_IMZA"))
    .getOrElse("${System.getProperty("user.home")}/.bakim-gunlugu/android-imza.properties"))
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use(::load) }

android {
    namespace = "org.bakimgunlugu.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "org.bakimgunlugu.app"
        minSdk = 26
        targetSdk = 37
        // Her dağıtımda bir artırılır; telefon daha düşük numarayı kurmaz.
        versionCode = 2
        versionName = "0.2.0"
        // Boşsa örnek sunucu yalnız emülatörde aranır (DayViewModel.kt). Cihazda denemek için: -PapiUrl=http://<adres>:8080
        buildConfigField("String", "API_URL", "\"${providers.gradleProperty("apiUrl").getOrElse("")}\"")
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Tasarım renkleri, yazı tipleri, lisansları ve tarif resimleri iPhone ile ortaktır.
    sourceSets["main"].assets.directories.addAll(listOf("../../design", "../../contract/recipes"))
    androidResources.ignoreAssetsPattern = "tokens.json:README.md:draw.js"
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
    // Davetin kare kodu telefonda çizilir.
    implementation(libs.zxing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
