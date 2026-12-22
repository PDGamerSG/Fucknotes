import java.util.Properties
import org.jetbrains.compose.desktop.application.dsl.AotMode
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.compose") version "1.13.0"
}

kotlin {
    jvmToolchain(21)
}

// The document editor is one source folder compiled into this app and the Android app.
sourceSets.main {
    kotlin.srcDir(rootProject.file("document-ui/src"))
    resources.srcDir(rootProject.file("document-ui/fonts"))
}

dependencies {
    implementation(project(":sync"))
    implementation(project(":document"))
    implementation("org.jetbrains.compose.desktop:desktop-jvm:1.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
    implementation("org.jetbrains.compose.material3:material3:1.13.0")
    // Gives coroutines the window's own thread as Dispatchers.Main.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.coroutines.get()}")
    implementation("com.github.javakeyring:java-keyring:1.0.4")
    // Reads PDF files into notebooks, writes notes as PDF, and prints.
    implementation("org.apache.pdfbox:pdfbox:3.0.8")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(project(":sync", "fakes"))
    testImplementation("org.jetbrains.compose.ui:ui-test-junit4:1.13.0")
    for (module in listOf("storage", "strokes", "nativeloader", "brush", "geometry")) {
        testImplementation("androidx.ink:ink-$module-jvm:1.1.0-alpha14")
    }
}

val localProperties = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
    .asText.map { text -> Properties().apply { load(text.reader()) } }.orElse(Properties())
fun googleSetting(property: String, variable: String) = providers.environmentVariable(variable)
    .orElse(providers.gradleProperty(property))
    .orElse(localProperties.map { it.getProperty(property, "") })

val googleId = googleSetting("google.desktop.clientId", "FUCKNOTES_GOOGLE_CLIENT_ID")
val googleSecret = googleSetting("google.desktop.clientSecret", "FUCKNOTES_GOOGLE_CLIENT_SECRET")
val googleResources = layout.buildDirectory.dir("generated/oauth")

val generateGoogleClient by tasks.registering {
    // Treat the generated resource as local build output.
    outputs.dir(googleResources)
    doNotTrackState("Contains locally supplied Google client credentials")
    doLast {
        val resource = googleResources.get().file("google-desktop.properties").asFile
        resource.parentFile.mkdirs()
        resource.outputStream().use { output ->
            Properties().apply {
                setProperty("clientId", googleId.get())
                setProperty("clientSecret", googleSecret.get())
            }.store(output, null)
        }
    }
}
sourceSets.main { resources.srcDir(googleResources) }
tasks.processResources {
    dependsOn(generateGoogleClient)
    from("icons/fucknotes.png")
    outputs.doNotCacheIf("Contains Google client configuration") { true }
}
tasks.jar { outputs.doNotCacheIf("Contains Google client configuration") { true } }

compose.desktop {
    application {
        mainClass = "com.example.fucknotes.desktop.MainKt"
        if (System.getProperty("os.name").startsWith("Mac")) {
            jvmArgs("--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED")
        }
        buildTypes.release {
            proguard { isEnabled.set(false) }
            // The app runs once while it is packaged, and Java keeps the classes a start needs ready to
            // use. That run needs a screen, which the machine that builds for Linux does not have.
            // -PclassArchive=false leaves it out: the app then only starts slower.
            if (!System.getProperty("os.name").startsWith("Linux") && providers.gradleProperty("classArchive").orNull != "false") aot { mode = AotMode.AppCdsPrebuild }
        }
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "Fucknotes"
            packageVersion = "1.4.0"
            description = "Notebooks, documents and notes on all your devices"
            modules("java.net.http", "jdk.httpserver", "jdk.security.auth", "jdk.crypto.ec", "jdk.unsupported")
            // The app offers itself for these; what opens them by default stays as it is.
            fileAssociation("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx", "Word document")
            fileAssociation("text/markdown", "md", "Markdown text")
            fileAssociation("application/pdf", "pdf", "PDF document")
            macOS {
                bundleID = "com.example.fucknotes.desktop"
                iconFile.set(project.file("icons/fucknotes.icns"))
            }
            windows {
                iconFile.set(project.file("icons/fucknotes.ico"))
                // Installs for the signed-in person without asking for an administrator. A newer version
                // replaces an older one because this id stays the same: never change it.
                perUserInstall = true
                upgradeUuid = "2ad2be98-3a68-498c-9319-fb46730214e8"
                menu = true
                menuGroup = "Fucknotes"
                shortcut = true
            }
            linux { iconFile.set(project.file("icons/fucknotes.png")) }
        }
    }
}

// The class archive is put into the app after the app was signed, and macOS calls an app whose seal does
// not fit damaged. So it is sealed again, with the same rights.
if (System.getProperty("os.name").startsWith("Mac")) tasks.matching { it.name == "createReleaseAotArchive" }.configureEach {
    val bundle = layout.buildDirectory.dir("compose/binaries/main-release/app/Fucknotes.app").map { it.asFile.path }
    doLast {
        fun codesign(vararg words: String) {
            val run = ProcessBuilder("codesign", *words, bundle.get()).redirectErrorStream(true).start()
            val said = run.inputStream.bufferedReader().readText()
            check(run.waitFor() == 0) { said }
        }
        codesign("--force", "--sign", "-", "--preserve-metadata=identifier,entitlements,flags,runtime")
        codesign("--verify", "--strict")
    }
}

tasks.register<JavaExec>("screenshots") {
    group = "verification"
    description = "Render the sample desktop library off-screen: -Pshots=<names, comma separated>"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.example.fucknotes.desktop.ScreenshotsKt"
    systemProperty("java.awt.headless", "true")
    args(listOf(layout.buildDirectory.dir("screenshots").get().asFile.absolutePath) + providers.gradleProperty("shots").orNull?.split(',').orEmpty())
}

tasks.register<JavaExec>("libraryBench") {
    group = "verification"
    description = "Time opening a large generated library: -Plibrary=<folder>"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.example.fucknotes.desktop.LibraryBenchKt"
    args(providers.gradleProperty("library").orNull ?: layout.buildDirectory.dir("bench-library").get().asFile.absolutePath)
}

tasks.register<JavaExec>("windowRun") {
    group = "verification"
    description = "Work in the real window and look at what it saved: -Pphase=write, again, other, typing, keys or top"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.example.fucknotes.desktop.run.WindowRunKt"
    if (System.getProperty("os.name").startsWith("Mac")) jvmArgs("--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED")
    args(providers.gradleProperty("phase").getOrElse("write"), layout.buildDirectory.dir("window-run").get().asFile.absolutePath)
}

tasks.register<JavaExec>("documentShots") {
    group = "verification"
    description = "Render the sample document's pages off-screen"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.example.fucknotes.desktop.document.DocumentShotsKt"
    systemProperty("java.awt.headless", "true")
    args(layout.buildDirectory.dir("document-shots").get().asFile.absolutePath)
}

tasks.register<JavaExec>("documentDemo") {
    group = "application"
    description = "Open the document editor alone with a sample document"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.example.fucknotes.desktop.document.DemoKt"
}

// Tests that forget to name a data folder must not reach the owner's own.
tasks.test { environment("FUCKNOTES_DATA_DIR", temporaryDir.resolve("data").absolutePath) }
