plugins {
    java
}

group = "ru.navihacker"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenLocal()
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://api.modrinth.com/maven")
    maven("https://mvn.lumine.io/repository/maven-public/")
    maven("https://repo.nexomc.com/releases/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.249-stable")
    compileOnly("maven.modrinth:sunspire-api:1.0.0")
    compileOnly("io.lumine:Mythic-Dist:5.14.0")
    compileOnly("com.ticxo.modelengine:ModelEngine:R4.2.0")
    compileOnly("com.nexomc:nexo:1.30.2")
}

val rustPhysicsDir = layout.projectDirectory.dir("../rust-physics")
val generatedNativesDir = layout.buildDirectory.dir("generated-natives")
val generatedPackDir = layout.buildDirectory.dir("generated-pack")

val buildRustPhysics by tasks.registering(Exec::class) {
    onlyIf { rustPhysicsDir.asFile.exists() }
    workingDir = rustPhysicsDir.asFile
    commandLine("cargo", "build", "--release")
    inputs.dir(rustPhysicsDir.dir("src"))
    inputs.file(rustPhysicsDir.file("Cargo.toml"))
    inputs.file(rustPhysicsDir.file("Cargo.lock"))
    outputs.file(rustPhysicsDir.file("target/release/libsunspire_physics.so"))
}

val copyRustPhysics by tasks.registering(Copy::class) {
    dependsOn(buildRustPhysics)
    onlyIf { rustPhysicsDir.file("target/release/libsunspire_physics.so").asFile.exists() }
    from(rustPhysicsDir.file("target/release/libsunspire_physics.so"))
    into(generatedNativesDir.map { it.dir("natives/linux-x86_64") })
}

val packageResourcepack by tasks.registering(Zip::class) {
    val packSrc = layout.projectDirectory.dir("../resourcepack")
    onlyIf { packSrc.asFile.exists() }
    from(packSrc)
    archiveFileName.set("sunspire_modern_resourcepack.zip")
    destinationDirectory.set(generatedPackDir)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.processResources {
    dependsOn(copyRustPhysics, packageResourcepack)
    from(generatedNativesDir)
    from(packageResourcepack.flatMap { it.archiveFile })
}

tasks.jar {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}
