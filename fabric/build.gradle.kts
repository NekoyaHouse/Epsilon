plugins {
    id("multiloader-loader")
    alias(libs.plugins.fabric.loom)
}

val modId = project.property("mod_id").toString()

dependencies {
    libs.bundles.layout.get().map { it.copy().apply { isTransitive = false } }.forEach { implementation(include(it)!!) }
    implementation(include(libs.msdfgen.get())!!)
    implementation(include(libs.material.color.utilities.get())!!)
    minecraft(libs.minecraft)
    implementation(libs.fabric.loader)
    implementation(libs.fabric.api)
    compileOnly(libs.sodium.fabric)
    compileOnly(libs.iris.fabric)
    libs.bundles.compose.get().forEach { implementation(include(it)!!) }
    implementation(libs.kotlinx.coroutines.core)
    include(libs.kotlin.stdlib.get())
    include(libs.kotlinx.coroutines.core.get())
}

loom {
    val aw = project(":common").file("src/main/resources/${modId}.accesswidener")
    if (aw.exists()) {
        accessWidenerPath.set(aw)
    }
    runs {
        named("client") {
            client()
            configName = "Fabric Client"
            ideConfigGenerated(true)
            runDir("runs/client")
            listOf(
                "epsilon.updater.force",
                "epsilon.updater.allowDev",
                "epsilon.updater.disabled",
                "epsilon.updater.apiUrl"
            ).forEach { key ->
                System.getProperty(key)?.takeIf { it.isNotBlank() }?.let { value ->
                    vmArg("-D$key=$value")
                }
            }
        }
    }
}

val loaderAttribute = Attribute.of("io.github.mcgradleconventions.loader", String::class.java)
listOf(
    "apiElements",
    "runtimeElements",
    "sourcesElements",
    "includeInternal",
    "modCompileClasspath"
).forEach { variant ->
    configurations.named(variant) {
        attributes {
            attribute(loaderAttribute, "fabric")
        }
    }
}
sourceSets.configureEach {
    listOf(compileClasspathConfigurationName, runtimeClasspathConfigurationName).forEach { variant ->
        configurations.named(variant) {
            attributes {
                attribute(loaderAttribute, "fabric")
            }
        }
    }
}

/*
tasks.register<Copy>("extractRuntimeClasspath") {
    from(configurations.runtimeClasspath)
    into("$projectDir/build/runtimeClasspath")
    doFirst {
        file("$projectDir/build/runtimeClasspath").mkdirs()
    }
}
*/
