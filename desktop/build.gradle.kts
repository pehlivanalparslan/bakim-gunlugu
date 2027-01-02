// Mac menü çubuğu ve Windows sistem tepsisi göstergesi. Kaynakları Android uygulamasıyla aynı çekirdekten (:core) okur.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

application {
    applicationName = "bakim-gunlugu-gosterge"
    mainClass = "org.bakimgunlugu.desktop.MainKt"
}

dependencies {
    implementation(project(":core"))
    // Yalnız Windows'ta: şifreleme anahtarını Windows hesabına bağlar (DPAPI).
    implementation(libs.jna.platform)
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
