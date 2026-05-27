plugins {
    base
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ktor) apply false
    alias(libs.plugins.multiplatform) apply false
    alias(libs.plugins.kotlinx.serialization) apply false
    alias(libs.plugins.kapt) apply false
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.idea.ext) apply false
    alias(libs.plugins.run.velocity) apply false
}

val collectedArtifactsDir = layout.buildDirectory.dir("artifacts")

tasks.register<Sync>("collectArtifacts") {
    group = "build"
    description = "Collects deployable project artifacts into the root build/artifacts directory."

    dependsOn(
        ":gameMod:reobfJar",
        ":duelPitMod:reobfJar",
        ":runtime:shadowJar",
        ":velocityPlugin:shadowJar",
        ":startup:jar",
        ":startup:shadowJar",
    )

    into(collectedArtifactsDir)
    duplicatesStrategy = DuplicatesStrategy.FAIL

    fun CopySpec.deployableJarsOnly() {
        include("*.jar")
        exclude("*-sources.jar", "*-javadoc.jar", "*-lite.jar")
    }

    from(project(":gameMod").layout.buildDirectory.dir("libs")) {
        deployableJarsOnly()
    }
    from(project(":duelPitMod").layout.buildDirectory.dir("libs")) {
        deployableJarsOnly()
    }
    from(project(":runtime").layout.buildDirectory.dir("libs")) {
        deployableJarsOnly()
    }
    from(project(":velocityPlugin").layout.buildDirectory.dir("libs")) {
        deployableJarsOnly()
    }
    from(project(":startup").layout.buildDirectory.dir("libs")) {
        deployableJarsOnly()
    }
}

tasks.named("assemble") {
    dependsOn("collectArtifacts")
}

tasks.named("build") {
    dependsOn("collectArtifacts")
}

tasks.named<Delete>("clean") {
    delete(collectedArtifactsDir)
}
