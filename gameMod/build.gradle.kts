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


group = mod_group_id
version = mod_version

base { archivesName.set(mod_id) }

java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaTarget)
    withSourcesJar()
}

minecraft {
    mappings(mapping_channel, mapping_version)
    copyIdeResources = true

    runs {
        configureEach {
            workingDirectory(project.file("run"))
            property("forge.logging.markers", "REGISTRIES")
            property("forge.logging.console.level", "debug")
            mods { register(mod_id) { source(sourceSets.main.get()) } }
        }
        create("client") { property("forge.enabledGameTestNamespaces", mod_id) }
        create("server") {
            property("forge.enabledGameTestNamespaces", mod_id)
            args("--nogui")
        }
        create("gameTestServer") { property("forge.enabledGameTestNamespaces", mod_id) }
        create("data") {
            workingDirectory(project.file("run-data"))
            args(
                "--mod", mod_id,
                "--all",
                "--output", file("src/generated/resources/").absolutePath,
                "--existing", file("src/main/resources/").absolutePath
            )
        }
    }
}

sourceSets.named("main") {
    resources { srcDir("src/generated/resources") }
}


dependencies {
    minecraft("net.minecraftforge:forge:${minecraft_version}-${forge_version}")
    // implementation(libs.kotlin.forge)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlin.stdlib.jdk8)
    implementation(libs.kreds)
    shadow(libs.ktor.client.core)
    shadow(libs.ktor.client.cio)
    implementation(projects.shared)
}


tasks.shadowJar {
    archiveClassifier = ""
    configurations = listOf(project.configurations.shadow.get())
    finalizedBy("reobfJar")

    exclude("kotlin/**")
    exclude("kotlinx/**")
    exclude("META-INF/kotlin*")
    exclude("META-INF/versions/**")
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("org/jetbrains/**")
    exclude("org/intellij/**")
    exclude("org/slf4j/**")
    exclude("thedarkcolour/**")
    exclude("_COROUTINE/**")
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

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(javaTarget.toString()))
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

// Новые задачи для производственного сервера

val forgeInstallerUrl = "https://maven.minecraftforge.net/net/minecraftforge/forge/${minecraft_version}-${forge_version}/forge-${minecraft_version}-${forge_version}-installer.jar"
val productionDir = file("runProduction")

tasks.register<Download>("downloadForgeInstaller") {
    src(forgeInstallerUrl)
    dest(buildDir.resolve("forge-installer.jar"))
    overwrite(false)
}

tasks.register<JavaExec>("setupProductionServer") {
    dependsOn("downloadForgeInstaller")
    workingDir = productionDir
    inputs.file(tasks.named("downloadForgeInstaller").get().outputs.files.singleFile)
    outputs.dir(productionDir)

    doFirst {
        if (!productionDir.exists()) {
            productionDir.mkdirs()
        }
        // Создаем eula.txt, чтобы сервер запустился без вопросов
        if (!productionDir.resolve("eula.txt").exists()) {
            productionDir.resolve("eula.txt").writeText("eula=true")
        }
    }

    mainClass.set("net.minecraftforge.installer.SimpleInstaller")
    classpath(tasks.named("downloadForgeInstaller").get().outputs.files)
    args("--installServer")
}

tasks.register<Exec>("runProductionServer") {
    dependsOn("assemble", "setupProductionServer")
    workingDir(productionDir)

    doFirst {
        // Находим стандартный reobf-файл, созданный задачей assemble
        val releaseJar = project.layout.buildDirectory.dir("libs").get().asFile
            .resolve("${base.archivesName.get()}-${project.version}.jar")

        val modsDir = productionDir.resolve("mods")
        if (!modsDir.exists()) {
            modsDir.mkdirs()
        }

        // Очищаем папку mods перед копированием, на случай если там старая версия
        modsDir.listFiles()?.forEach {
            if(it.name.startsWith(base.archivesName.get())) {
                it.delete()
            }
        }

        copy {
            from(releaseJar)
            into(modsDir)
        }
    }

    // Используем run.bat для Windows и run.sh для других систем
    if (org.gradle.internal.os.OperatingSystem.current().isWindows) {
        commandLine("cmd", "/c", "run.bat", "--nogui")
    } else {
        commandLine("sh", "run.sh", "--nogui")
    }
}