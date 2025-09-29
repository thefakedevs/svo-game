plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlinx.serialization)
}

group = "ru.lavafrai.svogame.startup"
version = "unspecified"

repositories {
    mavenCentral()
}
dependencies {

}

kotlin {
    jvmToolchain(libs.versions.java.target.get().toInt())
}