import java.security.MessageDigest
import java.time.Instant
import java.util.Properties
import java.util.zip.ZipFile

val applicationName = "MinecraftRecipeEditor"
val fullVersion = project.version.toString()
val nativeVersion = providers.gradleProperty("windowsNativeVersion")
    .getOrElse(fullVersion.substringBefore('-').substringBefore('+'))
val windowsRoot = layout.buildDirectory.dir("windows")
val inputDirectory = windowsRoot.map { it.dir("input") }
val runtimeDirectory = windowsRoot.map { it.dir("runtime") }
val imageDirectory = windowsRoot.map { it.dir("image") }
val installerDirectory = windowsRoot.map { it.dir("installers") }
val noticesDirectory = windowsRoot.map { it.dir("notices") }
val icon = rootProject.layout.projectDirectory.file("packaging/icons/MinecraftRecipeEditor.ico")
val toolchains = extensions.getByType<JavaToolchainService>()
val java21 = toolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
val mainJar = tasks.named<Jar>("jar")
val companionVersion = providers.gradleProperty("companionVersion").get()
val companionName = "mre_companion-forge-1.20.1-$companionVersion.jar"
val companionPath = "companions/forge/1.20.1"
val neoCompanionVersion = providers.gradleProperty("neoForgeCompanionVersion").get()
val neoCompanionName = "mre_companion-neoforge-1.21.1-$neoCompanionVersion.jar"
val neoCompanionPath = "companions/neoforge/1.21.1"
val stagedCompanions = rootProject.layout.buildDirectory.dir("distributions/companion")
val companionJar = stagedCompanions.map { it.file("forge/1.20.1/$companionName") }
val neoCompanionJar = stagedCompanions.map { it.file("neoforge/1.21.1/$neoCompanionName") }
val releaseDocs = rootProject.layout.projectDirectory.dir("packaging/release")
val installerResources = windowsRoot.map { it.dir("installer-resources") }
val exeResourcesDirectory = windowsRoot.map { it.dir("exe-installer-resources") }
val installLocationInclude = rootProject.layout.projectDirectory.file("packaging/windows/install-location.wxi")
val embedReleaseMsi = rootProject.layout.projectDirectory.file("packaging/windows/$applicationName-post-msi.wsf")
val disableRecursiveCleanup = rootProject.layout.projectDirectory.file("packaging/windows/disable-recursive-cleanup.wsf")
val runtimeClasspath = configurations.named("runtimeClasspath")
val gitCommit = providers.exec {
    workingDir(rootProject.projectDir)
    commandLine("git", "rev-parse", "HEAD")
}.standardOutput.asText.map(String::trim)

fun tool(name: String) = java21.get().metadata.installationPath.file("bin/$name.exe").asFile.absolutePath
fun requireWindows() {
    check('-' in fullVersion.substringBefore('+')) { "Stable packaging is blocked: release readiness gates have not passed. Use an explicit prerelease appVersion." }
    check(System.getProperty("os.name").startsWith("Windows") && System.getProperty("os.arch") in setOf("amd64", "x86_64")) {
        "Windows x64 is required; jpackage cannot cross-build Windows installers."
    }
    check(nativeVersion.matches(Regex("(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,4})"))
        && nativeVersion.split('.').map(String::toLong).let { it[0] <= 255 && it[1] <= 255 && it[2] <= 65535 }) {
        "Windows MSI version requires major/minor <=255 and patch <=65535"
    }
}
fun removeGenerated(directory: File) {
    val root = layout.buildDirectory.get().asFile.canonicalFile.toPath()
    val target = directory.canonicalFile.toPath()
    check(target.startsWith(root) && target != root) { "Refusing to remove a path outside this module build directory: $target" }
    delete(directory)
}
fun sha256(file: File): String = file.inputStream().use(::sha256)
fun sha256(input: java.io.InputStream): String {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    while (true) { val size = input.read(buffer); if (size < 0) break; hash.update(buffer, 0, size) }
    return hash.digest().joinToString("") { "%02x".format(it) }
}
fun json(value: String): String = "\"" + value.flatMap { c ->
    when(c) { '\\' -> "\\\\"; '"' -> "\\\""; '\n' -> "\\n"; '\r' -> "\\r"; '\t' -> "\\t"; else -> c.toString() }.toList()
}.joinToString("") + "\""

val dependencyNotices by tasks.registering {
    group = "distribution"
    description = "Collects dependency license/notice resources and the actual artifact inventory."
    inputs.files(configurations.named("runtimeClasspath"))
    outputs.dir(noticesDirectory)
    doLast {
        val output = noticesDirectory.get().asFile
        removeGenerated(output); output.mkdirs()
        val inventory = StringBuilder("Runtime dependency inventory (retain these notices and bundled runtime/legal):\n")
        configurations.getByName("runtimeClasspath").resolvedConfiguration.resolvedArtifacts.sortedBy { it.file.name }.forEach { artifact ->
            inventory.append("${artifact.moduleVersion.id} => ${artifact.file.name}\n")
            if (artifact.file.extension == "jar") ZipFile(artifact.file).use { zip ->
                val licenses = zip.entries().asSequence().filter { !it.isDirectory &&
                    (it.name.substringAfterLast('/').matches(Regex("(?i)(license|notice|copying|additional_license_info|assembly_exception).*")) ||
                        it.name.startsWith("legal/")) }.toList()
                if (licenses.isEmpty()) inventory.append("  No embedded license. See supplemental/ and DISTRIBUTION-NOTICE.txt.\n")
                licenses.forEach { entry ->
                    val target = File(output, artifact.file.name + "/" + entry.name).toPath().normalize()
                    check(target.startsWith(output.toPath())) { "Unsafe license entry" }
                    val bytes = zip.getInputStream(entry).use { it.readNBytes(1024 * 1024 + 1) }
                    check(bytes.size <= 1024 * 1024) { "Oversized license entry" }
                    target.parent.toFile().mkdirs(); target.toFile().writeBytes(bytes)
                }
            }
        }
        File(output, "DEPENDENCIES.txt").writeText(inventory.toString(), Charsets.UTF_8)
    }
}

val stageWindows by tasks.registering(Sync::class) {
    dependsOn(mainJar, dependencyNotices, ":stageCompanion")
    into(inputDirectory)
    from(mainJar)
    from(configurations.named("runtimeClasspath"))
    from(rootProject.file("packaging/DISTRIBUTION-NOTICE.txt"))
    from(noticesDirectory) { into("legal") }
    from(rootProject.file("packaging/licenses")) { into("legal/supplemental") }
    from(stagedCompanions) { into("companions") }
    from(releaseDocs) { into("documentation") }
}

val verifyWindowsInputs by tasks.registering {
    group = "verification"
    description = "Checks real staged application resources and JavaFX Windows native dependencies."
    dependsOn(stageWindows)
    inputs.dir(inputDirectory)
    doLast {
        val jars = inputDirectory.get().asFile.listFiles().orEmpty().filter { it.extension == "jar" }
        val required = setOf("dev/recipeeditor/app/Launcher.class", "dev/recipeeditor/app/build-info.properties",
            "logback.xml", "dev/recipeeditor/ui/theme.css", "dev/recipeeditor/app/icons/app-32.png")
        val entries = jars.flatMap { jar -> ZipFile(jar).use { zip -> zip.entries().asSequence().map { it.name }.toList() } }.toSet()
        check(entries.containsAll(required)) { "Missing packaged resources: ${required - entries}" }
        check(entries.any { it.endsWith("glass.dll") } && entries.any { it.endsWith("prism_d3d.dll") }) {
            "JavaFX Windows native DLLs are missing from Gradle runtime dependencies"
        }
        val companion = inputDirectory.get().file("$companionPath/$companionName").asFile
        check(companion.isFile && sha256(companion) == sha256(companionJar.get().asFile)) { "Staged Companion mismatch" }
        val neo = inputDirectory.get().file("$neoCompanionPath/$neoCompanionName").asFile
        check(neo.isFile && sha256(neo) == sha256(neoCompanionJar.get().asFile)) { "Staged NeoForge Companion mismatch" }
    }
}

val runtimeImage by tasks.registering(Exec::class) {
    group = "distribution"
    description = "Creates a Java 21 runtime with jlink; JavaFX/native JARs stay in the app classpath."
    inputs.file(java21.map { it.metadata.installationPath.file("release") })
    inputs.property("modules", "java.se,jdk.unsupported,jdk.unsupported.desktop,jdk.crypto.ec,jdk.charsets,jdk.localedata,jdk.zipfs")
    outputs.dir(runtimeDirectory)
    doFirst {
        requireWindows()
        val output = runtimeDirectory.get().asFile; removeGenerated(output)
        commandLine(tool("jlink"), "--add-modules", inputs.properties["modules"].toString(),
            "--strip-debug", "--no-header-files", "--no-man-pages", "--compress=2", "--output", output.absolutePath)
    }
}

val packageWindows by tasks.registering(Exec::class) {
    group = "distribution"
    description = "Builds the actual Windows app-image with bundled Java 21 and JavaFX."
    dependsOn(rootProject.tasks.named("build"), verifyWindowsInputs, runtimeImage)
    inputs.dir(inputDirectory); inputs.dir(runtimeDirectory); inputs.file(icon)
    inputs.property("version", fullVersion)
    inputs.property("nativeVersion", nativeVersion)
    outputs.dir(imageDirectory)
    doFirst {
        requireWindows()
        val output = imageDirectory.get().asFile; removeGenerated(output); output.mkdirs()
        commandLine(tool("jpackage"), "--type", "app-image", "--name", applicationName,
            "--app-version", nativeVersion, "--description", "Minecraft Recipe Editor $fullVersion — evaluation alpha, NOT READY",
            "--vendor", "Zircky", "--input", inputDirectory.get().asFile.absolutePath,
            "--main-jar", mainJar.get().archiveFileName.get(), "--main-class", "dev.recipeeditor.app.Launcher",
            "--runtime-image", runtimeDirectory.get().asFile.absolutePath, "--icon", icon.asFile.absolutePath,
            "--java-options", "-Xmx2g", "--java-options", "-Dfile.encoding=UTF-8", "--dest", output.absolutePath)
    }
    doLast {
        imageDirectory.get().file("$applicationName/app/.mre-windows-version").asFile.writeText(nativeVersion + "\n")
    }
}

val prepareInstallerResources by tasks.registering {
    val jpackageModule = java21.map { it.metadata.installationPath.file("jmods/jdk.jpackage.jmod") }
    inputs.file(jpackageModule)
    inputs.file(installLocationInclude)
    outputs.dir(installerResources)
    doLast {
        val output = installerResources.get().asFile
        removeGenerated(output)
        output.mkdirs()
        val jmod = jpackageModule.get().asFile
        val resource = "classes/jdk/jpackage/internal/resources/main.wxs"
        val original = ZipFile(jmod).use { zip ->
            zip.getInputStream(checkNotNull(zip.getEntry(resource)) { "Missing $resource in $jmod" })
                .bufferedReader().use { it.readText() }
        }
        fun String.replaceRequired(before: String, after: String): String {
            check(indexOf(before) >= 0 && indexOf(before) == lastIndexOf(before)) {
                "The JDK jpackage WiX template changed. Review the Windows installer overrides."
            }
            return replace(before, after)
        }
        val restoreDirectory = """
              <Custom Action="MreRestoreInstallDir" Before="CostInitialize">NOT Installed AND JP_UPGRADABLE_FOUND AND MRE_INSTALLED_DIR</Custom>
              <Custom Action="MreRestoreLegacyDir" Before="MreRestoreInstallDir">NOT Installed AND JP_UPGRADABLE_FOUND AND NOT MRE_INSTALLED_DIR AND MRE_LEGACY_INSTALL_DIR</Custom>
        """.trimIndent()
        val fragment = installLocationInclude.asFile.readText()
            .substringAfter("<Include>").substringBefore("</Include>")
        File(output, "main.wxs").writeText(original
            .replaceRequired("    <Feature Id=", "$fragment\n    <Feature Id=")
            .replaceRequired("      <ComponentGroupRef Id=\"Files\"/>",
                "      <ComponentGroupRef Id=\"Files\"/>\n      <ComponentRef Id=\"MreInstallLocation\"/>")
            .replaceRequired("After=\"JpFindRelatedProducts\">JP_DOWNGRADABLE_FOUND",
                "After=\"JpFindRelatedProducts\">NOT Installed AND JP_DOWNGRADABLE_FOUND")
            .replaceRequired("<RemoveExistingProducts Before=\"CostInitialize\"/>", """
                <RemoveExistingProducts After="InstallInitialize"/>
                $restoreDirectory
                <Custom Action="MreRequireKnownDirectory" After="CostFinalize">NOT Installed AND JP_UPGRADABLE_FOUND AND NOT MRE_INSTALLED_DIR AND NOT MRE_LEGACY_INSTALL_DIR</Custom>
                <Custom Action="MreRequireLegacyBackup" After="MreRequireKnownDirectory"><![CDATA[NOT Installed AND JP_UPGRADABLE_FOUND AND MRE_LEGACY_INSTALL_DIR AND NOT MRE_INSTALLED_DIR AND MRE_LEGACY_DATA_BACKED_UP <> "1"]]></Custom>
            """.trimIndent())
            .replaceRequired("<InstallUISequence>", "<InstallUISequence>\n$restoreDirectory"))
        File(output, "overrides.wxi").writeText("<Include><?undef JpAllowDowngrades?></Include>\n")
    }
}

fun installer(taskName: String, kind: String) = tasks.register<Exec>(taskName) {
    group = "distribution"
    description = "Creates a real per-user Windows $kind installer with jpackage/WiX."
    dependsOn(packageWindows, prepareInstallerResources)
    inputs.dir(imageDirectory); inputs.dir(installerResources); inputs.file(icon); inputs.property("version", fullVersion)
    if (kind == "msi") inputs.file(disableRecursiveCleanup)
    val output = installerDirectory.map { it.file("$applicationName-$fullVersion-windows-x64.$kind") }
    outputs.file(output)
    doFirst {
        requireWindows()
        val wix = providers.gradleProperty("wixHome").orNull ?: System.getenv("WIX")
        if (!wix.isNullOrBlank()) {
            val directory = file(wix)
            check(File(directory, "candle.exe").isFile && File(directory, "light.exe").isFile) { "wixHome must contain WiX 3 candle.exe and light.exe" }
            environment("PATH", directory.absolutePath + File.pathSeparator + System.getenv("PATH"))
        }
        val searchPath = environment["PATH"]?.toString() ?: System.getenv("PATH").orEmpty()
        check(listOf("candle.exe", "light.exe").all { name -> searchPath.split(File.pathSeparator).any { File(it, name).isFile } }) {
            "Windows installer requires WiX 3 candle.exe/light.exe. Set -PwixHome=<WiX 3 directory> or WIX/PATH. Portable packageWindowsApp needs no WiX."
        }
        val destination = installerDirectory.get().asFile; destination.mkdirs()
        val generated = File(destination, "$applicationName-$nativeVersion.$kind")
        if (generated.exists()) generated.delete()
        commandLine(tool("jpackage"), "--verbose", "--type", kind, "--name", applicationName, "--app-version", nativeVersion,
            "--description", "Minecraft Recipe Editor $fullVersion — evaluation alpha, NOT READY", "--vendor", "Zircky",
            "--app-image", imageDirectory.get().dir(applicationName).asFile.absolutePath,
            "--icon", icon.asFile.absolutePath, "--dest", destination.absolutePath,
            "--resource-dir", (if (kind == "exe") exeResourcesDirectory else installerResources).get().asFile.absolutePath,
            "--install-dir", "${applicationName}App",
            "--win-per-user-install", "--win-menu", "--win-menu-group", "Minecraft Recipe Editor Alpha",
            "--win-shortcut", "--win-shortcut-prompt", "--win-dir-chooser", "--win-upgrade-uuid", "c9a88b06-3b35-4bf7-9513-a7cd32819cc7")
    }
    doLast {
        val generated = installerDirectory.get().file("$applicationName-$nativeVersion.$kind").asFile
        check(generated.isFile && generated.length() > 0) { "jpackage did not create the requested installer" }
        if (kind == "msi") {
            val edit = providers.exec {
                commandLine("cscript.exe", "//nologo", disableRecursiveCleanup.asFile.absolutePath, generated.absolutePath)
                isIgnoreExitValue = true
            }
            check(edit.result.get().exitValue == 0) {
                "Could not disable recursive MSI uninstall cleanup: ${edit.standardError.asText.get()}"
            }
        }
        java.nio.file.Files.move(generated.toPath(), output.get().asFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
val createMsiInstaller = installer("createMsiInstaller", "msi")
val exeInstallerResources by tasks.registering(Sync::class) {
    dependsOn(prepareInstallerResources)
    from(installerResources)
    from(embedReleaseMsi)
    into(exeResourcesDirectory)
}
val createInstaller = installer("createInstaller", "exe").apply {
    configure {
        dependsOn(createMsiInstaller, exeInstallerResources)
        inputs.files(createMsiInstaller, exeInstallerResources)
        doFirst {
            environment("MRE_RELEASE_MSI", createMsiInstaller.get().outputs.files.singleFile.absolutePath)
        }
    }
}

val imageZip by tasks.registering(Zip::class) {
    dependsOn(packageWindows)
    from(imageDirectory)
    from(rootProject.file("packaging/windows/.mre-portable")) { into(applicationName) }
    from(releaseDocs) { into(applicationName) }
    from(rootProject.file("packaging/DISTRIBUTION-NOTICE.txt")) { into(applicationName) }
    destinationDirectory.set(windowsRoot.map { it.dir("archives") })
    archiveFileName.set("$applicationName-$fullVersion-Portable.zip")
    isReproducibleFileOrder = true
    isPreserveFileTimestamps = false
}

val desktopReleaseJar by tasks.registering(Jar::class) {
    group = "distribution"
    description = "Builds the desktop launcher JAR with a relative lib/ classpath."
    dependsOn(mainJar, ":stageCompanion")
    from(mainJar.map { zipTree(it.archiveFile.get().asFile) }) { exclude("META-INF/MANIFEST.MF") }
    from(stagedCompanions) { into("companions") }
    inputs.files(runtimeClasspath)
    manifest.attributes("Main-Class" to "dev.recipeeditor.app.Launcher", "Implementation-Version" to fullVersion)
    doFirst {
        manifest.attributes("Class-Path" to runtimeClasspath.get().files.sortedBy { it.name }
            .joinToString(" ") { "lib/${it.name}" })
    }
    destinationDirectory.set(windowsRoot.map { it.dir("archives") })
    archiveFileName.set("$applicationName-$fullVersion.jar")
}

val releaseStem = "$applicationName-$fullVersion"
val setupName = "$releaseStem-Setup.exe"
val msiName = "$releaseStem.msi"
val fullZipName = "$releaseStem-Full.zip"
val publishedDirectory = windowsRoot.map { it.dir("artifacts/$fullVersion") }
val fullContents = windowsRoot.map { it.dir("full-contents") }
val innerMetadata = windowsRoot.map { it.dir("full-metadata") }
val setupFile = installerDirectory.map { it.file("$releaseStem-windows-x64.exe") }
val msiFile = installerDirectory.map { it.file("$releaseStem-windows-x64.msi") }
val noticesFile = rootProject.file("packaging/DISTRIBUTION-NOTICE.txt")

fun writeMetadata(output: File, base: File, files: List<File>) {
    output.mkdirs()
    check(files.isNotEmpty() && files.all { it.isFile && it.length() > 0 }) { "Required release artifact missing" }
    val hashes = files.associate { it.relativeTo(base).invariantSeparatorsPath to sha256(it) }.toSortedMap()
    val runtime = Properties().apply { runtimeDirectory.get().file("release").asFile.inputStream().use(::load) }
    val companion = ZipFile(companionJar.get().asFile).use { zip ->
        Properties().apply {
            val entry = checkNotNull(zip.getEntry("dev/recipeeditor/companionprotocol/companion.properties"))
            zip.getInputStream(entry).use(::load)
        }
    }
    check(companion.getProperty("version") == companionVersion && companion.getProperty("gitRevision") == gitCommit.get()) {
        "Companion version or build revision differs from this release"
    }
    File(output, "SHA256SUMS.txt").writeText(hashes.entries.joinToString("\n", postfix = "\n") { "${it.value}  ${it.key}" }, Charsets.UTF_8)
    val rows = hashes.entries.joinToString(",\n") { (name, hash) ->
        "    {\"name\":${json(name)},\"sha256\":${json(hash)},\"bytes\":${File(base, name).length()}}"
    }
        File(output, "release-manifest.json").writeText("""
            {
              "application":"Minecraft Recipe Editor",
              "version":${json(fullVersion)},
              "nativeWindowsVersion":${json(nativeVersion)},
              "protocolVersion":${providers.gradleProperty("protocolVersion").get()},
              "projectFormatVersion":${providers.gradleProperty("projectFormatVersion").get()},
              "platform":"windows-x64",
              "targetOS":"Windows",
              "targetArchitecture":"x64",
              "releaseStage":"alpha",
              "releaseStatus":"NOT READY",
              "signed":false,
              "builtAt":${json(Instant.now().toString())},
              "gitCommit":${json(gitCommit.get())},
              "javaRuntimeVersion":${json(runtime.getProperty("JAVA_RUNTIME_VERSION", runtime.getProperty("JAVA_VERSION")).trim('"'))},
              "companions":[
                {"version":${json(companionVersion)},"buildId":${json(companion.getProperty("gitRevision"))},"sha256":${json(sha256(companionJar.get().asFile))},"minecraft":"1.20.1","loader":"FORGE","loaderRange":"47.x","java":17},
                {"version":${json(neoCompanionVersion)},"sha256":${json(sha256(neoCompanionJar.get().asFile))},"minecraft":"1.21.1","loader":"NEOFORGE","loaderRange":"21.1.x","java":21}
              ],
              "artifacts":[
            $rows
              ]
            }
        """.trimIndent() + "\n", Charsets.UTF_8)
}

val stageFullWindowsRelease by tasks.registering(Sync::class) {
    dependsOn(createInstaller, createMsiInstaller, desktopReleaseJar, dependencyNotices)
    into(fullContents)
    from(setupFile) { into("installers"); rename { setupName } }
    from(msiFile) { into("installers"); rename { msiName } }
    from(imageDirectory) { into("portable") }
    from(rootProject.file("packaging/windows/.mre-portable")) { into("portable/$applicationName") }
    from(desktopReleaseJar) { into("java") }
    from(runtimeClasspath) { into("java/lib") }
    from(stagedCompanions) { into("java/companions") }
    from(companionJar) { into("minecraft-mod/forge/1.20.1") }
    from(neoCompanionJar) { into("minecraft-mod/neoforge/1.21.1") }
    from(stagedCompanions.map { it.file("companion-manifest.json") }) { into("minecraft-mod") }
    from(releaseDocs) { into("documentation") }
    from(noticesFile)
    from(rootProject.file("packaging/licenses")) { into("legal/supplemental") }
    from(noticesDirectory) { into("legal/runtime-dependencies") }
}

val fullWindowsMetadata by tasks.registering {
    dependsOn(stageFullWindowsRelease)
    outputs.dir(innerMetadata)
    outputs.upToDateWhen { false }
    doLast {
        val base = fullContents.get().asFile
        writeMetadata(innerMetadata.get().asFile, base,
            listOf("installers/$setupName", "installers/$msiName", "java/$releaseStem.jar",
                "portable/$applicationName/$applicationName.exe", "minecraft-mod/forge/1.20.1/$companionName",
                "portable/$applicationName/app/$companionPath/$companionName",
                "minecraft-mod/neoforge/1.21.1/$neoCompanionName", "portable/$applicationName/app/$neoCompanionPath/$neoCompanionName")
                .map { File(base, it) } + File(base, "java/lib").listFiles().orEmpty())
    }
}

val fullWindowsZip by tasks.registering(Zip::class) {
    dependsOn(fullWindowsMetadata)
    into("$releaseStem-Full") {
        from(fullContents)
        from(innerMetadata)
    }
    destinationDirectory.set(windowsRoot.map { it.dir("archives") })
    archiveFileName.set(fullZipName)
    isReproducibleFileOrder = true
    isPreserveFileTimestamps = false
}

tasks.register<Sync>("releaseManifest") {
    group = "distribution"
    description = "Assembles and verifies the complete unsigned Windows alpha release."
    dependsOn(fullWindowsZip, imageZip)
    into(publishedDirectory)
    from(setupFile) { rename { setupName } }
    from(msiFile) { rename { msiName } }
    from(imageZip, desktopReleaseJar, fullWindowsZip)
    from(companionJar, neoCompanionJar)
    from(stagedCompanions) { into("companions") }
    from(runtimeClasspath) { into("lib") }
    from(releaseDocs)
    from(noticesFile)
    from(noticesDirectory) { into("legal/runtime-dependencies") }
    from(rootProject.file("packaging/licenses")) { into("legal/supplemental") }
    outputs.upToDateWhen { false }
    doLast {
        val root = publishedDirectory.get().asFile
        val expected = listOf(setupName, msiName, "$releaseStem-Portable.zip", "$releaseStem.jar", companionName, neoCompanionName, fullZipName)
            .map { File(root, it) }
        writeMetadata(root, root, expected + File(root, "lib").listFiles().orEmpty())
        fun verifyArchive(name: String, required: List<String>, companionEntries: List<String>) {
            ZipFile(File(root, name)).use { archive ->
                check(required.all { archive.getEntry(it) != null }) { "Missing required entries in $name" }
                companionEntries.forEach { entry ->
                    val packaged = checkNotNull(archive.getEntry(entry)) { "Missing $entry in $name" }
                    val expectedHash = sha256(File(root, entry.substringAfterLast('/')))
                    check(archive.getInputStream(packaged).use(::sha256) == expectedHash) { "Different Companion in $name" }
                }
            }
        }
        check(File(root, setupName).inputStream().use { it.readNBytes(2).contentEquals(byteArrayOf(77, 90)) })
        check(File(root, msiName).inputStream().use { it.readNBytes(8).contentEquals(
            byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte(), 0xa1.toByte(), 0xb1.toByte(), 0x1a, 0xe1.toByte())) })
        verifyArchive("$releaseStem-Portable.zip", listOf("$applicationName/$applicationName.exe", "$applicationName/runtime/release",
            "$applicationName/.mre-portable", "$applicationName/app/.mre-windows-version"),
            listOf("$applicationName/app/$companionPath/$companionName", "$applicationName/app/$neoCompanionPath/$neoCompanionName"))
        verifyArchive("$releaseStem.jar", listOf("META-INF/MANIFEST.MF", "dev/recipeeditor/app/Launcher.class"),
            listOf("$companionPath/$companionName", "$neoCompanionPath/$neoCompanionName"))
        val nested = "$releaseStem-Full"
        verifyArchive(fullZipName, listOf("$nested/installers/$setupName", "$nested/installers/$msiName",
            "$nested/java/$releaseStem.jar", "$nested/release-manifest.json", "$nested/SHA256SUMS.txt"),
            listOf("$nested/minecraft-mod/forge/1.20.1/$companionName",
                "$nested/portable/$applicationName/app/$companionPath/$companionName",
                "$nested/minecraft-mod/neoforge/1.21.1/$neoCompanionName",
                "$nested/portable/$applicationName/app/$neoCompanionPath/$neoCompanionName"))
    }
}
