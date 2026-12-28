import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.nio.file.Files
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

group = "com.deadliner.windows"
version = "0.1.0"

kotlin { jvmToolchain(21) }

// ---- Core 依赖----
// Core 包 app/ 下的 35 个 jar 全部当文件依赖。其中 28 个是 Kotlin 分叉工具链（-0.3.0）构建的，
// group/module 名与官方相同；文件依赖不参与 Gradle 的版本冲突解析，所以要在应用的类路径上
// 排除 Compose 等传递进来的同名官方模块，保证每个库只有一份。
val coreAppDir = layout.projectDirectory.dir(".deadliner-core/cli-windows/app")
val coreJars = fileTree(coreAppDir) { include("*.jar") }

val coreProvidedModules = listOf(
    "org.jetbrains.kotlin" to "kotlin-stdlib",
    "org.jetbrains.kotlin" to "kotlin-stdlib-common",
    "org.jetbrains.kotlin" to "kotlin-stdlib-jdk7",
    "org.jetbrains.kotlin" to "kotlin-stdlib-jdk8",
    "org.jetbrains.kotlinx" to "kotlinx-coroutines-core",
    "org.jetbrains.kotlinx" to "kotlinx-coroutines-core-jvm",
    "org.jetbrains.kotlinx" to "kotlinx-coroutines-slf4j",
    "org.jetbrains.kotlinx" to "kotlinx-serialization-core",
    "org.jetbrains.kotlinx" to "kotlinx-serialization-core-jvm",
    "org.jetbrains.kotlinx" to "kotlinx-serialization-json",
    "org.jetbrains.kotlinx" to "kotlinx-serialization-json-jvm",
    "org.jetbrains.kotlinx" to "kotlinx-serialization-json-io",
    "org.jetbrains.kotlinx" to "kotlinx-serialization-json-io-jvm",
    "org.jetbrains.kotlinx" to "kotlinx-datetime",
    "org.jetbrains.kotlinx" to "kotlinx-datetime-jvm",
    "org.jetbrains.kotlinx" to "kotlinx-io-core",
    "org.jetbrains.kotlinx" to "kotlinx-io-core-jvm",
    "org.jetbrains.kotlinx" to "kotlinx-io-bytestring",
    "org.jetbrains.kotlinx" to "kotlinx-io-bytestring-jvm",
    "com.squareup.okio" to "okio",
    "com.squareup.okio" to "okio-jvm",
    "com.squareup.okhttp3" to "okhttp",
    "com.squareup.okhttp3" to "okhttp-jvm",
    "org.slf4j" to "slf4j-api",
    "org.jetbrains" to "annotations",
)

// 只作用于应用自己的编译/运行/测试类路径；不能用 configurations.all，否则会把 Kotlin 编译器类路径里的 stdlib 也排除掉。
val appClasspaths = setOf(
    "compileClasspath", "runtimeClasspath",
    "testCompileClasspath", "testRuntimeClasspath",
)
configurations.matching { it.name in appClasspaths }.configureEach {
    coreProvidedModules.forEach { (group, module) -> exclude(group = group, module = module) }
    resolutionStrategy.force(libs.kotlinx.coroutines.swing)
}

dependencies {
    implementation(coreJars)
    // Compose 1.13 起，ui 构件自带所有桌面平台的 skiko 原生库，打包时自动去掉非目标平台的部分。
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.fluent.icons.core)
    implementation(libs.fluent.icons.extended)
    implementation(libs.jna)
    runtimeOnly(libs.slf4j.nop)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.compose.ui.test)
}

val desktopMainClass = "com.deadliner.windows.MainKt"
val desktopJvmArgs = listOf("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8")
val windowsRuntimeModules = file("packaging/windows-runtime-modules.txt").readLines().filter(String::isNotBlank)

// 便携 ZIP 与 MSI 共用的附加许可文本（scripts/package_windows.py 读同一份清单）。MSI 只带 appResourcesRootDir 下的文件，
// 所以先把 packaging/resources 和这些文本一起放进 build/generated/app-resources（全面检查 windows-native-packaging/4）。
val extraLicenses = file("packaging/extra-licenses.txt").readLines().map(String::trim)
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .map { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
val generatedAppResources = layout.buildDirectory.dir("generated/app-resources")
// Java 的本地排序规则来自 OpenJDK，不放进仓库，构建时从本机的完整 JDK 21 导出。
val generatedLocale = layout.buildDirectory.dir("generated/locale")
val exportLocaleRules = tasks.register<Exec>("exportLocaleRules") {
    val java = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    val script = "scripts/ExportLocaleData.java"
    inputs.file(script)
    outputs.dir(generatedLocale)
    doFirst {
        commandLine(java.get().executablePath.asFile.path, "-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8", script,
            "rules", generatedLocale.get().asFile.resolve("locale").path)
    }
}
sourceSets.main { resources.srcDir(exportLocaleRules) }

val stageAppResources = tasks.register<Sync>("stageAppResources") {
    description = "Stages packaging/resources and the CLI and font license texts as the MSI's app resources."
    from("packaging/resources")
    extraLicenses.forEach { (target, source) -> from(source) { into("common/licenses"); rename { target } } }
    into(generatedAppResources)
    // packaging/resources/common/licenses/Unicode-CLDR.md is read-only; a read-only copy cannot be replaced by the next run.
    filePermissions { user { read = true; write = true } }
    doFirst { destinationDir.walk().forEach { it.setWritable(true, true) } }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach {
    dependsOn(stageAppResources)
    // Earlier builds left read-only copies in Compose's output; make them replaceable.
    doFirst { outputs.files.forEach { dir -> dir.walk().forEach { it.setWritable(true, true) } } }
}

compose.desktop {
    application {
        mainClass = desktopMainClass
        jvmArgs += desktopJvmArgs
        nativeDistributions {
            // 正式版在用户自己的 Windows 电脑上打 MSI（A3）；Mac 上只打便携 zip。
            targetFormats(TargetFormat.Msi)
            packageName = "Deadliner for Windows"
            packageVersion = project.version.toString()
            vendor = "Deadliner"
            modules(*windowsRuntimeModules.toTypedArray())
            appResourcesRootDir.set(generatedAppResources)
            windows {
                iconFile.set(layout.projectDirectory.file("packaging/windows/deadliner.ico"))
                menu = true
                menuGroup = "Deadliner"
                shortcut = true
            }
        }
    }
}

// The coreSmoke entry point writes sample data; it runs from the classes directory and never ships (full check windows-native-packaging/5).
tasks.named<Jar>("jar") {
    exclude("com/deadliner/windows/dev/**")
    // The portable archive already normalizes file times. Normalize its application JAR as well.
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.withType<Test>().configureEach {
    useJUnit()
    // 测试不碰真实数据：数据目录指向 build 下的临时目录。
    val testData = layout.buildDirectory.dir("test-data").get().asFile
    environment("DEADLINER_DATA_DIR", testData.absolutePath)
    // Skiko 解压原生库及写锁文件时读取 user.home。测试进程单独使用构建缓存，避免读写用户主目录。
    systemProperty("user.home", layout.buildDirectory.dir("test-home").get().asFile.absolutePath)
    // 参考图在 UTC+1 下生成。
    systemProperty("user.timezone", "GMT+01:00")
    systemProperty("deadliner.screenshotDir", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
    systemProperty("file.encoding", "UTF-8")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// MSI 的 app\resources 要带便携 ZIP 的全部许可文本。
tasks.register("checkAppResources") {
    group = "verification"
    description = "Fails if the MSI's prepared app resources lack a license text that the portable ZIP ships."
    dependsOn("prepareAppResources")
    val expected = file("packaging/resources/common/licenses").list().orEmpty().sorted() + extraLicenses.map { it.first }
    doLast {
        val prepared = tasks.getByName("prepareAppResources").outputs.files.singleFile
        val missing = expected.filterNot { prepared.resolve("licenses/$it").isFile }
        check(missing.isEmpty()) { "MSI app resources in $prepared are missing: $missing" }
        logger.lifecycle("MSI app resources: ${expected.size} license files present")
    }
}

// 「Core 依赖」的验收：运行类路径上每个类只出现在一个 jar 里（Core 包的分叉 jar 与官方构件不重复）。
tasks.register("checkDuplicateClasses") {
    group = "verification"
    description = "Fails if any class appears in more than one jar on the runtime classpath."
    val runtimeJars = configurations.named("runtimeClasspath").map { it.files.filter { f -> f.name.endsWith(".jar") } }
    inputs.files(runtimeJars)
    doLast {
        val owners = mutableMapOf<String, MutableList<String>>()
        runtimeJars.get().forEach { jar ->
            ZipFile(jar).use { zip ->
                zip.entries().asSequence()
                    .map { it.name }
                    .filter { it.endsWith(".class") && !it.startsWith("META-INF/") && it != "module-info.class" }
                    .forEach { owners.getOrPut(it) { mutableListOf() }.add(jar.name) }
            }
        }
        val duplicates = owners.filterValues { it.size > 1 }
        val byJars = duplicates.entries.groupBy({ it.value.sorted().joinToString(" + ") }, { it.key })
        byJars.forEach { (jars, classes) -> logger.lifecycle("duplicate: $jars (${classes.size} classes, e.g. ${classes.first()})") }
        logger.lifecycle("runtime jars = ${runtimeJars.get().size}, classes = ${owners.size}, duplicated classes = ${duplicates.size}")
        check(duplicates.isEmpty()) { "${duplicates.size} classes appear in more than one jar" }
    }
}

// 在临时目录建库、写入示例任务、读出任务列表并打印。
tasks.register<JavaExec>("coreSmoke") {
    group = "verification"
    description = "Creates a database in a temporary directory and prints the task list."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "com.deadliner.windows.dev.CoreSmokeKt"
    val smokeDir = layout.buildDirectory.dir("core-smoke").get().asFile
    doFirst {
        Files.createDirectories(smokeDir.toPath())
        environment("DEADLINER_DATA_DIR", Files.createTempDirectory(smokeDir.toPath(), "run-").toAbsolutePath().toString())
    }
}


fun registerWindowsPackage(taskName: String, corePreview: Boolean) = tasks.register<Exec>(taskName) {
    group = "distribution"
    description = if (corePreview) "Builds a local technical preview with the pinned Windows CLI runtime."
        else "Builds a Windows x64 portable ZIP using local Windows JDK 21 jmods or a complete runtime."
    val applicationJar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    val runtimeJars = configurations.named("runtimeClasspath")
    val host = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    val sourceOptions = listOf("windowsJdk" to "--windows-jdk", "windowsJmods" to "--windows-jmods", "windowsRuntime" to "--windows-runtime")
    val selected = sourceOptions.mapNotNull { (property, argument) ->
        providers.gradleProperty("deadliner.$property").orNull?.let { argument to file(it) }
    }
    val output = layout.buildDirectory.dir(if (corePreview) "preview" else "portable")
    val applicationVersion = project.version.toString()
    val python = providers.gradleProperty("deadliner.python").orElse(if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3")
    dependsOn(applicationJar, "checkDuplicateClasses")
    inputs.file(applicationJar)
    inputs.files(runtimeJars, "packaging", "scripts/package_windows.py", extraLicenses.map { it.second })
    inputs.file("scripts/core_package.py")
    inputs.property("runtimeSource", selected.joinToString { (option, path) -> "$option=$path" })
    if (corePreview) {
        inputs.file("core-package.lock.json")
        inputs.files(fileTree(".deadliner-core/packages") { exclude("install.lock", "installed-*") })
    } else {
        selected.forEach { (option, path) -> inputs.dir(if (option == "--windows-jdk") path.resolve("jmods") else path) }
    }
    inputs.property("version", applicationVersion)
    inputs.property("mainClass", desktopMainClass)
    inputs.property("jvmArgs", desktopJvmArgs)
    val suffix = if (corePreview) "-technical-preview-core-runtime" else ""
    outputs.file(output.map { it.file("Deadliner-Windows-$applicationVersion-x64$suffix.zip") })
    outputs.file(output.map { it.file("SHA256.txt") })
    doFirst {
        val sourceArgs = if (corePreview) {
            check(selected.isEmpty()) { "packageCoreRuntimePreview takes its runtime from core-package.lock.json." }
            listOf("--locked-core-preview")
        } else {
            check(selected.size == 1) {
                "Supply exactly one local Windows x64 JDK 21 input: -Pdeadliner.windowsJdk=<JDK>, " +
                    "-Pdeadliner.windowsJmods=<jmods> or -Pdeadliner.windowsRuntime=<complete runtime>."
            }
            val (option, source) = selected.single()
            listOf(option, source.absolutePath)
        }
        val jarList = temporaryDir.resolve("runtime-jars.txt")
        jarList.writeText(runtimeJars.get().files.sortedBy { it.absolutePath }.joinToString("\n") { it.absolutePath }, Charsets.UTF_8)
        commandLine(listOf(python.get(), "scripts/package_windows.py") + sourceArgs + listOf(
            "--host-jdk", host.get().metadata.installationPath.asFile.absolutePath,
            "--application-jar", applicationJar.get().asFile.absolutePath, "--jar-list", jarList.absolutePath,
            "--version", applicationVersion, "--main-class", desktopMainClass, "--output-dir", output.get().asFile.absolutePath,
        ) + desktopJvmArgs.map { "--jvm-arg=$it" })
    }
}

registerWindowsPackage("packagePortableWindows", corePreview = false)
registerWindowsPackage("packageCoreRuntimePreview", corePreview = true)
