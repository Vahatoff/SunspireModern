package ru.navihacker.sunspire.tank;

import java.util.Locale;

/**
 * Built-in vehicle definitions, geometry offsets, and default combat/mobility profiles.
 */
public enum TankType {

    T90M(
            "t90m",
            "Т-90М «Прорыв»",
            "Т-90М",
            "125мм 2А46М-5",
            "902В «Туча»",
            VehicleRole.MBT,
            0.0f, 0.78f, 1.55f, 5.62, 0.0f,
            0.0f, 0.45f, 2.25f,
            0.55f, 1.85f, 0.25f,
            1.35f,
            Layouts.Z8,
            Layouts.Y8,
            220.0, 20, 6,
            1200.0, 0.75, 0.08,
            0.26, 0.11, 0.012, 1.65,
            2.2, 1.1, -5.0, 14.0, 5.5, 15.0,
            4.8, 0.040, 4.5f, 50.0, 75.0, 50.0,
            1.0, 1.0
    ),
    LEOPARD_2A6M(
            "leopard2a6m",
            "Leopard 2A6M CAN",
            "LEOPARD 2A6M",
            "120мм Rh-120 L/55",
            "76мм дым",
            VehicleRole.MBT,
            0.0f, 0.80f, 1.68f, 5.92, 0.0f,
            0.62f, 0.45f, 2.15f,
            0.55f, 1.88f, 0.25f,
            1.40f,
            Layouts.Z9,
            Layouts.Y9,
            235.0, 22, 8,
            1160.0, 0.85, 0.09,
            0.30, 0.18, 0.014, 1.85,
            2.7, 1.4, -9.0, 18.0, 5.2, 14.0,
            5.8, 0.030, 4.2f, 55.0, 82.0, 55.0,
            1.0, 1.0
    ),
    M1A1(
            "m1a1",
            "M1A1 Abrams",
            "M1A1 ABRAMS",
            "120мм M256",
            "M250 дым",
            VehicleRole.MBT,
            0.0f, 0.80f, 1.60f, 5.45, 0.0f,
            0.0f, 0.45f, 2.25f,
            0.58f, 1.86f, 0.22f,
            1.44f,
            Layouts.Z9,
            Layouts.Y9,
            215.0, 24, 6,
            1900.0, 1.65, 0.35,
            0.32, 0.20, 0.016, 2.00,
            2.9, 1.5, -10.0, 20.0, 4.8, 15.0,
            5.2, 0.035, 4.3f, 50.0, 72.0, 50.0,
            1.0, 1.0
    ),
    RAAM_SAGOL(
            "raamsagol",
            "Ra'am Sagol (Merkava)",
            "RA'AM SAGOL",
            "120мм MG251",
            "IS-10 дым",
            VehicleRole.MBT,
            -0.48f, 0.78f, 1.55f, 5.40, 0.0f,
            -0.52f, 0.46f, 1.95f,
            0.54f, 1.84f, 0.20f,
            1.38f,
            Layouts.Z8,
            Layouts.Y8,
            280.0, 20, 8,
            1400.0, 0.95, 0.10,
            0.23, 0.14, 0.010, 1.45,
            2.0, 1.1, -7.5, 20.0, 6.0, 14.0,
            4.6, 0.042, 5.4f, 62.0, 90.0, 62.0,
            1.0, 1.0
    ),
    GEPARD(
            "gepard",
            "Flakpanzer Gepard",
            "GEPARD",
            "2×35мм Oerlikon KDA",
            "76мм дым",
            VehicleRole.SPAAG,
            0.0f, 0.80f, 1.15f, 4.68, 1.28f,
            -0.62f, 0.45f, 2.15f,
            0.50f, 1.88f, 0.25f,
            1.40f,
            Layouts.Z9,
            Layouts.Y9,
            175.0, 400, 6,
            980.0, 0.80, 0.09,
            0.29, 0.15, 0.015, 1.95,
            5.5, 3.8, -5.0, 85.0, 0.15, 14.0,
            5.8, 0.008, 0.0f, 32.0, 2.0, 32.0,
            2.6, 1.50
    ),
    TUNGUSKA(
            "tunguska",
            "2К22 «Тунгуска»",
            "ТУНГУСКА",
            "2×30мм 2А38М",
            "902В «Туча»",
            VehicleRole.SPAAG,
            0.0f, 0.78f, 1.25f, 4.18, 0.92f,
            0.0f, 0.46f, 2.18f,
            0.55f, 1.92f, 0.25f,
            1.35f,
            Layouts.Z8,
            Layouts.Y8,
            180.0, 500, 6,
            1000.0, 0.82, 0.09,
            0.29, 0.15, 0.015, 1.90,
            5.8, 4.0, -9.0, 85.0, 0.10, 14.0,
            5.6, 0.008, 0.0f, 24.0, 1.6, 24.0,
            2.6, 1.50
    ),
    PALADIN(
            "paladin",
            "M109A6 Paladin",
            "M109 PALADIN",
            "155мм гаубица M284",
            "Дым M109",
            VehicleRole.SPG,
            -0.35f, 0.90f, 1.35f, 5.48, 0.0f,
            0.70f, 0.56f, 1.95f,
            0.55f, 1.98f, 0.20f,
            1.40f,
            Layouts.Z9,
            Layouts.Y9,
            135.0, 18, 4,
            1050.0, 0.90, 0.09,
            0.18, 0.09, 0.008, 1.20,
            1.6, 1.2, -3.0, 68.0, 15.0, 16.0,
            3.8, 0.055, 7.4f, 92.0, 44.0, 92.0,
            3.0, 1.65
    ),
    KOALITSIYA(
            "koalitsiya",
            "2С35 «Коалиция-СВ»",
            "КОАЛИЦИЯ-СВ",
            "152мм гаубица 2А88",
            "902В «Туча»",
            VehicleRole.SPG,
            -0.15f, 0.92f, 1.55f, 5.92, 0.0f,
            0.52f, 0.48f, 2.20f,
            0.52f, 2.02f, 0.20f,
            1.40f,
            Layouts.Z9,
            Layouts.Y9,
            150.0, 20, 6,
            1150.0, 0.85, 0.09,
            0.19, 0.10, 0.009, 1.25,
            1.8, 1.3, -3.0, 70.0, 15.0, 15.0,
            4.0, 0.052, 7.8f, 98.0, 48.0, 98.0,
            3.0, 1.65
    );

    public enum VehicleRole {
        MBT, SPAAG, SPG
    }

    private static final class Layouts {
        static final float[] Z8 = new float[]{2.65f, 1.92f, 1.15f, 0.38f, -0.39f, -1.16f, -1.92f, -2.60f};
        static final float[] Y8 = new float[]{0.72f, 0.42f, 0.42f, 0.42f, 0.42f, 0.42f, 0.42f, 0.72f};
        static final float[] Z9 = new float[]{2.80f, 2.04f, 1.36f, 0.68f, 0.00f, -0.68f, -1.36f, -2.04f, -2.75f};
        static final float[] Y9 = new float[]{0.72f, 0.42f, 0.42f, 0.42f, 0.42f, 0.42f, 0.42f, 0.42f, 0.72f};
    }

    public final String id;
    public final String displayName;
    public final String shortName;
    public final String cannonName;
    public final String smokeName;
    public final VehicleRole role;

    public final float turretRingZ;
    public final float gunPivotY;
    public final float gunPivotZ;
    public final double barrelLength;
    public final float twinBarrelOffsetX;
    public final float driverX;
    public final float driverY;
    public final float driverZ;
    public final float gunnerX;
    public final float gunnerY;
    public final float gunnerZ;
    public final float wheelX;
    public final float[] wheelZ;
    public final float[] wheelY;

    public final double defaultMaxHp;
    public final int defaultMaxAmmo;
    public final int defaultMaxSmokeAmmo;
    public final double defaultMaxFuel;
    public final double defaultFuelBurnPerBlock;
    public final double defaultFuelIdlePerSec;
    public final double defaultMaxForwardSpeed;
    public final double defaultMaxReverseSpeed;
    public final double defaultAcceleration;
    public final double defaultTurnSpeedDeg;
    public final double defaultTurretYawSpeedDeg;
    public final double defaultTurretPitchSpeedDeg;
    public final double defaultMinPitchDeg;
    public final double defaultMaxPitchDeg;
    public final double defaultReloadSeconds;
    public final double defaultSmokeCooldownSeconds;
    public final double defaultMuzzleVelocity;
    public final double defaultGravity;
    public final float defaultExplosionPower;
    public final double defaultDirectDamage;
    public final double defaultShellBlastDamage;
    public final double defaultAirDamage;
    public final double defaultBulletDamageMultiplier;
    public final double defaultShellDamageMultiplier;

    TankType(
            String id, String displayName, String shortName, String cannonName, String smokeName, VehicleRole role,
            float turretRingZ, float gunPivotY, float gunPivotZ, double barrelLength, float twinBarrelOffsetX,
            float driverX, float driverY, float driverZ,
            float gunnerX, float gunnerY, float gunnerZ,
            float wheelX, float[] wheelZ, float[] wheelY,
            double defaultMaxHp, int defaultMaxAmmo, int defaultMaxSmokeAmmo,
            double defaultMaxFuel, double defaultFuelBurnPerBlock, double defaultFuelIdlePerSec,
            double defaultMaxForwardSpeed, double defaultMaxReverseSpeed, double defaultAcceleration, double defaultTurnSpeedDeg,
            double defaultTurretYawSpeedDeg, double defaultTurretPitchSpeedDeg,
            double defaultMinPitchDeg, double defaultMaxPitchDeg,
            double defaultReloadSeconds, double defaultSmokeCooldownSeconds,
            double defaultMuzzleVelocity, double defaultGravity, float defaultExplosionPower,
            double defaultDirectDamage, double defaultShellBlastDamage, double defaultAirDamage,
            double defaultBulletDamageMultiplier, double defaultShellDamageMultiplier
    ) {
        this.id = id;
        this.displayName = displayName;
        this.shortName = shortName;
        this.cannonName = cannonName;
        this.smokeName = smokeName;
        this.role = role;
        this.turretRingZ = turretRingZ;
        this.gunPivotY = gunPivotY;
        this.gunPivotZ = gunPivotZ;
        this.barrelLength = barrelLength;
        this.twinBarrelOffsetX = twinBarrelOffsetX;
        this.driverX = driverX;
        this.driverY = driverY;
        this.driverZ = driverZ;
        this.gunnerX = gunnerX;
        this.gunnerY = gunnerY;
        this.gunnerZ = gunnerZ;
        this.wheelX = wheelX;
        this.wheelZ = wheelZ;
        this.wheelY = wheelY;
        this.defaultMaxHp = defaultMaxHp;
        this.defaultMaxAmmo = defaultMaxAmmo;
        this.defaultMaxSmokeAmmo = defaultMaxSmokeAmmo;
        this.defaultMaxFuel = defaultMaxFuel;
        this.defaultFuelBurnPerBlock = defaultFuelBurnPerBlock;
        this.defaultFuelIdlePerSec = defaultFuelIdlePerSec;
        this.defaultMaxForwardSpeed = defaultMaxForwardSpeed;
        this.defaultMaxReverseSpeed = defaultMaxReverseSpeed;
        this.defaultAcceleration = defaultAcceleration;
        this.defaultTurnSpeedDeg = defaultTurnSpeedDeg;
        this.defaultTurretYawSpeedDeg = defaultTurretYawSpeedDeg;
        this.defaultTurretPitchSpeedDeg = defaultTurretPitchSpeedDeg;
        this.defaultMinPitchDeg = defaultMinPitchDeg;
        this.defaultMaxPitchDeg = defaultMaxPitchDeg;
        this.defaultReloadSeconds = defaultReloadSeconds;
        this.defaultSmokeCooldownSeconds = defaultSmokeCooldownSeconds;
        this.defaultMuzzleVelocity = defaultMuzzleVelocity;
        this.defaultGravity = defaultGravity;
        this.defaultExplosionPower = defaultExplosionPower;
        this.defaultDirectDamage = defaultDirectDamage;
        this.defaultShellBlastDamage = defaultShellBlastDamage;
        this.defaultAirDamage = defaultAirDamage;
        this.defaultBulletDamageMultiplier = defaultBulletDamageMultiplier;
        this.defaultShellDamageMultiplier = defaultShellDamageMultiplier;
    }

    public static TankType fromInput(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "").replace("'", "").replace(" ", "");
        return switch (s) {
            case "t90m", "t90", "proryv" -> T90M;
            case "leopard2a6m", "leopard2a6mcan", "leopard", "leopard2", "leo", "2a6m" -> LEOPARD_2A6M;
            case "m1a1", "abrams", "m1", "m1a1abrams" -> M1A1;
            case "raamsagol", "raam", "sagol", "merkava", "merkava3", "merkavamk3" -> RAAM_SAGOL;
            case "gepard", "flakpanzer", "flakpanzergepard", "гепард" -> GEPARD;
            case "tunguska", "2k22", "2k22tunguska", "2s6", "тунгуска" -> TUNGUSKA;
            case "paladin", "m109", "m109a6", "m109paladin", "паладин" -> PALADIN;
            case "koalitsiya", "2s35", "koalitsiyasv", "2s35koalitsiyasv", "коалиция", "коалициясв" -> KOALITSIYA;
            default -> null;
        };
    }
}
