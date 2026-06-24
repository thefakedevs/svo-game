@file:Suppress("PropertyName")

import org.gradle.jvm.tasks.Jar
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("idea")
    id("maven-publish")
    alias(libs.plugins.gradleforge)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.parchmentmc.mappings.plugin)
    alias(libs.plugins.mixin)
    // alias(libs.plugins.shadow)
}

evaluationDependsOn(":runtime")

repositories {
    mavenCentral()
    maven("https://thedarkcolour.github.io/KotlinForForge/") {
        name = "Kotlin for Forge"
    }
    maven {
        name = "svocraftRepository"
        url = uri("https://repo.svocraft.xyz/releases")
    }
    maven {
        name = "GeckoLib"
        url = uri("https://dl.cloudsmith.io/public/geckolib3/geckolib/maven/")
        content {
            includeGroupByRegex("software\\.bernie.*")
            includeGroup("com.eliotlash.mclib")
        }
    }

    maven {
        name = "Curse Maven"
        url = uri("https://www.cursemaven.com")
        content {
            includeGroup("curse.maven")
        }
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
//val generatedResources = layout.buildDirectory.dir("generated/sources/annotationProcessor/java/main")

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
    "mod_description" to mod_description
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
            property("mixin.env.remapRefMap", "true")
            property("mixin.env.refMapRemappingFile", "${projectDir}/build/createSrgToMcp/output.srg")
            args("-mixin.config=mixins.svocraft.bootstrap.json")
            args("-mixin.config=mixins.svocraft.ctf.json")
            args("-mixin.config=mixins.svocraft.svoex.json")

            mods {
                register(mod_id) {
                    source(sourceSets.main.get())
                }
            }
        }

        create("client") {
            property("forge.enabledGameTestNamespaces", mod_id)
            val mcUsername = System.getenv("MC_USERNAME") ?: "Dev"
            args("--username", mcUsername)
        }

        create("server") {
            property("forge.enabledGameTestNamespaces", mod_id)
            args("--nogui")
        }
    }
}

//sourceSets.named("main") {
//    resources {
//        srcDir("src/generated/resources")
//        srcDir(generatedResources)
//    }
//}

mixin {
    add(sourceSets.main.get(), "mixins.svocraft.refmap.json")
    config("mixins.svocraft.bootstrap.json")
    config("mixins.svocraft.ctf.json")
    config("mixins.svocraft.svoex.json")
    dumpTargetOnFailure = true
}

dependencies {
    implementation(libs.kotlin.forge)
    minecraft("net.minecraftforge:forge:${libs.versions.forge.get()}")

    implementation(fg.deobf("software.bernie.geckolib:geckolib-forge-1.20.1:4.4.6"))
    implementation(fg.deobf("curse.maven:curios-309927:5680164"))
    implementation(fg.deobf("com.atsushio.superbwarfare:superbwarfare:svocraft-1.20.1-0.8.8-c7570ac14"))

    compileOnly(libs.koin.core)
    compileOnly(libs.kotlinx.serialization.json)
    compileOnly(libs.ktor.client.core)
    compileOnly(libs.ktor.client.cio)
    compileOnly(libs.kotlinx.datetime)
    compileOnly(libs.jedis)

    implementation(libs.kotlin.stdlib.jdk8)

    compileOnly(projects.shared)
    compileOnly(projects.startup)

    annotationProcessor("org.spongepowered:mixin:0.8.5:processor")

    // MiniPlaceholders (compileOnly) - provides Expansion API to register placeholders
    compileOnly("io.github.miniplaceholders:miniplaceholders-api:2.2.3")
    compileOnly("io.github.miniplaceholders:miniplaceholders-kotlin-ext:2.2.3")

    // Kyori Adventure (compileOnly) - required for MiniPlaceholders expansion
    compileOnly("net.kyori:adventure-api:4.14.0")
    compileOnly("net.kyori:adventure-text-minimessage:4.14.0")
}

/*
tasks.assemble {
    dependsOn(tasks.shadowJar)
}*/

tasks.named<ProcessResources>("processResources") {
//    dependsOn("compileJava")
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
            "Specification-Version" to "1", // We are version 1 of ourselves
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to mod_authors,
            "Implementation-Timestamp" to ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ")),
            "MixinConfigs" to "mixins.svocraft.bootstrap.json,mixins.svocraft.ctf.json,mixins.svocraft.svoex.json"
        )
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

//tasks.withType<JavaCompile>().configureEach {
//    options.encoding = "UTF-8"
//    options.compilerArgs.add("-AoutRefMapFile=${project.layout.buildDirectory.get().asFile}/classes/java/main/mixins.svocraft.refmap.json")
//}

val runtimeAssembleTask = project(":runtime").tasks.named("assemble")
val runtimeJarTask = project(":runtime").tasks.named<Jar>("shadowJar")

tasks.register<Copy>("copyRuntimeToMods") {
    group = "forge"
    description = "Copies the latest runtime.jar to run/mods"
    dependsOn(runtimeAssembleTask)

    from(runtimeJarTask)
    into(file("run/mods"))

    doFirst {
        file("run/mods").listFiles()
            ?.filter { it.isFile && it.name.startsWith("svoruntime-") && it.name.endsWith(".jar") }
            ?.forEach {
                println("Deleting old runtime: ${it.name}")
                it.delete()
            }
    }

    rename { "svoruntime-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}.jar" }
}

tasks.configureEach {
    if (name in listOf("runClient", "runServer")) {
        dependsOn("copyRuntimeToMods")
    }
}

tasks.named<Delete>("clean") {
    delete(fileTree("run/mods") { include("svoruntime-*.jar") })
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("minimalCurseLike") {
                artifact(tasks.named<org.gradle.api.tasks.bundling.Jar>("jar")) {
                    builtBy(tasks.named("reobfJar"))
                }
                tasks.findByName("sourcesJar")?.let { artifact(it) }

                groupId = project.group.toString()
                artifactId = base.archivesName.get()
                version = project.version.toString()

                pom.withXml {
                    val root = asNode()
                    root.children().clear()

                    root.appendNode("modelVersion", "4.0.0")
                    root.appendNode("groupId", groupId)
                    root.appendNode("artifactId", artifactId)
                    root.appendNode("version", version)
                }
            }
        }

        repositories {
            maven {
                name = "reposilite"
                url = uri("https://reposilite.artembay.ru/releases")

                credentials {
                    username = gradle.extra["reposilite.user"]?.toString() ?: error("reposilite.user is not defined")
                    password = gradle.extra["reposilite.token"]?.toString() ?: error("reposilite.token is not defined")
                }

                authentication {
                    create<BasicAuthentication>("basic")
                }
            }
        }
    }
}
