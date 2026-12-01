pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
    // Lint resolves its own classpath independently of the Android build plugin.
    components {
        withModule("com.android.tools.lint:lint-gradle") {
            allVariants {
                withDependencyConstraints {
                    add("com.google.guava:guava:33.8.0-jre")
                    add("org.apache.commons:commons-compress:1.28.0")
                    add("org.apache.httpcomponents:httpclient:4.5.14")
                    add("org.bouncycastle:bcpkix-jdk18on:1.87")
                }
            }
        }
    }
}
rootProject.name = "Perilog"
include(":app")
if (providers.gradleProperty("performance").isPresent) include(":macrobenchmark")
// Standalone launcher host for minified APK/process-death regressions; never shipped.
if (providers.gradleProperty("widgetHost").isPresent) include(":widget-test-host")
