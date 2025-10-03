plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlinx.serialization)
}

group = "ru.lavafrai.svogame.shared"
version = "unspecified"

repositories {
    mavenCentral()
}
dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.rethis)
    implementation(libs.kotlinx.datetime)
}

kotlin {
    jvmToolchain(libs.versions.java.target.get().toInt())

    compilerOptions {
        optIn.add("kotlin.uuid.ExperimentalUuidApi")
        optIn.add("kotlin.time.ExperimentalTime")
    }
}