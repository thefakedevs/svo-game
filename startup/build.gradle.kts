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
    implementation(project(":shared"))
    implementation(libs.kotlinx.serialization.json)
}

application {
    mainClass.set("ru.lavafrai.svogame.startup.MainKt")
}

kotlin {
    jvmToolchain(libs.versions.java.target.get().toInt())
}