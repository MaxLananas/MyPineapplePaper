version = "1.0.0"

dependencies {
    // Only the public API on purpose: this plugin also shows that ordinary plugins work at these altitudes
    compileOnly(project(":pineapple-api"))
}

tasks.processResources {
    val apiVersion = rootProject.providers.gradleProperty("mcVersion").get()
    val props = mapOf("version" to project.version, "apiversion" to "\"$apiVersion\"")
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}
