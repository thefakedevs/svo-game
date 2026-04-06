@file:Suppress("PropertyName")

import org.gradle.api.file.DuplicatesStrategy
import org.gradle.jvm.tasks.Jar
import org.gradle.language.jvm.tasks.ProcessResources
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("idea")
    alias(libs.plugins.gradleforge)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.parchmentmc.mappings.plugin)
}

repositories {
    mavenCentral()
    maven("https://thedarkcolour.github.io/KotlinForForge/") {
        name = "Kotlin for Forge"
    }
}

val mod_version: String by project
val mod_group_id: String by project
val minecraft_version: String by project
val forge_version: String by project
val mapping_channel: String by project
val mapping_version: String by project
val minecraft_version_range: String by project
val forge_version_range: String by project
val loader_version_range: String by project
val mod_id: String by project
val mod_name: String by project
val mod_license: String by project
val mod_authors: String by project
val mod_description: String by project

val javaTarget = libs.versions.java.target.get().toInt()

val modTomlTokens = mapOf(
    "minecraft_version" to minecraft_version,
    "minecraft_version_range" to minecraft_version_range,
    "forge_version" to forge_version,
    "forge_version_range" to forge_version_range,
    "loader_version_range" to loader_version_range,
    "mod_id" to mod_id,
    "mod_name" to mod_name,
    "mod_license" to mod_license,
    "mod_version" to mod_version,
    "mod_authors" to mod_authors,
    "mod_description" to mod_description,
)

fun getGitCommitHash(): String {
    return try {
        val stdout = providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
        }.standardOutput.asText.get()
        stdout.trim()
    } catch (_: Exception) {
        "unknown"
    }
}

group = mod_group_id
version = "$mod_version-${getGitCommitHash()}"

base { archivesName.set(mod_id) }

java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaTarget)
    withSourcesJar()
}

kotlin {
    jvmToolchain(javaTarget)
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

minecraft {
    mappings(mapping_channel, mapping_version)
    copyIdeResources = true

    runs {
        configureEach {
            workingDirectory(project.file("run"))
            property("forge.logging.markers", "REGISTRIES")
            property("forge.logging.console.level", "debug")

            mods {
                register(mod_id) {
                    source(sourceSets.main.get())
                }
            }
        }

        create("client") {
            val mcUsername = System.getenv("MC_USERNAME") ?: "Dev"
            args("--username", mcUsername)
        }

        create("server") {
            args("--nogui")
        }
    }
}

dependencies {
    implementation(libs.kotlin.forge)
    minecraft("net.minecraftforge:forge:${libs.versions.forge.get()}")

    implementation(libs.kotlin.stdlib.jdk8)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jedis)

    implementation(project(":shared"))
}

tasks.named<ProcessResources>("processResources") {
    inputs.properties(modTomlTokens)
    filesMatching(listOf("META-INF/mods.toml", "pack.mcmeta")) {
        expand(modTomlTokens + mapOf("project" to project))
    }
}

tasks.named<Jar>("jar") {
    manifest {
        attributes(
            "Specification-Title" to mod_id,
            "Specification-Vendor" to mod_authors,
            "Specification-Version" to "1",
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to mod_authors,
            "Implementation-Timestamp" to ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ")),
        )
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
