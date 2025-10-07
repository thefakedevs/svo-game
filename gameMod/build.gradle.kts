@file:Suppress("PropertyName")

import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.jvm.tasks.Jar
import org.gradle.language.jvm.tasks.ProcessResources
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("eclipse")
    id("idea")
    alias(libs.plugins.gradleforge)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.parchmentmc.mappings.plugin)
    alias(libs.plugins.shadow)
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

// Конфигурация для 'затенения' зависимостей
val shade by configurations.creating

dependencies {
    minecraft("net.minecraftforge:forge:${minecraft_version}-${forge_version}")
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlin.stdlib.jdk8)
    implementation(libs.kreds)

    // 'implementation' делает библиотеку доступной для компиляции и для запуска в IDE (благодаря исправлению ниже).
    implementation(libs.okhttp)
    // 'shade' указывает плагину ShadowJar, что эту библиотеку нужно упаковать в финальный JAR.
    shade(libs.okhttp)

    implementation(projects.shared)
}


tasks.named<ProcessResources>("processResources") {
    inputs.properties(modTomlTokens)
    filesMatching(listOf("META-INF/mods.toml", "pack.mcmeta")) { expand(modTomlTokens + mapOf("project" to project)) }
}

tasks.named<Jar>("jar") {
    archiveClassifier.set("slim")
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
}

tasks.named<ShadowJar>("shadowJar") {
    archiveClassifier.set("")
    configurations = listOf(shade)

    relocate("okhttp3", "ru.lavafrai.svogame.gameMod.libs.okhttp3")
    relocate("okio", "ru.lavafrai.svogame.gameMod.libs.okio")
}

project.afterEvaluate {
    // Настраиваем reobfJar, чтобы он зависел от shadowJar и использовал его как источник.
    tasks.named("reobfJar") {
        dependsOn(tasks.named<ShadowJar>("shadowJar"))
        setProperty("input", tasks.named<ShadowJar>("shadowJar").flatMap { it.archiveFile })
    }

    // **ФИНАЛЬНОЕ ИСПРАВЛЕНИЕ:**
    // Находим задачи запуска и добавляем к их classpath все runtime-зависимости.
    listOf("runClient", "runServer", "runGameTestServer").forEach { runTaskName ->
        tasks.withType<JavaExec>().named(runTaskName).configure {
            classpath(sourceSets.main.get().runtimeClasspath)
        }
    }
}

tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(javaTarget.toString()))
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}