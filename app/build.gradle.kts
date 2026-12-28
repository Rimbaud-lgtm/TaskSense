plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "ai.tasksense.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "ai.tasksense.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 14
        versionName = "0.7.0-semantic-preview"
        ndk { abiFilters.add("arm64-v8a");if(providers.gradleProperty("tasksense.emulator").orNull=="true")abiFilters.add("x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["notClass"]="ai.tasksense.app.Phase4UpgradeTest"
        resValue("string", "app_name", "TaskSense AI")
        manifestPlaceholders["launcherEnabled"]="true"
    }
    buildTypes {
        debug {
            val verification = providers.gradleProperty("tasksense.verificationBuild").orNull == "true"
            val verificationSuffix=providers.gradleProperty("tasksense.verificationSuffix").orNull?:".verification"
            require(verificationSuffix in setOf(".verification",".upgrade.verification"))
            val experience=providers.gradleProperty("tasksense.experienceBuild").orNull=="true"
            applicationIdSuffix = if(verification) verificationSuffix else if(experience) ".experience" else ".debug"
            resValue("string", "app_name", if(verification) "TaskSense AI · 自动化验证" else if(experience) "TaskSense AI · 集中体验" else "TaskSense AI")
            manifestPlaceholders["testTargetPackage"]="ai.tasksense.app"+applicationIdSuffix
            manifestPlaceholders["launcherEnabled"]=if(verification)"false" else "true"
        }
        release { isMinifyEnabled = false }
        // Not debuggable, so scrolling feels like a real release. Installs next to the existing app with its own empty data.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix=".preview";versionNameSuffix="-ui"
            signingConfig=signingConfigs.getByName("debug")
            resValue("string","app_name","TaskSense新")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; resValues = true }
    sourceSets.getByName("preview").kotlin.directories.add("src/release/kotlin")
    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
    sourceSets.getByName("androidTest").assets.srcDir("$rootDir/tests/fixtures")
    lint { abortOnError = true }
}
dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core:1.18.0")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.vanniktech:android-image-cropper:4.7.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
    testImplementation("junit:junit:4.13.2")
    // Older versions pulled in by the Compose test library do not know Android 16.1.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
val prepareAndroidPhase45Baseline=tasks.register<Sync>("prepareAndroidPhase45Baseline") {
    from(rootProject.file("tests/baselines/phase45/recognition")) {
        include("ChineseTimeParser.kt","RuleBasedExtractor.kt")
        filter { line:String -> if(line=="package ai.tasksense.core.recognition")
            "package ai.tasksense.app.evaluation.phase45baseline\nimport ai.tasksense.core.recognition.*" else line }
    }
    into(layout.buildDirectory.dir("generated/phase45AndroidBaseline"))
}
android.sourceSets.getByName("androidTest").kotlin.directories.add(layout.buildDirectory.dir("generated/phase45AndroidBaseline").get().asFile.absolutePath)
tasks.matching{it.name.contains("AndroidTest")&&(it.name.startsWith("compile")||it.name.startsWith("ksp")||it.name.contains("lint",ignoreCase=true))}.configureEach{dependsOn(prepareAndroidPhase45Baseline)}
