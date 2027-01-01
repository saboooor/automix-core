plugins {
    `java-library`
}

group = "ca.saboor"
version = "1.1.0-dev.1"

subprojects {
    group = rootProject.group
    version = rootProject.version
    repositories { mavenCentral() }
    tasks.withType<Jar>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}
tasks.withType<JavaCompile>().configureEach { options.release.set(8) }

tasks.withType<Jar>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from("LICENSE") {
        into("META-INF")
        rename { "LICENSE-automix-core.txt" }
    }
}

repositories { mavenCentral() }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
