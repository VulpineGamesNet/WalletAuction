// Standalone build for the Minecraft 1.12.2 Forge port; not part of the
// stonecutter tree at the repository root. See README.md here.
pluginManagement {
	repositories {
		maven("https://nexus.gtnewhorizons.com/repository/public/") { name = "GTNH" }
		maven("https://maven.minecraftforge.net/") { name = "Forge" }
		gradlePluginPortal()
		mavenCentral()
	}
}

plugins {
	id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

rootProject.name = "walletauction-forge-1.12.2"
