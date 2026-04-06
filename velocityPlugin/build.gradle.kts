plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.kapt)
    alias(libs.plugins.shadow)
    alias(libs.plugins.idea.ext)
    alias(libs.plugins.run.velocity)
}

fun getGitCommitHash(): String {
    val os = org.apache.commons.io.output.ByteArrayOutputStream()
    project.exec {
        commandLine = "git rev-parse --short HEAD".split(" ")
        standardOutput = os
    }
    return String(os.toByteArray()).trim()
}

group = "ru.lavafrai.svogame.velocity"
version = "1.0-SNAPSHOT-"+getGitCommitHash()

dependencies {
    compileOnly(libs.velocity.api)
    compileOnly(libs.luckperms.api)
    compileOnly("io.github.miniplaceholders:miniplaceholders-api:2.2.3")
    compileOnly("io.github.miniplaceholders:miniplaceholders-kotlin-ext:2.2.3")
    kapt(libs.velocity.api)
    implementation(libs.kotlin.stdlib.jdk8)
    implementation(projects.shared)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.jedis)
    implementation(libs.koin.core)
    implementation(platform(libs.koin.bom))
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.coroutines.core)
    // OkHttp 5.x тянет Kotlin 2.2 metadata; проект на Kotlin 1.9
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

tasks {
    runVelocity {
        velocityVersion(libs.versions.velocity.get())
    }

    jar {
        enabled = false
    }

    shadowJar {
        archiveClassifier.set("")
        // Velocity plugin doesn't need a main class
        manifest {
            attributes.remove("Main-Class")
        }

        relocate("org.koin", "ru.lavafrai.svogame.velocity.libs.koin")
        relocate("kotlin", "ru.lavafrai.svogame.velocity.libs.kotlin")
        relocate("okhttp3", "ru.lavafrai.svogame.velocity.libs.okhttp3")
        relocate("okio", "ru.lavafrai.svogame.velocity.libs.okio")
    }

    build {
        dependsOn(shadowJar)
    }
}

// Use Java 21 for velocity plugin. Velocitab needs this (his mom is kinda homeless)
val targetJavaVersion = 21
kotlin {
    jvmToolchain(targetJavaVersion)

    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

val templateSource = file("src/main/templates")
val templateDest = layout.buildDirectory.dir("generated/sources/templates")
val generateTemplates = tasks.register<Copy>("generateTemplates") {
    val props = mapOf("version" to project.version)
    inputs.properties(props)

    from(templateSource)
    into(templateDest)
    expand(props)
}

sourceSets.main.configure { java.srcDir(generateTemplates.map { it.outputs }) }

// idea.project.settings.taskTriggers.afterSync(generateTemplates)