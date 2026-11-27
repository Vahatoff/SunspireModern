# SunspireModern (Paper 26.3+ / Purpur)

Realistic modern armored vehicles (MBTs, SPAAGs, SPGs) and combat jets for Paper/Purpur Minecraft servers, powered by a custom **Rust JNI physics engine** (`rust-physics`).

## Repository Structure

- [`plugin/`](plugin/) — Java 25 Paper plugin (`ru.navihacker.sunspire`) with vehicle controllers, turret/gun aiming, ballistics, GUI hangar menus, towing, fuel/ammo mechanics, and optional integrations (`SunspireAPI`, `MythicMobs`, `ModelEngine`, `ItemsAdder`, `Nexo`).
- [`rust-physics/`](rust-physics/) — Rust `cdylib` (`sunspire_physics` → `libsunspire_physics.so`) implementing 15-point rigid-body terrain/cliff-edge tank physics and 6-DOF combat aircraft flight physics via JNI.
- [`resourcepack/`](resourcepack/) — Minecraft resource pack (`pack.mcmeta` + custom item/model/texture assets) packaged automatically into `sunspire_modern_resourcepack.zip` inside the plugin JAR during Gradle build.
- [`models/`](models/) & [`scripts/`](scripts/) — Blockbench `.bbmodel` files and Python asset generation scripts.
- [`.github/workflows/build.yml`](.github/workflows/build.yml) — Automated GitHub Actions workflow compiling `libsunspire_physics.so` directly from `rust-physics/` and packaging `SunspireModern-*.jar` reproducibly from source.

## Building from Source

Prerequisites: **JDK 25**, **Rust / Cargo** (stable).

```bash
cd plugin
./gradlew clean build
```

Gradle automatically:
1. Compiles `../rust-physics` with `cargo build --release` (`buildRustPhysics`).
2. Embeds `natives/linux-x86_64/libsunspire_physics.so` into the JAR resources.
3. Packages `../resourcepack` into `sunspire_modern_resourcepack.zip` inside the JAR resources.
4. Resolves optional `SunspireAPI` from Modrinth Maven (`https://api.modrinth.com/maven`) and builds `plugin/build/libs/SunspireModern-*.jar`.

## License

All Rights Reserved (`LicenseRef-All-Rights-Reserved`).
Shared for verification with Modrinth Content Moderation (`@ModrinthModeration`).
