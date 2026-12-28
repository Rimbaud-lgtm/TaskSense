plugins { kotlin("jvm") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.code.gson:gson:2.11.0")
}
// Test-only replay of the exact Phase4 engine. The immutable originals retain their original hashes.
val preparePhase4Baseline = tasks.register<Sync>("preparePhase4Baseline") {
    from(rootProject.file("tests/baselines/phase4/recognition")) {
        include("ChineseTimeParser.kt", "RuleBasedExtractor.kt")
        filter { line: String ->
            if (line == "package ai.tasksense.core.recognition")
                "package ai.tasksense.core.evaluation.phase4baseline\nimport ai.tasksense.core.recognition.*"
            else line
        }
    }
    into(layout.buildDirectory.dir("generated/phase4Baseline"))
}
kotlin.sourceSets.named("test") { kotlin.srcDir(preparePhase4Baseline.map { it.destinationDir }) }
tasks.named("compileTestKotlin") { dependsOn(preparePhase4Baseline) }
val preparePhase45Baseline = tasks.register<Sync>("preparePhase45Baseline") {
    from(rootProject.file("tests/baselines/phase45/recognition")) {
        include("ChineseTimeParser.kt", "RuleBasedExtractor.kt")
        filter { line: String -> if(line=="package ai.tasksense.core.recognition")
            "package ai.tasksense.core.evaluation.phase45baseline\nimport ai.tasksense.core.recognition.*" else line }
    }
    into(layout.buildDirectory.dir("generated/phase45Baseline"))
}
kotlin.sourceSets.named("test") { kotlin.srcDir(preparePhase45Baseline.map { it.destinationDir }) }
tasks.named("compileTestKotlin") { dependsOn(preparePhase45Baseline) }
val preparePhase51PolicyBaseline=tasks.register<Sync>("preparePhase51PolicyBaseline") {
    from(rootProject.file("tests/baselines/phase51-frozen")) {
        include("AutoCreatePolicy.kt","RuleBasedExtractor.kt","ChineseTimeParser.kt")
        filter{line:String->if(line=="package ai.tasksense.core.recognition")
            "package ai.tasksense.core.evaluation.phase51baseline\nimport ai.tasksense.core.recognition.*" else line}
    }
    into(layout.buildDirectory.dir("generated/phase51PolicyBaseline"))
}
kotlin.sourceSets.named("test"){kotlin.srcDir(preparePhase51PolicyBaseline.map{it.destinationDir})}
tasks.named("compileTestKotlin"){dependsOn(preparePhase51PolicyBaseline)}
tasks.test {
    systemProperty("tasksense.dataset", rootProject.file("tests/fixtures/recognition-v1.jsonl").absolutePath)
    systemProperty("tasksense.metrics", rootProject.file("docs/evidence/phase5-phase1-regression.json").absolutePath)
    systemProperty("tasksense.fusionRoot", rootProject.file("tests/fixtures/fusion").absolutePath)
    systemProperty("tasksense.fusionMetrics", rootProject.file("docs/evidence").absolutePath)
    systemProperty("tasksense.fusionAcceptance", providers.gradleProperty("tasksense.fusionAcceptance").orNull ?: "false")
    systemProperty("tasksense.projectRoot",rootProject.projectDir.absolutePath)
    systemProperty("tasksense.phase4Root",rootProject.file("tests/fixtures/phase4").absolutePath)
    systemProperty("tasksense.phase4Metrics",rootProject.file("docs/evidence").absolutePath)
    systemProperty("tasksense.phase4Baseline",rootProject.file("tests/baselines/phase4/recognition").absolutePath)
    systemProperty("tasksense.phase45Root",rootProject.file("tests/fixtures/phase45").absolutePath)
}
