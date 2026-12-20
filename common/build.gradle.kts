plugins {
    id("multiloader-common")
    alias(libs.plugins.neoforged.moddev)
    alias(libs.plugins.buildconfig)
    kotlin("kapt")
}

buildConfig {
    packageName("com.github.epsilon")
    useJavaOutput()
    buildConfigField("String", "MOD_ID", "\"${project.property("mod_id")}\"")
    // 关于页面与模组元数据共用项目属性。
    buildConfigField("String", "AUTHORS", "\"${project.property("mod_author")}\"")
    buildConfigField("String", "LICENSE", "\"${project.property("license")}\"")
    buildConfigField("String", "MINECRAFT_VERSION", "\"${project.property("minecraft_version")}\"")
    val effectiveVersion = project.version.toString()
    buildConfigField("String", "VERSION", "new String(\"${effectiveVersion.replace("\\", "\\\\").replace("\"", "\\\"")}\")")
}

tasks.named("generateBuildConfigClasses") {
    inputs.file(rootProject.layout.projectDirectory.file("gradle.properties"))
        .withPropertyName("gradleProperties")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

neoForge {
    neoFormVersion = project.property("neo_form_version").toString()
    val at = file("src/main/resources/META-INF/accesstransformer.cfg")
    if (at.exists()) {
        accessTransformers.from(at.absolutePath)
    }
}

dependencies {
    libs.bundles.layout.get().map { it.copy().apply { isTransitive = false } }.forEach { implementation(it) }
    implementation(libs.msdfgen)
    implementation(libs.material.color.utilities)
    implementation(libs.bundles.compose)
    testImplementation(libs.kotlin.test)
    compileOnly(libs.mixin)
    compileOnly(libs.mixinextras.common)
    annotationProcessor(libs.mixinextras.common)
    compileOnly(libs.asm)
    compileOnly("org.bytedeco:javacv-platform:1.5.11")
    implementation(libs.kotlinx.coroutines.core)
}

sourceSets.test {
    compileClasspath += sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().runtimeClasspath
}

tasks.test {
    workingDir = layout.buildDirectory.get().asFile
    // Knife downloader tests use JDK's built-in HTTP fixture server.
    jvmArgs("--add-modules", "jdk.httpserver")
}

// MixinExtras 的注解处理器由 javac 执行；启用 kapt 后必须显式保留 javac 注解处理，否则会被关闭。
kapt {
    keepJavacAnnotationProcessors = true
}

configurations {
    create("commonJava") {
        isCanBeResolved = false
        isCanBeConsumed = true
    }
    create("commonKotlin") {
        isCanBeResolved = false
        isCanBeConsumed = true
    }
    create("commonResources") {
        isCanBeResolved = false
        isCanBeConsumed = true
    }
}

artifacts {
    add("commonJava", file("src/main/java"))
    add("commonKotlin", file("src/main/kotlin"))
    add("commonResources", file("src/main/resources"))
}

val loaderAttribute = Attribute.of("io.github.mcgradleconventions.loader", String::class.java)

listOf("apiElements", "runtimeElements", "sourcesElements").forEach { variant ->
    configurations.named(variant) {
        attributes {
            attribute(loaderAttribute, "common")
        }
    }
}

sourceSets.configureEach {
    listOf(compileClasspathConfigurationName, runtimeClasspathConfigurationName).forEach { variant ->
        configurations.named(variant) {
            attributes {
                attribute(loaderAttribute, "common")
            }
        }
    }
}
