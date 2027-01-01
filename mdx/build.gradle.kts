plugins { `java-library` }

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}
tasks.withType<JavaCompile>().configureEach { options.release.set(8) }

tasks.withType<Jar>().configureEach {
    from(listOf("LICENSE", "NOTICE", "ORIGIN.md")) { into("META-INF/automix-mdx") }
}

dependencies { testImplementation("junit:junit:4.13.2") }
