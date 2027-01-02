pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "BakimGunlugu"
include(":core", ":app", ":wear", ":desktop")
// Mac ve Windows göstergesi aynı çekirdeği kullanır ama Android uygulaması değildir.
project(":desktop").projectDir = file("../desktop")
