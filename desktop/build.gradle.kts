import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.compose.desktop)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.dbus.java)
    runtimeOnly(libs.dbus.java.transport)
    runtimeOnly(libs.slf4j.nop)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.compose.ui.test.junit4)
}

// The font of the phone's app
sourceSets.main {
    resources.srcDir("../app/src/main/lib/roboto-flex/res")
}

kotlin.compilerOptions {
    jvmTarget = JvmTarget.JVM_17
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

compose.resources {
    generateResClass = always
    packageOfResClass = "org.asteroidos.desk.texts"
}

compose.desktop.application {
    mainClass = "org.asteroidos.desk.MainKt"
    nativeDistributions {
        packageName = "asteroid-desk"
        packageVersion = "1.0.0"
        targetFormats(TargetFormat.AppImage)
        modules("java.naming", "jdk.security.auth")
    }
}
