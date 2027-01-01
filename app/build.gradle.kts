import com.android.build.api.variant.BuildConfigField
import java.util.Properties
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.WriteProperties
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import com.android.build.gradle.internal.tasks.OptimizeResourcesTask
import java.nio.file.Files
import java.nio.file.StandardCopyOption

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

abstract class GeneratePreferenceArtifacts : Exec() {
    @get:OutputDirectory
    abstract val resourcesOutputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val catalogOutputDirectory: DirectoryProperty
}

abstract class WriteBuildProvenance : WriteProperties() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

kotlin {
    compilerOptions {
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_5)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_5)
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_27)
    }
}

val officialRelease = (project.findProperty("officialRelease")?.toString()?.toBoolean() ?: false)

val keystorePropertiesPath =
    providers.gradleProperty("customiuizerA14KeystoreProperties").orNull
        ?: providers.environmentVariable("CUSTOMIUIZER_A14_KEYSTORE_PROPERTIES").orNull

val keystorePropertiesFile = keystorePropertiesPath?.let(::file)

val keystoreProperties = Properties()
if (officialRelease) {
    if (keystorePropertiesFile == null || !keystorePropertiesFile.isFile) {
        throw GradleException(
            "officialRelease=true but customiuizerA14KeystoreProperties property or CUSTOMIUIZER_A14_KEYSTORE_PROPERTIES env var must point to an existing keystore.properties file"
        )
    }
    keystorePropertiesFile.inputStream().use(keystoreProperties::load)
    val required = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    val missing = required.filter { keystoreProperties.getProperty(it).isNullOrEmpty() }
    if (missing.isNotEmpty()) {
        throw GradleException("officialRelease=true but keystore.properties is missing: ${missing.joinToString(", ")}")
    }
    val storeFileProp = keystoreProperties.getProperty("storeFile")!!
    val storeFile = file(storeFileProp)
    if (!storeFile.isFile) {
        throw GradleException("officialRelease=true but keystore file does not exist: $storeFile")
    }
}

val lastVersion = 711
val lastVersionName = "r2701.1"

val releaseSourceCommit = providers.exec {
    workingDir(rootDir)
    commandLine("git", "rev-parse", "HEAD")
}.standardOutput.asText.map { value ->
    value.trim().also { require(it.matches(Regex("^[0-9a-f]{40}$"))) { "Release source commit must be a full SHA" } }
}

val explicitRevision = providers.gradleProperty("buildRevision")
    .orElse(providers.environmentVariable("CUSTOMIUIZER_BUILD_REVISION"))
    .filter { it.isNotBlank() }
require(explicitRevision.isPresent || !providers.gradleProperty("requireBuildRevision").orNull.toBoolean()) {
    "buildRevision must be provided via -PbuildRevision=... or CUSTOMIUIZER_BUILD_REVISION"
}
val buildRevision = explicitRevision.map { revision ->
    require(revision.matches(Regex("^[0-9a-fA-F]{8}$"))) { "buildRevision must be an 8-character hex SHA" }
    revision.lowercase()
}.orElse(releaseSourceCommit.map { it.take(8) })

val releasePolicy = JsonSlurper().parseText(providers.fileContents(
    rootProject.layout.projectDirectory.file("tools/release-policy.json")
).asText.get()) as Map<*, *>
val communityUrl = releasePolicy["community_url"] as String
val supportedLocales = setOf(
    "ru-rRU",
    "zh-rCN",
    "zh-rTW",
    "ja-rJP",
    "vi-rVN",
    "cs-rCZ",
    "pt-rBR",
    "tr-rTR",
    "es-rES",
    "ar",
)

val preferenceSourceDir = layout.projectDirectory.dir("settings")
val preferenceArtifactGenerator = rootProject.layout.projectDirectory.file("tools/generate_preference_artifacts.py")
val generatedPreferenceResourcesDir = layout.buildDirectory.dir("generated/res/preference-artifacts/main")
val generatedPreferenceCatalogDir = layout.buildDirectory.dir("generated/source/preference-catalog/main")
// FeatureSpec preferenceKey declarations live here. A full-tree parity test prevents
// an out-of-package declaration from silently disappearing from the catalog.
val preferenceFeatureDir = layout.projectDirectory.dir("src/main/java/tv/withaibuild/customiuizer/mods/utils/feature")
val preferenceFeatureSources = fileTree(preferenceFeatureDir) { include("**/*.kt") }

val generatePreferenceArtifacts = tasks.register<GeneratePreferenceArtifacts>("generatePreferenceArtifacts") {
    description = "Generates lazy preference pages, search index, and current preference catalog"
    group = "build"
    workingDir(rootDir)
    inputs.files(preferenceArtifactGenerator, rootProject.file(".python-version"),
        rootProject.file("tools/settings_schema.py"), rootProject.file("tools/compose_preferences.py"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(preferenceSourceDir).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(preferenceFeatureSources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.cacheIf("Deterministic settings resources and Kotlin sources") { true }
    resourcesOutputDirectory.set(generatedPreferenceResourcesDir)
    catalogOutputDirectory.set(generatedPreferenceCatalogDir)
    commandLine(
        providers.environmentVariable("PYTHON").orElse("python").get(),
        preferenceArtifactGenerator.asFile.relativeToOrSelf(rootDir).invariantSeparatorsPath,
        "--source-dir",
        preferenceSourceDir.asFile.relativeToOrSelf(rootDir).invariantSeparatorsPath,
        "--output-dir",
        resourcesOutputDirectory.get().asFile.relativeToOrSelf(rootDir).invariantSeparatorsPath,
        "--catalog-output",
        catalogOutputDirectory.get().asFile.relativeToOrSelf(rootDir).invariantSeparatorsPath,
        "--java-dir",
        preferenceFeatureDir.asFile.relativeToOrSelf(rootDir).invariantSeparatorsPath,
    )
}

android {
    namespace = "tv.withaibuild.customiuizer"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    // Keep CI's SDK package pin aligned with the tool actually used by AGP.
    buildToolsVersion = "37.0.0"

    signingConfigs {
        if (officialRelease) {
            create("v2") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV1Signing = false
                enableV2Signing = true
            }
        }
    }

    defaultConfig {
        applicationId = "tv.withaibuild.customiuizer.r14"
        minSdk = 34
        //noinspection OldTargetApi,ExpiredTargetSdkVersion
        targetSdk = 34
        versionCode = lastVersion
        versionName = lastVersionName
        buildConfigField("String", "COMMUNITY_URL", JsonOutput.toJson(communityUrl))
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    val officialSigning = if (officialRelease) signingConfigs.getByName("v2") else null
    buildTypes {
        val develop = create("develop") { isCrunchPngs = true }
        val release = getByName("release")
        release.vcsInfo.include = false // The exact commit is embedded in the release provenance.
        for (optimized in listOf(develop, release)) {
            optimized.optimization.enable = true
            optimized.signingConfig = officialSigning
        }
        debug {
            versionNameSuffix = "-debug"
        }
    }

    packaging {
        resources {
            merges += "META-INF/xposed/*"
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/androidx.*.version",
                "**.kotlin_builtins",
                "**.kotlin_metadata",
                // JVM coroutine-agent replacement bytecode cannot run in an ART APK.
                "DebugProbesKt.bin",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_27
        targetCompatibility = JavaVersion.VERSION_27
    }
    java {
        toolchain {
            languageVersion = JavaLanguageVersion.of(27)
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    androidResources {
        // These Open With samples need seekable asset FDs. Match only their names,
        // leaving licenses and other text/ZIP entries compressed.
        noCompress += listOf("test3.txt", "test4.zip")
    }
    lint {
        // Generated settings pages own real resource references and must participate
        // in analysis; skipping them misclassifies live titles and arrays as unused.
        checkGeneratedSources = true
        // Direct framework calls are intentional; KTX substitutions are a style preference.
        disable += "UseKtx"
        // Supported translations intentionally fall back to the base strings when incomplete.
        warning += "MissingTranslation"
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
            all {
                it.jvmArgs(
                    // Catch tests that rely on rewriting immutable host or module state.
                    "--illegal-final-field-mutation=deny",
                    // Robolectric's Conscrypt provider loads JNI under JDK 27.
                    "--enable-native-access=ALL-UNNAMED",
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED",
                    "--add-opens=java.base/java.security=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                    "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                )
            }
        }
    }
    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        includeInApk = false
        // Disables dependency metadata when building Android App Bundles.
        includeInBundle = false
    }
}

val buildProvenanceDir = layout.buildDirectory.dir("generated/assets/build-provenance")

// Each variant owns its provenance directory; registration and fields have one owner.
fun registerBuildProvenance(variant: String) = tasks.register<WriteBuildProvenance>(
    "write${variant.replaceFirstChar { it.uppercaseChar() }}BuildProvenance"
) {
    description = "Writes build-provenance.properties for the $variant variant"
    group = "build"
    outputDirectory.set(buildProvenanceDir.map { it.dir(variant) })
    destinationFile.set(outputDirectory.file("build-provenance.properties"))
    properties(
        mapOf(
            "revision" to buildRevision,
            "versionName" to lastVersionName,
            "versionCode" to lastVersion.toString(),
            "buildType" to variant,
        ) + if (variant == "release") mapOf("sourceCommit" to releaseSourceCommit) else emptyMap()
    )
}

val writeDebugBuildProvenance = registerBuildProvenance("debug")
val writeDevelopBuildProvenance = registerBuildProvenance("develop")
val writeReleaseBuildProvenance = registerBuildProvenance("release")

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.buildConfigFields!!.put("BUILD_REVISION", buildRevision.map { BuildConfigField("String", "\"$it\"", null) })
        // AGP wires every consuming task (including lint and compilation) to the
        // generators through their declared outputs, without task-name matching.
        variant.sources.res!!.addGeneratedSourceDirectory(
            generatePreferenceArtifacts, GeneratePreferenceArtifacts::resourcesOutputDirectory
        )
        variant.sources.kotlin!!.addGeneratedSourceDirectory(
            generatePreferenceArtifacts, GeneratePreferenceArtifacts::catalogOutputDirectory
        )
        val writeProvenance = when (variant.name) {
            "debug" -> writeDebugBuildProvenance
            "develop" -> writeDevelopBuildProvenance
            "release" -> writeReleaseBuildProvenance
            else -> error("Build provenance is not configured for ${variant.name}")
        }
        variant.sources.assets!!.addGeneratedSourceDirectory(
            writeProvenance, WriteBuildProvenance::outputDirectory
        )
        // Standalone lint does not inherit generated-assets task dependencies.
        variant.lifecycleTasks.registerPreBuild(writeProvenance)
        variant.androidResources.localeFilters.addAll(supportedLocales)
        variant.outputs.forEach { output ->
            val prefix = "CustoMIUIzer-A14-$lastVersionName"
            val unsigned = if (officialRelease) "" else "-unsigned"
            when (variant.name) {
                "debug" -> output.outputFileName.set("$prefix-debug.apk")
                "develop" -> output.outputFileName.set(buildRevision.map { "$prefix-${it.take(6)}-develop$unsigned.apk" })
                "release" -> output.outputFileName.set("$prefix$unsigned.apk")
            }
        }
    }
}

// R8's proto-to-binary conversion rebuilds the table and drops link-time compact
// encoding. Apply it to the existing optimized resource output, before APK signing.
// This uses the pinned AGP task and its own AAPT2 binary; check it when upgrading AGP.
tasks.withType<OptimizeResourcesTask>().configureEach {
    inputs.property("compactResourceEntries", true)
    doLast {
        val resourceTask = this as OptimizeResourcesTask
        val outputDir = resourceTask.optimizedProcessedRes.get().asFile
        val executableName = if (System.getProperty("os.name").startsWith("Windows")) "aapt2.exe" else "aapt2"
        val executable = resourceTask.aapt2.binaryDirectory.singleFile.resolve(executableName)
        check(executable.isFile) { "AGP AAPT2 binary not found" }
        var compacted = 0
        outputDir.walkTopDown().filter { it.isFile && (it.extension == "ap_" || it.extension == "apk") }.forEach { input ->
            val temporary = input.resolveSibling("${input.name}.compact")
            try {
                val exit = ProcessBuilder(executable.absolutePath, "optimize", "--enable-compact-entries",
                    "-o", temporary.absolutePath, input.absolutePath).inheritIO().start().waitFor()
                check(exit == 0) { "Compact resource encoding failed for ${input.name}: $exit" }
                Files.move(temporary.toPath(), input.toPath(), StandardCopyOption.REPLACE_EXISTING)
                compacted++
            } finally {
                Files.deleteIfExists(temporary.toPath())
            }
        }
        check(compacted > 0) { "AGP optimized resource package not found" }
    }
}

dependencies {
    compileOnly(files("lib/framework.jar"))
    compileOnly(libs.libxposed.api)
    testImplementation(libs.libxposed.api)

    implementation(libs.libxposed.service)
    implementation(libs.commons.lang3)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.palette)
    implementation(libs.androidx.appcompat)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    testImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.test.manifest)
    constraints {
        // AGP's isolated lint tool does not inherit the root buildscript constraints.
        // Apply lint's constraints to its host configuration only.
        listOf("asm", "asm-tree", "asm-commons", "asm-analysis", "asm-util").forEach { module ->
            add("androidLintTool", "org.ow2.asm:$module:${libs.versions.lint.asm.get()}") {
                because("Lint must read JVM 27 classes instead of silently skipping them with ASM 9.9")
            }
        }
        listOf(libs.host.guava, libs.commons.lang3, libs.host.bcprov, libs.host.bcpkix,
            libs.host.bcutil, libs.host.httpclient).forEach {
            add("androidLintTool", it) {
                because("Use the patched versions already validated by the host build tools")
            }
        }
        listOf(libs.host.guava, libs.host.bcprov).forEach {
            testImplementation(it) {
                because("Use the patched versions of Robolectric's host-only dependencies")
            }
        }
        implementation(libs.androidx.fragment.ktx) {
            because("Keep the transitive Fragment KTX companion aligned with Fragment")
        }
    }
    implementation(libs.dexkit)
    implementation(platform(libs.kotlin.bom))
    implementation(libs.kotlin.stdlib)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlinx.coroutines.test)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.dynamicanimation)
}
