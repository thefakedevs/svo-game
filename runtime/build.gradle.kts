@file:Suppress("PropertyName")
import org.gradle.language.jvm.tasks.ProcessResources
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.jvm.tasks.Jar

plugins {
    id("idea")
    id("maven-publish")
    alias(libs.plugins.gradleforge)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.shadow)
    alias(libs.plugins.parchmentmc.mappings.plugin)
}

repositories {
    mavenCentral()
    maven { url = uri("https://thedarkcolour.github.io/KotlinForForge/") }
}

val mod_id: String by project
val mod_version: String by project
val mod_group_id: String by project
val minecraft_version: String by project
val forge_version: String by project
val mapping_channel: String by project
val mapping_version: String by project

private val libsCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")
val javaTarget: Int = libsCatalog.findVersion("java-target").get().requiredVersion.toInt()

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

java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaTarget)
    withSourcesJar()
}

kotlin {
    jvmToolchain(libs.versions.java.target.get().toInt())
}

minecraft {
    mappings(mapping_channel, mapping_version)
}

dependencies {
    implementation("thedarkcolour:kotlinforforge:4.10.0")

    minecraft("net.minecraftforge:forge:${minecraft_version}-${forge_version}")

    implementation(libs.koin.core)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.datetime)
    implementation(libs.jedis)

    implementation(projects.shared)
    implementation(projects.startup)

    add("shadow", libs.koin.core)
    add("shadow", libs.ktor.client.core)
    add("shadow", libs.ktor.client.cio)
    add("shadow", libs.kotlinx.serialization.json)
    add("shadow", libs.kotlinx.datetime)
    add("shadow", libs.jedis)
    add("shadow", projects.shared)
    add("shadow", projects.startup)
}

tasks {
    named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
        archiveClassifier.set("")
        configurations = listOf(project.configurations.getByName("shadow"))
        exclude("META-INF/kotlin*")
        exclude("kotlin/**")
        //exclude("kotlinx/**")
        exclude("kotlinx/coroutines/**")
        exclude("kotlinx/serialization/**")

        exclude("org/jetbrains/**")
        exclude("org/jetbrains/annotations/**")
        exclude("org/intellij/**")
        exclude("org/slf4j/**")
        exclude("_COROUTINE/**")
        exclude("META-INF/versions/**")
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
        exclude("com/google/gson/**")
        finalizedBy("reobfJar")
    }

    named<Jar>("jar") {
        archiveClassifier.set("lite")
    }

    assemble {
        dependsOn(named("shadowJar"))
    }

    named<ProcessResources>("processResources") {

    }
}

tasks.shadowJar {
    archiveClassifier.set("")
    archiveBaseName.set("svoruntime")
    archiveExtension.set("jar")
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            artifact(tasks.shadowJar)

            groupId = project.group.toString()
            artifactId = "svoruntime"
            version = project.version.toString()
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
