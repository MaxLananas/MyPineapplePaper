pluginManagement {
    repositories {
        gradlePluginPortal()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

if (!file(".git").exists()) {
    error(
        """
        MyPineapplePaper must be built from a Git clone (paperweight relies on Git):
            git clone https://github.com/MaxLananas/MyPineapplePaper.git
        A zip downloaded from GitHub will not work.
        """.trimIndent()
    )
}

rootProject.name = "mypineapplepaper"

include("pineapple-api")
include("pineapple-server")
include("pineapple-checkstyle")
include("integration-tests")

gradle.lifecycle.beforeProject {
    val mcVersion = providers.gradleProperty("mcVersion").get().trim()
    val versionChannel = providers.gradleProperty("channel").get().trim()
    val buildNumber = providers.environmentVariable("BUILD_NUMBER").orNull?.trim()?.toInt()
    version = if (buildNumber == null) {
        "$mcVersion.local-SNAPSHOT"
    } else {
        "$mcVersion.build.$buildNumber-${versionChannel.lowercase()}"
    }
}
