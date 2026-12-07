package hrln.interactive.sidekit.gradle

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

/** Shared Android library setup for every publishable Sidekit module. */
class SidekitLibraryConventionPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply("com.android.library")
        project.pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

        // Opt-in Compose compiler reports (`-PsidekitComposeReports=true`): skippability per
        // composable and the classes the compiler cannot prove stable. Off by default so normal
        // builds pay neither the extra pass nor the files.
        if (project.providers.gradleProperty("sidekitComposeReports").isPresent) {
            project.extensions.configure<ComposeCompilerGradlePluginExtension> {
                reportsDestination.set(project.layout.buildDirectory.dir("compose_reports"))
                metricsDestination.set(project.layout.buildDirectory.dir("compose_metrics"))
            }
        }

        project.extensions.configure<LibraryExtension> {
            compileSdk {
                version = release(37)
            }

            defaultConfig {
                minSdk = 28
            }

            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_11
                targetCompatibility = JavaVersion.VERSION_11
            }

            buildFeatures {
                compose = true
            }

            // Published AARs share the Sidekit resource namespace, so consumers cannot collide
            // with their own resources.
            resourcePrefix = "sk_"

            testOptions {
                unitTests {
                    isIncludeAndroidResources = true
                }
            }
        }
    }
}
