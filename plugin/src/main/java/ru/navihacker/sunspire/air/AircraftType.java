package ru.navihacker.sunspire.air;

import java.util.Locale;

/**
 * Built-in combat aircraft definitions, geometry offsets, ordnance, and flight profiles.
 */
public enum AircraftType {

    SU57(
            "su57",
            "Су-57 «Felon»",
            "СУ-57",
            "30мм 9А1-4071К",
            "НУР С-8КОМ",
            // pilot offset (local X, Y, Z) & nose/exhaust offsets
            0.0f, 1.90f, 4.65f,
            -0.86f, 1.36f, 5.20f,
            1.14f, -8.85f,
            3.35f, 0.78f,
            6.20, 6.20,
            // Flight performance
            1.65, 0.58, 0.48, 0.042, 3.8, 3.6,
            // HP, fuel, flares
            180.0, 1600.0, 0.55, 0.15, 12, 3.0,
            // Autocannon (air superiority high muzzle vel)
            300, 2, 5.6, 11.0, 1.5, 0.015,
            // Air-to-ground NUR rockets (light S-8 salvo pairs)
            16, 2, 0.80, 3.8, 0.014, 3.2f, 38.0, 36.0
    ),
    SU25(
            "su25",
            "Су-25 «Грач»",
            "СУ-25",
            "30мм ГШ-30-2",
            "НУР С-24Б (тяж.)",
            0.0f, 2.04f, 4.10f,
            0.12f, 0.82f, 6.25f,
            1.34f, -5.45f,
            3.60f, 1.20f,
            5.80, 5.60,
            1.18, 0.45, 0.38, 0.030, 2.8, 2.8,
            290.0, 1500.0, 0.45, 0.12, 16, 2.5,
            260, 2, 5.0, 8.5, 3.5, 0.022,
            // Heavy S-24B bunker/tank buster single rockets
            8, 1, 1.00, 3.2, 0.020, 6.2f, 85.0, 95.0
    ),
    F35A(
            "f35a",
            "F-35A Lightning II",
            "F-35A",
            "25мм GAU-22/A",
            "НУР APKWS / Hydra",
            0.0f, 1.96f, 4.35f,
            0.76f, 1.56f, 2.50f,
            1.25f, -7.60f,
            2.85f, 0.82f,
            5.60, 5.60,
            1.50, 0.54, 0.44, 0.038, 3.4, 3.3,
            210.0, 1700.0, 0.52, 0.14, 14, 2.8,
            320, 2, 5.8, 10.5, 2.2, 0.012,
            14, 2, 0.75, 4.1, 0.010, 4.2f, 50.0, 54.0
    ),
    A10C(
            "a10c",
            "A-10C Thunderbolt II",
            "A-10C",
            "30мм GAU-8/A BRRRT",
            "НУР Zuni / Hydra",
            0.0f, 2.08f, 4.45f,
            0.14f, 0.92f, 8.35f,
            2.36f, -4.95f,
            3.95f, 0.66f,
            5.90, 5.60,
            1.05, 0.40, 0.34, 0.028, 3.1, 2.9,
            320.0, 1850.0, 0.40, 0.10, 20, 2.2,
            // GAU-8 Avenger 20 RPS rapid fire & heavy armor penetration!
            600, 1, 5.2, 9.0, 5.5, 0.028,
            20, 2, 0.70, 3.5, 0.016, 4.8f, 56.0, 62.0
    );

    public final String id;
    public final String displayName;
    public final String shortName;
    public final String cannonName;
    public final String rocketName;

    public final float pilotX;
    public final float pilotY;
    public final float pilotZ;
    public final float gunX;
    public final float gunY;
    public final float gunZ;
    public final float exhaustY;
    public final float exhaustZ;
    public final float podX;
    public final float podY;
    public final double frontHookOffset;
    public final double rearHookOffset;

    public final double defaultMaxSpeed;
    public final double defaultTakeoffSpeed;
    public final double defaultMinCruiseSpeed;
    public final double defaultAccel;
    public final double defaultTurnRateDeg;
    public final double defaultPitchRateDeg;

    public final double defaultMaxHp;
    public final double defaultMaxFuel;
    public final double defaultFuelBurnPerBlock;
    public final double defaultFuelIdlePerSec;
    public final int defaultMaxFlares;
    public final double defaultFlareCooldownSec;

    public final int defaultMaxCannonAmmo;
    public final int defaultCannonCooldownTicks;
    public final double defaultCannonSpeed;
    public final double defaultCannonDamage;
    public final double defaultCannonTankDamage;
    public final double defaultCannonSpread;

    public final int defaultMaxRockets;
    public final int defaultRocketSalvoSize;
    public final double defaultRocketCooldownSec;
    public final double defaultRocketSpeed;
    public final double defaultRocketGravity;
    public final float defaultRocketExplosionPower;
    public final double defaultRocketDirectDamage;
    public final double defaultRocketTankBlastDamage;

    AircraftType(
            String id, String displayName, String shortName, String cannonName, String rocketName,
            float pilotX, float pilotY, float pilotZ,
            float gunX, float gunY, float gunZ,
            float exhaustY, float exhaustZ,
            float podX, float podY,
            double frontHookOffset, double rearHookOffset,
            double defaultMaxSpeed, double defaultTakeoffSpeed, double defaultMinCruiseSpeed,
            double defaultAccel, double defaultTurnRateDeg, double defaultPitchRateDeg,
            double defaultMaxHp, double defaultMaxFuel, double defaultFuelBurnPerBlock, double defaultFuelIdlePerSec,
            int defaultMaxFlares, double defaultFlareCooldownSec,
            int defaultMaxCannonAmmo, int defaultCannonCooldownTicks, double defaultCannonSpeed,
            double defaultCannonDamage, double defaultCannonTankDamage, double defaultCannonSpread,
            int defaultMaxRockets, int defaultRocketSalvoSize, double defaultRocketCooldownSec,
            double defaultRocketSpeed, double defaultRocketGravity, float defaultRocketExplosionPower,
            double defaultRocketDirectDamage, double defaultRocketTankBlastDamage
    ) {
        this.id = id;
        this.displayName = displayName;
        this.shortName = shortName;
        this.cannonName = cannonName;
        this.rocketName = rocketName;
        this.pilotX = pilotX;
        this.pilotY = pilotY;
        this.pilotZ = pilotZ;
        this.gunX = gunX;
        this.gunY = gunY;
        this.gunZ = gunZ;
        this.exhaustY = exhaustY;
        this.exhaustZ = exhaustZ;
        this.podX = podX;
        this.podY = podY;
        this.frontHookOffset = frontHookOffset;
        this.rearHookOffset = rearHookOffset;
        this.defaultMaxSpeed = defaultMaxSpeed;
        this.defaultTakeoffSpeed = defaultTakeoffSpeed;
        this.defaultMinCruiseSpeed = defaultMinCruiseSpeed;
        this.defaultAccel = defaultAccel;
        this.defaultTurnRateDeg = defaultTurnRateDeg;
        this.defaultPitchRateDeg = defaultPitchRateDeg;
        this.defaultMaxHp = defaultMaxHp;
        this.defaultMaxFuel = defaultMaxFuel;
        this.defaultFuelBurnPerBlock = defaultFuelBurnPerBlock;
        this.defaultFuelIdlePerSec = defaultFuelIdlePerSec;
        this.defaultMaxFlares = defaultMaxFlares;
        this.defaultFlareCooldownSec = defaultFlareCooldownSec;
        this.defaultMaxCannonAmmo = defaultMaxCannonAmmo;
        this.defaultCannonCooldownTicks = defaultCannonCooldownTicks;
        this.defaultCannonSpeed = defaultCannonSpeed;
        this.defaultCannonDamage = defaultCannonDamage;
        this.defaultCannonTankDamage = defaultCannonTankDamage;
        this.defaultCannonSpread = defaultCannonSpread;
        this.defaultMaxRockets = defaultMaxRockets;
        this.defaultRocketSalvoSize = defaultRocketSalvoSize;
        this.defaultRocketCooldownSec = defaultRocketCooldownSec;
        this.defaultRocketSpeed = defaultRocketSpeed;
        this.defaultRocketGravity = defaultRocketGravity;
        this.defaultRocketExplosionPower = defaultRocketExplosionPower;
        this.defaultRocketDirectDamage = defaultRocketDirectDamage;
        this.defaultRocketTankBlastDamage = defaultRocketTankBlastDamage;
    }

    public static AircraftType fromInput(String input) {
        if (input == null) return null;
        String k = input.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        return switch (k) {
            case "su57", "felon" -> SU57;
            case "su25", "frogfoot", "grach" -> SU25;
            case "f35", "f35a", "lightning", "lightning2", "lightningii" -> F35A;
            case "a10", "a10c", "warthog", "thunderbolt", "brrrt" -> A10C;
            default -> null;
        };
    }
}
