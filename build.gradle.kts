plugins {
    id("com.android.application") version "9.4.0" apply false
    kotlin("jvm") version "2.4.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10" apply false
    id("com.google.devtools.ksp") version "2.3.12" apply false
}

// Optional ASCII output directory for Windows Java test-worker path limitations.
providers.gradleProperty("tasksense.buildRoot").orNull?.let { outputRoot ->
    subprojects { layout.buildDirectory.set(file("$outputRoot/$name")) }
}
