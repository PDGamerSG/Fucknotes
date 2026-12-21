plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Plain JVM code: the Android app and the desktop app run the very same sync.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// A stand-in for Google Drive on this machine, for trying the apps against each other.
tasks.register<JavaExec>("fakeDrive") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.example.fucknotes.sync.FakeDriveKt"
    args = listOf(providers.gradleProperty("port").getOrElse("8099"))
}
