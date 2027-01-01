plugins { java }

val included by configurations.creating { isTransitive = false }
val ort = "com.microsoft.onnxruntime:onnxruntime:1.32.0"

dependencies {
    included(project(":"))
    included(project(":automix-mdx"))
    implementation(project(":"))
    implementation(project(":automix-mdx"))
    compileOnly(ort)
    testImplementation("junit:junit:4.13.2")
    testImplementation(ort)
}

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }
tasks.jar {
    archiveBaseName.set("automix-stem-worker")
    manifest {
        attributes["Main-Class"] = "app.voidhack.extension.applemusic.sing.StemWorker"
        attributes["Class-Path"] = "onnxruntime.jar"
    }
    from(included.elements.map { jars -> jars.map { zipTree(it.asFile) } }) {
        exclude("META-INF/MANIFEST.MF")
    }
    from("NOTICE-UVR-MDX-NET.txt") { into("META-INF") }
}
tasks.named<Jar>("sourcesJar") {
    archiveBaseName.set("automix-stem-worker")
    from(listOf("NOTICE-UVR-MDX-NET.txt", "../mdx/LICENSE", "../mdx/NOTICE")) { into("META-INF") }
}
tasks.test {
    environment("AUTOMIX_MODEL", providers.environmentVariable("AUTOMIX_MODEL").orElse("").get())
}
