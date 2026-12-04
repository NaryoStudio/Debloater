plugins {
    id("com.android.application")
}

android {
    namespace = "com.naryo.debloater"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.naryo.debloater"
        minSdk = 26
        testInstrumentationRunner = "com.naryo.debloater.DebloaterE2ERunner"
        targetSdk = 36
        versionCode = 31
        versionName = "0.9.4"
    }

    buildFeatures {
        aidl = true
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

val compileLiveNoteChecks by tasks.registering(JavaCompile::class) {
    dependsOn("compileDebugKotlin")
    source(fileTree("src/check/java") { include("**/*.java") })
    classpath = files(tasks.named("compileDebugKotlin").map { it.outputs.files }) +
        configurations.getByName("debugRuntimeClasspath")
    destinationDirectory.set(layout.buildDirectory.dir("checks/live-note"))
    options.release.set(17)
}
tasks.register<JavaExec>("checkLiveNote") {
    dependsOn(compileLiveNoteChecks)
    mainClass.set("com.naryo.debloater.LiveNoteChecks")
    classpath = files(compileLiveNoteChecks.flatMap { it.destinationDirectory }) +
        compileLiveNoteChecks.get().classpath
}
