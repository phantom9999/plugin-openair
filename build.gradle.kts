import java.util.Properties
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.5.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val clionLocalPath: String = providers.gradleProperty("clionLocalPath").orNull
    ?: localProps.getProperty("clionLocalPath")
    ?: error("Please set clionLocalPath in local.properties or gradle.properties")

val skipWebviewBuild: Boolean = providers.gradleProperty("skipWebviewBuild").orNull?.toBoolean() == true

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        local(clionLocalPath)
        bundledPlugin("com.intellij.modules.jcef")
        testFramework(TestFrameworkType.Platform)
    }

    implementation("com.google.code.gson:gson:2.11.0")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

val buildWebview by tasks.registering(Exec::class) {
    onlyIf { !skipWebviewBuild }
    workingDir = file("webview")
    commandLine("pnpm", "build")
    inputs.dir("webview/src")
    inputs.file("webview/index.html")
    inputs.file("webview/package.json")
    inputs.file("webview/tsconfig.json")
    inputs.file("webview/vite.config.ts")
    outputs.dir("webview/dist")
}

tasks {
    processResources {
        if (!skipWebviewBuild) {
            dependsOn(buildWebview)
        }
        from("webview/dist") {
            into("webview")
        }
    }

    test {
        useJUnitPlatform()
    }
}

intellijPlatform {
    pluginConfiguration {
        id = "com.openair.plugin"
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        description = "Modern Chat UI and multi-session management for coding agents (Claude Code, Codex, AGY) over ACP in CLion."
        ideaVersion {
            sinceBuild = "263"
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        ides {
            local(clionLocalPath)
        }
    }
}
