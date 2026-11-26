// Top-level build file where you can add configuration options common to all sub-projects/modules.
// AGP 9 has Kotlin built in, so org.jetbrains.kotlin.android is no longer declared.
plugins {
    id("com.android.application") version "9.2.1" apply false
    // Compose Compiler is now a separate Kotlin plugin (required for Kotlin 2.0+);
    // its version always matches the Kotlin version exactly.
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
    // KSP no longer uses the "<kotlin>-<ksp>" version scheme (since KSP 2.3.0 it is
    // independent of the Kotlin version). 2.3.11 is the latest release and supports Kotlin 2.4.0.
    id("com.google.devtools.ksp") version "2.3.11" apply false
}