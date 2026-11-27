package ru.navihacker.sunspire.tank;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumMap;
import java.util.Map;

public final class TankConfig {

    public static final class TankProfile {
        public final TankType type;
        public final double maxHp;
        public final int maxAmmo;
        public final int startingAmmo;
        public final int maxSmokeAmmo;
        public final int startingSmokeAmmo;
        public final double maxFuel;
        public final double startingFuel;
        public final double fuelBurnPerBlock;
        public final double fuelIdlePerTick;

        public final double maxForwardSpeed;
        public final double maxReverseSpeed;
        public final double acceleration;
        public final double turnSpeedRad;

        public final double turretYawSpeedRad;
        public final double turretPitchSpeedRad;
        public final double minGunPitchRad;
        public final double maxGunPitchRad;
        public final int reloadTicks;
        public final int smokeCooldownTicks;

        public final double muzzleVelocity;
        public final double gravity;
        public final float explosionPower;
        public final double directDamage;
        public final double shellBlastDamage;
        public final double airDamage;
        public final double bulletDamageMultiplier;
        public final double shellDamageMultiplier;

        public TankProfile(TankType type, FileConfiguration cfg, int globalStartAmmo, int globalStartSmoke, double startFuelPct) {
            this.type = type;
            String p = "tanks." + type.id + ".";

            this.maxHp = cfg.getDouble(p + "max-hp", type.defaultMaxHp);
            this.maxAmmo = Math.max(1, cfg.getInt(p + "max-ammo", type.defaultMaxAmmo));
            this.startingAmmo = Math.max(0, Math.min(this.maxAmmo, globalStartAmmo));
            this.maxSmokeAmmo = Math.max(1, cfg.getInt(p + "max-smoke-ammo", type.defaultMaxSmokeAmmo));
            this.startingSmokeAmmo = Math.max(0, Math.min(this.maxSmokeAmmo, globalStartSmoke));
            this.maxFuel = Math.max(10.0, cfg.getDouble(p + "max-fuel", type.defaultMaxFuel));
            this.startingFuel = Math.max(0.0, Math.min(this.maxFuel, this.maxFuel * (startFuelPct / 100.0)));
            this.fuelBurnPerBlock = Math.max(0.0, cfg.getDouble(p + "fuel-burn-per-block", type.defaultFuelBurnPerBlock));
            this.fuelIdlePerTick = Math.max(0.0, cfg.getDouble(p + "fuel-idle-per-sec", type.defaultFuelIdlePerSec) / 20.0);

            this.maxForwardSpeed = cfg.getDouble(p + "max-forward-speed", type.defaultMaxForwardSpeed);
            this.maxReverseSpeed = cfg.getDouble(p + "max-reverse-speed", type.defaultMaxReverseSpeed);
            this.acceleration = cfg.getDouble(p + "acceleration", type.defaultAcceleration);
            this.turnSpeedRad = Math.toRadians(cfg.getDouble(p + "turn-speed-deg", type.defaultTurnSpeedDeg));

            this.turretYawSpeedRad = Math.toRadians(cfg.getDouble(p + "turret-yaw-speed-deg", type.defaultTurretYawSpeedDeg));
            this.turretPitchSpeedRad = Math.toRadians(cfg.getDouble(p + "turret-pitch-speed-deg", type.defaultTurretPitchSpeedDeg));
            this.minGunPitchRad = Math.toRadians(cfg.getDouble(p + "min-pitch-deg", type.defaultMinPitchDeg));
            this.maxGunPitchRad = Math.toRadians(cfg.getDouble(p + "max-pitch-deg", type.defaultMaxPitchDeg));
            this.reloadTicks = Math.max(1, (int) Math.round(cfg.getDouble(p + "reload-seconds", type.defaultReloadSeconds) * 20.0));
            this.smokeCooldownTicks = (int) Math.round(cfg.getDouble(p + "smoke-cooldown-seconds", type.defaultSmokeCooldownSeconds) * 20.0);

            this.muzzleVelocity = cfg.getDouble(p + "muzzle-velocity", type.defaultMuzzleVelocity);
            this.gravity = cfg.getDouble(p + "gravity", type.defaultGravity);
            this.explosionPower = (float) cfg.getDouble(p + "explosion-power", type.defaultExplosionPower);
            this.directDamage = cfg.getDouble(p + "direct-damage", type.defaultDirectDamage);
            this.shellBlastDamage = cfg.getDouble(p + "shell-blast-damage", type.defaultShellBlastDamage);
            this.airDamage = cfg.getDouble(p + "air-damage", type.defaultAirDamage);
            this.bulletDamageMultiplier = Math.max(0.1, cfg.getDouble(p + "bullet-damage-multiplier", type.defaultBulletDamageMultiplier));
            this.shellDamageMultiplier = Math.max(0.1, cfg.getDouble(p + "shell-damage-multiplier", type.defaultShellDamageMultiplier));
        }
    }

    public final boolean breakFragileBlocks;
    public final double ramDamage;
    public final boolean explosionBreakBlocks;
    public final double explosionDamageScale;
    public final double fuelPerCanister;
    public final double towMaxAttachDistance;
    public final double towBreakDistance;
    public final double projectileDamageScale;
    public final double meleeDamageScale;

    public final FileConfiguration rawConfig;
    private final Map<TankType, TankProfile> profiles = new EnumMap<>(TankType.class);

    public TankConfig(FileConfiguration cfg) {
        this.rawConfig = cfg;
        this.breakFragileBlocks = cfg.getBoolean("global.break-fragile-blocks", true);
        this.ramDamage = cfg.getDouble("global.ram-damage", 10.0);
        this.explosionBreakBlocks = cfg.getBoolean("global.break-blocks", true);
        this.explosionDamageScale = cfg.getDouble("global.explosion-damage-scale", 12.0);
        this.fuelPerCanister = Math.max(10.0, cfg.getDouble("global.fuel-per-canister", 400.0));
        this.towMaxAttachDistance = Math.max(6.0, cfg.getDouble("global.tow-max-attach-distance", 16.0));
        this.towBreakDistance = Math.max(this.towMaxAttachDistance + 2.0, cfg.getDouble("global.tow-break-distance", 20.0));
        this.projectileDamageScale = Math.max(0.0, cfg.getDouble("global.projectile-damage-scale", 1.25));
        this.meleeDamageScale = Math.max(0.0, cfg.getDouble("global.melee-damage-scale", 0.65));

        int startAmmo = cfg.getInt("global.starting-ammo", 0);
        int startSmoke = cfg.getInt("global.starting-smoke-ammo", 0);
        double startFuelPct = Math.max(0.0, Math.min(100.0, cfg.getDouble("global.starting-fuel-percent", 100.0)));

        for (TankType type : TankType.values()) {
            profiles.put(type, new TankProfile(type, cfg, startAmmo, startSmoke, startFuelPct));
        }
    }

    public TankProfile getProfile(TankType type) {
        return profiles.get(type);
    }
}
