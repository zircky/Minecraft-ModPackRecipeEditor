import java.util.Properties

plugins {
    java
    id("net.neoforged.moddev") version "2.0.96"
}

val release = Properties().apply {
    file("../../gradle.properties").inputStream().use { load(it) }
}
group = "dev.recipeeditor"
version = release.getProperty("neoForgeCompanionVersion")
base.archivesName.set("mre_companion-neoforge-1.21.1")
java.toolchain.languageVersion.set(JavaLanguageVersion.of(21))

repositories {
    mavenCentral()
    maven("https://maven.blamejared.com") { content { includeGroup("mezz.jei") } }
}

tasks.test { useJUnitPlatform() }

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    compileOnly("mezz.jei:jei-1.21.1-common-api:19.21.0.247")
    compileOnly("mezz.jei:jei-1.21.1-neoforge-api:19.21.0.247")
}

neoForge {
    version = "21.1.268"
    addModdingDependenciesTo(sourceSets.test.get())
    mods {
        create("mre_companion") { sourceSet(sourceSets.main.get()) }
    }
    providers.gradleProperty("smokeGameDirectory").orNull?.let { directory ->
        val artifactOnly = sourceSets.create("artifactSmoke")
        addModdingDependenciesTo(artifactOnly)
        runs.create("packagedSmoke") {
            client()
            gameDirectory.set(file(directory))
            sourceSet.set(artifactOnly)
            loadedMods.set(emptyList())
            providers.gradleProperty("smokeWorld").orNull?.let { world ->
                programArgument("--quickPlaySingleplayer")
                programArgument(world)
            }
            jvmArgument("-Xmx2048m")
        }
    }
}

sourceSets.main {
    java.srcDirs("../../companion-protocol/src/main/java", "../../companion-server/src/main/java")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

val revision = providers.exec {
    commandLine("git", "rev-parse", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map(String::trim)

tasks.processResources {
    inputs.property("modVersion", project.version)
    inputs.property("revision", revision)
    inputs.property("protocolVersion", release.getProperty("protocolVersion"))
    filesMatching("META-INF/neoforge.mods.toml") { expand("modVersion" to project.version) }
    doLast {
        val identity = destinationDir.resolve("dev/recipeeditor/companionprotocol/companion.properties")
        identity.parentFile.mkdirs()
        identity.writeText("version=${project.version}\ngitRevision=${revision.get()}\nprotocolVersion=${release.getProperty("protocolVersion")}\n")
    }
}
