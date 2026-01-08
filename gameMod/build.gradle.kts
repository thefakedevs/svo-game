@file:Suppress("PropertyName")

import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.jvm.tasks.Jar
import org.gradle.language.jvm.tasks.ProcessResources
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import de.undercouch.gradle.tasks.download.Download
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.concurrent.thread
import org.gradle.api.GradleException
import java.time.LocalDateTime

plugins {
    id("eclipse")
    id("idea")
    alias(libs.plugins.gradleforge)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.parchmentmc.mappings.plugin)
    id("de.undercouch.download") version "5.1.0"
    id("com.github.johnrengelman.shadow") version "8.1.1"
}

evaluationDependsOn(":runtime")

repositories {
    mavenCentral()
    maven {
        name = "Kotlin for Forge"
        url = uri("https://thedarkcolour.github.io/KotlinForForge/")
    }
}

// Gradle properties (delegated from gradle.properties)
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

private val libsCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")
private val javaTarget: Int = libsCatalog.findVersion("java-target").get().requiredVersion.toInt()

private val modTomlTokens by lazy {
    mapOf(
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
        "mod_description" to mod_description
    )
}

fun getGitCommitHash(): String {
    val os = org.apache.commons.io.output.ByteArrayOutputStream()
    project.exec {
        commandLine = "git rev-parse --short HEAD".split(" ")
        standardOutput = os
    }
    return String(os.toByteArray()).trim()
}

group = mod_group_id
version = mod_version+"-"+getGitCommitHash()

base { archivesName.set(mod_id) }

java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaTarget)
    withSourcesJar()
}

kotlin {
    jvmToolchain(libs.versions.java.target.get().toInt())

    compilerOptions {
        optIn.add("kotlin.uuid.ExperimentalUuidApi")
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
            property("forge.enabledGameTestNamespaces", mod_id)
        }

        create("server") {
            property("forge.enabledGameTestNamespaces", mod_id)
            args("--nogui")
        }
    }
}

sourceSets.named("main") {
    resources { srcDir("src/generated/resources") }
}


dependencies {
    implementation("thedarkcolour:kotlinforforge:4.10.0")
    minecraft("net.minecraftforge:forge:${minecraft_version}-${forge_version}")

    compileOnly(libs.koin.core)
    compileOnly(libs.kotlinx.serialization.json)
    compileOnly(libs.ktor.client.core)
    compileOnly(libs.ktor.client.cio)
    compileOnly(libs.kotlinx.datetime)
    compileOnly(libs.jedis)

    implementation(libs.kotlin.stdlib.jdk8)

    compileOnly(projects.shared)
    compileOnly(projects.startup)
}


tasks.shadowJar {
    val shadowPackage = "${project.group}.shadow"
    archiveClassifier = ""
    configurations = listOf(project.configurations.shadow.get())
    finalizedBy("reobfJar")

    exclude("META-INF/kotlin*")
    exclude("META-INF/versions/**")
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("org/jetbrains/**")
    exclude("org/intellij/**")
    exclude("org/slf4j/**")
    exclude("thedarkcolour/**")
    exclude("_COROUTINE/**")
    exclude("kotlin/**")
    exclude("kotlinx/**")
    exclude("io.netty")

    relocate("io.ktor", "$shadowPackage.io.ktor")
    relocate("com.google.gson", "$shadowPackage.com.google.gson")
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

tasks.named<ProcessResources>("processResources") {
    inputs.properties(modTomlTokens)
    filesMatching(listOf("META-INF/mods.toml", "pack.mcmeta")) { expand(modTomlTokens + mapOf("project" to project)) }
}

tasks.named<Jar>("jar") {
    manifest {
        attributes(
            "Specification-Title" to mod_id,
            "Specification-Vendor" to mod_authors,
            "Specification-Version" to "1",
            "Implementation-Title" to project.name,
            "Implementation-Version" to archiveVersion.get(),
            "Implementation-Vendor" to mod_authors,
            "Implementation-Timestamp" to DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ").format(ZonedDateTime.now())
        )
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }


val runtimeJarTask = project(":runtime").tasks.named<Jar>("jar")
val runtimeAssembleTask = project(":runtime").tasks.named("assemble")
val buildTimestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))

tasks.register<Copy>("copyRuntimeToMods") {
    group = "forge"
    description = "Copies the latest runtime.jar to run/mods"

    dependsOn(runtimeAssembleTask)

    from(runtimeJarTask)
    into(file("run/mods"))

    doFirst {
        val modsDir = file("run/mods")
        if (modsDir.exists()) {
            modsDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("svoruntime-") && file.name.endsWith(".jar")) {
                    println("Deleteting old runtime: ${file.name}")
                    file.delete()
                }
            }
        }
    }

    rename { "svoruntime-$buildTimestamp.jar" }
}

tasks.configureEach {
    val runMinecraftTasks = listOf("runClient", "runServer")
    if (name in runMinecraftTasks) {
        dependsOn("copyRuntimeToMods")
    }
}

tasks.named<Delete>("clean") {
    delete(fileTree("run/mods") { include("svoruntime-*.jar") })
}