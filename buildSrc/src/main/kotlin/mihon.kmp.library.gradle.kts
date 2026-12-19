// ANZ -->
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import mihon.buildlogic.AndroidConfig
import mihon.buildlogic.configureTest
import mihon.buildlogic.libs
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("com.android.kotlin.multiplatform.library")
    kotlin("multiplatform")

    id("mihon.code.lint")
}

extensions.configure<KotlinMultiplatformExtension>("kotlin") {
    targets.withType<KotlinMultiplatformAndroidLibraryTarget>().configureEach {
        minSdk = AndroidConfig.MIN_SDK
        compileSdk {
            version = release(AndroidConfig.COMPILE_SDK) {
                minorApiLevel = AndroidConfig.COMPILE_SDK_MINOR
            }
        }
        enableCoreLibraryDesugaring = true
        androidResources.enable = true
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(AndroidConfig.JvmTarget)
        freeCompilerArgs.addAll(
            "-Xcontext-parameters",
            "-opt-in=kotlin.RequiresOptIn",
        )
    }
}

configureTest()

dependencies {
    "coreLibraryDesugaring"(libs.desugar)
}
// ANZ <--
