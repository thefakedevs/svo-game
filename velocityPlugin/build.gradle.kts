plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kapt)
    alias(libs.plugins.shadow)
    alias(libs.plugins.idea.ext)
    alias(libs.plugins.run.velocity)
}

group = "ru.lavafrai.svogame.velocity"
version = "1.0-SNAPSHOT"

dependencies {
    compileOnly(libs.velocity.api)
    compileOnly(libs.luckperms.api)
    kapt(libs.velocity.api)
    implementation(libs.kotlin.stdlib.jdk8)
    implementation(projects.shared)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.rethis)
    implementation(libs.koin.core)
    implementation(platform(libs.koin.bom))
    implementation(libs.kotlinx.datetime)
}

tasks {
  runVelocity {
    velocityVersion(libs.versions.velocity.get())
  }
}

val targetJavaVersion = libs.versions.java.target.get().toInt()
kotlin {
    jvmToolchain(targetJavaVersion)

    compilerOptions {
        optIn.add("kotlin.uuid.ExperimentalUuidApi")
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