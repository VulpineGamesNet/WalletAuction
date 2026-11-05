plugins {
	`java-library`
	id("com.gtnewhorizons.retrofuturagradle") version "1.4.9"
}

val modId = property("mod_id") as String
val modVersion = property("mod_version") as String
val mcVersion = property("mc_version") as String

group = "net.vulpinegames"
version = "$modVersion-forge+$mcVersion"
base.archivesName.set(modId)

java {
	toolchain {
		languageVersion.set(JavaLanguageVersion.of(8))
	}
	withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
	options.encoding = "UTF-8"
}

minecraft {
	mcVersion.set("1.12.2")
	username.set("Developer")
}

repositories {
	mavenCentral()
}

// Compile against the deobfuscated (-dev) jar of the sibling Wallet 1.12.2
// build. WALLET_PROJECT_DIR overrides the default ../Wallet checkout.
dependencies {
	val walletDir = providers.environmentVariable("WALLET_PROJECT_DIR").orElse("${rootDir}/../../../Wallet").get()
	val walletJar = fileTree("$walletDir/legacy/1.12.2-forge/build/libs") {
		include("wallet-*-forge+1.12.2-dev.jar")
	}.files.maxByOrNull { it.name } ?: error("Build the Wallet 1.12.2 jar first (legacy/1.12.2-forge in the Wallet repo)")
	compileOnly(files(walletJar))
}

tasks.processResources {
	inputs.property("version", modVersion)
	inputs.property("mcversion", mcVersion)
	filesMatching("mcmod.info") {
		expand("version" to modVersion, "mcversion" to mcVersion)
	}
}

tasks.jar {
	archiveClassifier.set("dev")
}
