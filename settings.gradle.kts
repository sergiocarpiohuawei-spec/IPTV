pluginManagement {
    repositories { maven("https://maven.google.com"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { maven("https://maven.google.com"); mavenCentral() }
}
rootProject.name = "CarpioTV"
include(":app")
