// A Dokka plugin that writes the kit's API as JSON instead of HTML, for tools/kit_api.
plugins {
	kotlin("jvm")
}

dependencies {
	compileOnly("org.jetbrains.dokka:dokka-core:2.3.1")
	compileOnly("org.jetbrains.dokka:dokka-base:2.3.1")
	implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
}
