// Android'e bağımlı olmayan kısım: sözleşme tipleri, Türkçe metinler, API istemcisi.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// Çeviriler dört parçada ortaktır.
sourceSets.main {
    resources.srcDir(rootProject.file("../contract"))
<<<<<<< HEAD
    resources.srcDir(rootProject.file("../design"))
    resources.include("i18n/*.json", "voice-en.json", "designs.json")
=======
    resources.include("i18n/*.json", "voice-en.json", "emergency-numbers.json")
>>>>>>> origin/main
}

dependencies {
    api(libs.serialization.json)
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    inputs.dir(rootProject.file("../contract/expected"))
    inputs.files(rootProject.files("../contract/voice-cases.json", "../contract/voice-cases-en.json", "../contract/label-cases.json"))
}
