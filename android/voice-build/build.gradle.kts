import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.gradle.api.tasks.bundling.Jar
import java.io.File
import java.util.zip.ZipFile

plugins {
    kotlin("jvm") version "2.0.21"
}

val androidJarPath = providers.gradleProperty("androidJar").get()
val javaClassesPath = providers.gradleProperty("javaClasses").get()
val voiceOutputPath = providers.gradleProperty("voiceOutput").get()
val unpackedAars = layout.buildDirectory.dir("voice-deps")
val aarClasses = layout.buildDirectory.dir("voice-deps/classes")
val aarJni = layout.buildDirectory.dir("voice-deps/jni")

val voiceJars by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}
val voskArtifacts by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    add(voiceJars.name, "com.squareup.okhttp3:okhttp:4.12.0")
    add(voiceJars.name, "org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
    // Resolve the published AAR and its transitive AAR/JAR dependencies, then
    // put their classes and native libraries into the plain-SDK APK pipeline.
    add(voskArtifacts.name, "com.alphacephei:vosk-android:0.3.47")
    compileOnly(files(androidJarPath, javaClassesPath))
    compileOnly(files(fileTree(aarClasses.get().asFile) { include("**/*.jar") }))
}

configurations.named("compileOnly") {
    extendsFrom(voiceJars)
}

kotlin {
    jvmToolchain(17)
    sourceSets {
        main {
            kotlin.srcDir("../src")
            kotlin.include("com/termant/app/**/*.kt")
        }
    }
}

sourceSets {
    main {
        java.setSrcDirs(emptyList<String>())
    }
}

val unpackVoiceAars = tasks.register("unpackVoiceAars") {
    inputs.files(voskArtifacts)
    outputs.dir(unpackedAars)
    doLast {
        val root = unpackedAars.get().asFile
        root.deleteRecursively()
        val classesDir = aarClasses.get().asFile.apply { mkdirs() }
        val jniDir = aarJni.get().asFile.apply { mkdirs() }
        var index = 0
        voskArtifacts.resolve().forEach { artifact ->
            if (artifact.extension.equals("aar", ignoreCase = true)) {
                ZipFile(artifact).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        if (entry.name == "classes.jar") {
                            val target = classesDir.resolve("aar-${index++}.jar")
                            zip.getInputStream(entry).use { input -> target.outputStream().use { out -> input.copyTo(out) } }
                        } else if (entry.name.startsWith("jni/")) {
                            val relative = entry.name.removePrefix("jni/")
                            val target = jniDir.resolve(relative).canonicalFile
                            require(target.path.startsWith(jniDir.canonicalPath + File.separator)) { "Unsafe AAR native path" }
                            target.parentFile.mkdirs()
                            zip.getInputStream(entry).use { input -> target.outputStream().use { out -> input.copyTo(out) } }
                        }
                    }
                }
            } else if (artifact.extension.equals("jar", ignoreCase = true)) {
                artifact.copyTo(classesDir.resolve("aar-${index++}.jar"), overwrite = true)
            }
        }
    }
}

tasks.withType<KotlinCompile>().configureEach {
    dependsOn(unpackVoiceAars)
}

tasks.register("voiceIntegration") {
    dependsOn(tasks.named("jar"), unpackVoiceAars)
    outputs.dir(voiceOutputPath)
    doLast {
        val output = file(voiceOutputPath)
        output.deleteRecursively()
        val jars = output.resolve("jars").apply { mkdirs() }
        val jni = output.resolve("jni").apply { mkdirs() }
        tasks.named<Jar>("jar").get().archiveFile.get().asFile.copyTo(jars.resolve("termant-voice.jar"), overwrite = true)
        voiceJars.resolve().filter { it.extension.equals("jar", true) }.forEachIndexed { index, jar ->
            jar.copyTo(jars.resolve("dep-$index-${jar.name}"), overwrite = true)
        }
        aarClasses.get().asFile.listFiles()?.filter { it.extension.equals("jar", true) }?.forEach { jar ->
            jar.copyTo(jars.resolve(jar.name), overwrite = true)
        }
        aarJni.get().asFile.copyRecursively(jni, overwrite = true)
    }
}
