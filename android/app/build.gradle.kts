import groovy.json.JsonSlurper
import groovy.json.JsonOutput
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val projectManifest = rootProject.layout.projectDirectory.file("../desktop/package.json")
val projectVersion = (JsonSlurper().parseText(providers.fileContents(projectManifest).asText.get()) as Map<*, *>)
    .get("version") as? String ?: error("Missing project version in package.json")
val versionParts = projectVersion.substringBefore('-').substringBefore('+').split('.').map {
    it.toIntOrNull() ?: error("Expected a semantic version in package.json: $projectVersion")
}
require(versionParts.size == 3) { "Expected a semantic version in package.json: $projectVersion" }
val (major, minor, patch) = versionParts
require(major in 0..2099 && minor in 0..999 && patch in 0..999) {
    "Project version cannot be encoded as an Android version code: $projectVersion"
}
val sharedAccountConfig = rootProject.layout.projectDirectory.file("../desktop/src/shared/account-backend.json")
val accountConfig = JsonSlurper().parseText(providers.fileContents(sharedAccountConfig).asText.get()) as Map<*, *>
val accountUrl = accountConfig["url"] as? String ?: error("Missing shared account URL")
val accountPublicKey = accountConfig["publishableKey"] as? String ?: error("Missing shared account publishable key")
val stagingUrl = providers.gradleProperty("ondavi.supabaseUrl").orNull
val stagingPublicKey = providers.gradleProperty("ondavi.supabasePublishableKey").orNull
require((stagingUrl == null) == (stagingPublicKey == null)) {
    "Set both the test Supabase URL and its publishable key"
}

android {
    namespace = "space.ondavi.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "space.ondavi.android"
        minSdk = 26
        targetSdk = 36
        versionCode = major * 1_000_000 + minor * 1_000 + patch + 1
        versionName = projectVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "ACCOUNT_URL", JsonOutput.toJson(accountUrl))
        buildConfigField("String", "ACCOUNT_PUBLIC_KEY", JsonOutput.toJson(accountPublicKey))
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            if (stagingUrl != null && stagingPublicKey != null) {
                buildConfigField("String", "ACCOUNT_URL", JsonOutput.toJson(stagingUrl))
                buildConfigField("String", "ACCOUNT_PUBLIC_KEY", JsonOutput.toJson(stagingPublicKey))
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["androidTest"].assets.directories.add(rootProject.file("../desktop/tests/fixtures/account-wire").absolutePath)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

abstract class GenerateAndroidReleaseNotes @Inject constructor(
    private val execOperations: ExecOperations
) : DefaultTask() {
    @get:Internal
    abstract val repository: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        execOperations.exec {
            workingDir(repository.get().asFile)
            commandLine("node", "scripts/build-android-changelog.mjs", outputDirectory.get().asFile.absolutePath)
        }
    }
}

val generateAndroidReleaseNotes = tasks.register<GenerateAndroidReleaseNotes>("generateAndroidReleaseNotes") {
    repository.set(rootProject.layout.projectDirectory.dir(".."))
    outputs.upToDateWhen { false }
}

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(
        generateAndroidReleaseNotes, GenerateAndroidReleaseNotes::outputDirectory
    )
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.room.runtime)
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.functions)
    implementation(libs.supabase.realtime)
    implementation(libs.ktor.okhttp)
    implementation(libs.work.runtime)
    ksp(libs.room.compiler)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
    coreLibraryDesugaring(libs.desugar.nio)
    debugImplementation(libs.newpipe)
    debugImplementation(libs.okhttp)
}
