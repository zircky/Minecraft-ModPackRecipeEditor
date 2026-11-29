plugins { `java-library` }

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    implementation(project(":integrations"))
    implementation(project(":companion-client"))
    implementation(project(":exporters"))
    implementation(project(":recipe-engine"))
    implementation(project(":core"))
    implementation("org.slf4j:slf4j-api:2.0.16")
    api("org.openjfx:javafx-controls:21.0.6:win")
    api("org.openjfx:javafx-graphics:21.0.6:win")
    api("org.openjfx:javafx-base:21.0.6:win")
}

dependencies { testImplementation(project(":companion-server")) }

tasks.register<JavaExec>("recipeProjectionBenchmark") {
    group = "verification"
    description = "Measures recipe grouping and type filtering on reproducible catalogs of up to 250,000 recipes."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.recipeeditor.ui.RecipeProjectionBenchmark")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    maxHeapSize = "2g"
}

tasks.test {
    providers.gradleProperty("realModpack").orNull?.let { systemProperty("realModpack", it) }
    providers.gradleProperty("runtimeSnapshotFile").orNull?.let { file ->
        systemProperty("runtimeSnapshotFile", file)
        maxHeapSize = "1536m"
    }
}
