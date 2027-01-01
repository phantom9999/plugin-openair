import java.util.Properties
import org.jetbrains.changelog.Changelog
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("org.jetbrains.changelog") version "2.5.0"
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val clionLocalPath: String? = providers.gradleProperty("clionLocalPath").orNull
    ?.takeIf { it.isNotBlank() }
    ?: localProps.getProperty("clionLocalPath")?.takeIf { it.isNotBlank() }

val clionVersion: String = providers.gradleProperty("clionVersion").orNull
    ?.takeIf { it.isNotBlank() }
    ?: "2026.3"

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
        val localPath = clionLocalPath
        if (localPath != null) {
            local(localPath)
        } else {
            clion(clionVersion)
        }
        bundledPlugin("com.intellij.modules.jcef")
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
        apiVersion.set(KotlinVersion.KOTLIN_2_4)
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

val buildWebview = tasks.register<Exec>("buildWebview") {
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

changelog {
    version = providers.gradleProperty("pluginVersion")
}

intellijPlatform {
    pluginConfiguration {
        id = "com.openair.plugin"
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        description = providers.fileContents(
            layout.projectDirectory.file("docs/marketplace/description.en.html")
        ).asText

        val changelog = project.changelog
        changeNotes = providers.gradleProperty("pluginVersion").map { pluginVersion ->
            with(changelog) {
                renderItem(
                    (getOrNull(pluginVersion) ?: getUnreleased())
                        .withHeader(false)
                        .withEmptySections(false),
                    Changelog.OutputType.HTML,
                )
            }
        }

        ideaVersion {
            sinceBuild = "263"
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        ides {
            val localPath = clionLocalPath
            if (localPath != null) {
                local(localPath)
            } else {
                create(IntelliJPlatformType.CLion, clionVersion)
            }
        }
    }
}
