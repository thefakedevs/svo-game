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
    implementation("thedarkcolour:kotlinforforge:4.10.0")

    minecraft("net.minecraftforge:forge:${minecraft_version}-${forge_version}")
    // implementation(libs.kotlin.forge)
    implementation(platform(libs.koin.bom))
    shadow(libs.koin.core)
    shadow(libs.kotlinx.serialization.json)
    implementation(libs.kotlin.stdlib.jdk8)
    shadow(libs.ktor.client.core)
    shadow(libs.ktor.client.cio)
    shadow(libs.kotlinx.datetime)
    shadow(libs.jedis)
    shadow(projects.shared)
    shadow(projects.startup)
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
    // exclude("io.netty")

    relocate("io.ktor", "$shadowPackage.io.ktor")
    // relocate("io.netty", "$shadowPackage.io.netty")
    relocate("kotlinx", "$shadowPackage.kotlinx")
    relocate("com.google.gson", "$shadowPackage.com.google.gson")
    // relocate("kotlin", "$shadowPackage.kotlin")
}

configurations.named("shadow") {
    exclude(group = "io.netty")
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
// Маркерный файл для кэширования установки. Зависит от версий, чтобы при их смене установка перезапускалась.
val installMarker = productionDir.resolve(".forge_installed_${minecraft_version}-${forge_version}.marker")

tasks.register<Download>("downloadForgeInstaller") {
    src(forgeInstallerUrl)
    dest(buildDir.resolve("forge-installer.jar"))
    overwrite(false)
}

// Отдельная и кэшируемая задача установки Forge сервера
tasks.register<JavaExec>("setupProductionServer") {
    group = "Setup"
    description = "Installs/updates Forge server into ${productionDir} (cached with a marker)."

    dependsOn("downloadForgeInstaller")

    workingDir = productionDir

    // Входы/выходы для up-to-date
    inputs.file(buildDir.resolve("forge-installer.jar"))
    inputs.property("minecraft_version", minecraft_version)
    inputs.property("forge_version", forge_version)
    outputs.file(installMarker)

    doFirst {
        if (!productionDir.exists()) {
            productionDir.mkdirs()
        }
        if (!productionDir.resolve("eula.txt").exists()) {
            productionDir.resolve("eula.txt").writeText("eula=true")
        }
    }

    mainClass.set("net.minecraftforge.installer.SimpleInstaller")
    classpath(files(buildDir.resolve("forge-installer.jar")))
    args("--installServer")

    doLast {
        // Создаем/обновляем маркер установки с метаданными
        installMarker.writeText(
            "installedAt=${DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTime.now())}\n" +
                "minecraft=${minecraft_version}\nforge=${forge_version}\n"
        )
    }
}


// ИСПРАВЛЕННАЯ ЗАДАЧА С РУЧНЫМ УПРАВЛЕНИЕМ ПРОЦЕССОМ И ЛОГАМИ
tasks.register("runProductionServer") {
    dependsOn("assemble") // установка больше не запускается автоматически
    group = "Application"
    description = "Runs the production server via script and waits for it. Use setupProductionServer to install/update."

    doLast {
        val isWindows = org.gradle.internal.os.OperatingSystem.current().isWindows
        val expectedScript = if (isWindows) productionDir.resolve("run.bat") else productionDir.resolve("run.sh")
        if (!expectedScript.exists()) {
            throw GradleException("Forge сервер не установлен в '${productionDir}'. Сначала выполните задачу :${project.path.replace(":${project.name}", "").ifEmpty { project.name }}:setupProductionServer или вручную установите сервер.")
        }

        // --- Шаг 1: Копирование JAR-файла мода ---
        val releaseJar = project.layout.buildDirectory.dir("libs").get().asFile
            .resolve("${base.archivesName.get()}-${project.version}.jar")
        val modsDir = productionDir.resolve("mods")
        if (!modsDir.exists()) {
            modsDir.mkdirs()
        }
        modsDir.listFiles()?.forEach {
            if (it.name.startsWith(base.archivesName.get())) {
                it.delete()
            }
        }
        copy {
            from(releaseJar)
            into(modsDir)
        }

        // --- Шаг 2: Подготовка и запуск процесса ---
        val command = if (isWindows) {
            listOf("cmd", "/c", "run.bat", "--nogui")
        } else {
            listOf("sh", "run.sh", "--nogui")
        }

        logger.lifecycle("Starting server with command: ${command.joinToString(" ")}")

        val process = ProcessBuilder(command)
            .directory(productionDir)
            .redirectInput(ProcessBuilder.Redirect.INHERIT) // Ввод из консоли IDE по-прежнему работает
            .start()

        // --- Шаг 3 (ИЗМЕНЕНО): Ручное чтение логов для отображения в реальном времени ---
        fun pipeStreamToLogger(stream: InputStream, isError: Boolean) {
            thread(isDaemon = false) {
                BufferedReader(InputStreamReader(stream)).forEachLine { line ->
                    if (isError) {
                        logger.error(line)
                    } else {
                        logger.lifecycle(line)
                    }
                }
            }
        }

        pipeStreamToLogger(process.inputStream, isError = false)
        pipeStreamToLogger(process.errorStream, isError = true)

        // --- Шаг 4: Гарантированное завершение процесса ---
        val shutdownHook = thread(start = false, name = "ServerShutdownHook") {
            logger.lifecycle("Shutdown hook triggered. Stopping server process...")
            process.destroyForcibly()
        }
        Runtime.getRuntime().addShutdownHook(shutdownHook)

        // --- Шаг 5: Ожидание завершения процесса ---
        val exitCode = process.waitFor()
        Runtime.getRuntime().removeShutdownHook(shutdownHook)

        logger.lifecycle("Server process finished with exit code: $exitCode")
    }
}