package ru.navihacker.sunspire.air;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumMap;
import java.util.Map;

public final class AircraftConfig {

    public static final class AircraftProfile {
        public final AircraftType type;
        public final double maxHp;
        public final double maxFuel;
        public final double startingFuel;
        public final double fuelBurnPerBlock;
        public final double fuelIdlePerTick;
        public final int maxFlares;
        public final int startingFlares;
        public final int flareCooldownTicks;

        public final double maxSpeed;
        public final double takeoffSpeed;
        public final double minCruiseSpeed;
        public final double accel;
        public final double turnRateRad;
        public final double pitchRateRad;

        public final int maxCannonAmmo;
        public final int startingCannonAmmo;
        public final int cannonCooldownTicks;
        public final double cannonSpeed;
        public final double cannonDamage;
        public final double cannonTankDamage;
        public final double cannonSpread;

        public final int maxRockets;
        public final int startingRockets;
        public final int rocketSalvoSize;
        public final int rocketCooldownTicks;
        public final double rocketSpeed;
        public final double rocketGravity;
        public final float rocketExplosionPower;
        public final double rocketDirectDamage;
        public final double rocketTankBlastDamage;

        public AircraftProfile(AircraftType type, FileConfiguration cfg, double startOrdPct, double startFuelPct) {
            this.type = type;
            String p = "aircraft." + type.id + ".";

            this.maxHp = cfg.getDouble(p + "max-hp", type.defaultMaxHp);
            this.maxFuel = Math.max(50.0, cfg.getDouble(p + "max-fuel", type.defaultMaxFuel));
            this.startingFuel = Math.max(0.0, Math.min(this.maxFuel, this.maxFuel * (startFuelPct / 100.0)));
            this.fuelBurnPerBlock = Math.max(0.0, cfg.getDouble(p + "fuel-burn-per-block", type.defaultFuelBurnPerBlock));
            this.fuelIdlePerTick = Math.max(0.0, cfg.getDouble(p + "fuel-idle-per-sec", type.defaultFuelIdlePerSec) / 20.0);

            this.maxFlares = Math.max(1, cfg.getInt(p + "max-flares", type.defaultMaxFlares));
            this.startingFlares = (int) Math.round(this.maxFlares * (startOrdPct / 100.0));
            this.flareCooldownTicks = (int) Math.round(cfg.getDouble(p + "flare-cooldown-seconds", type.defaultFlareCooldownSec) * 20.0);

            this.maxSpeed = cfg.getDouble(p + "max-speed", type.defaultMaxSpeed);
            this.takeoffSpeed = cfg.getDouble(p + "takeoff-speed", type.defaultTakeoffSpeed);
            this.minCruiseSpeed = cfg.getDouble(p + "min-cruise-speed", type.defaultMinCruiseSpeed);
            this.accel = cfg.getDouble(p + "acceleration", type.defaultAccel);
            this.turnRateRad = Math.toRadians(cfg.getDouble(p + "turn-rate-deg", type.defaultTurnRateDeg));
            this.pitchRateRad = Math.toRadians(cfg.getDouble(p + "pitch-rate-deg", type.defaultPitchRateDeg));

            this.maxCannonAmmo = Math.max(10, cfg.getInt(p + "max-cannon-ammo", type.defaultMaxCannonAmmo));
            this.startingCannonAmmo = (int) Math.round(this.maxCannonAmmo * (startOrdPct / 100.0));
            this.cannonCooldownTicks = Math.max(1, cfg.getInt(p + "cannon-cooldown-ticks", type.defaultCannonCooldownTicks));
            this.cannonSpeed = cfg.getDouble(p + "cannon-speed", type.defaultCannonSpeed);
            this.cannonDamage = cfg.getDouble(p + "cannon-damage", type.defaultCannonDamage);
            this.cannonTankDamage = cfg.getDouble(p + "cannon-tank-damage", type.defaultCannonTankDamage);
            this.cannonSpread = cfg.getDouble(p + "cannon-spread", type.defaultCannonSpread);

            this.maxRockets = Math.max(1, cfg.getInt(p + "max-rockets", type.defaultMaxRockets));
            this.startingRockets = (int) Math.round(this.maxRockets * (startOrdPct / 100.0));
            this.rocketSalvoSize = Math.max(1, cfg.getInt(p + "rocket-salvo-size", type.defaultRocketSalvoSize));
            this.rocketCooldownTicks = Math.max(2, (int) Math.round(cfg.getDouble(p + "rocket-cooldown-seconds", type.defaultRocketCooldownSec) * 20.0));
            this.rocketSpeed = cfg.getDouble(p + "rocket-speed", type.defaultRocketSpeed);
            this.rocketGravity = cfg.getDouble(p + "rocket-gravity", type.defaultRocketGravity);
            this.rocketExplosionPower = (float) cfg.getDouble(p + "rocket-explosion-power", type.defaultRocketExplosionPower);
            this.rocketDirectDamage = cfg.getDouble(p + "rocket-direct-damage", type.defaultRocketDirectDamage);
            this.rocketTankBlastDamage = cfg.getDouble(p + "rocket-tank-blast-damage", type.defaultRocketTankBlastDamage);
        }
    }

    public final int rocketsPerItem;
    public final int cannonAmmoPerBox;
    public final int flaresPerPack;
    private final Map<AircraftType, AircraftProfile> profiles = new EnumMap<>(AircraftType.class);

    public AircraftConfig(FileConfiguration cfg) {
        this.rocketsPerItem = Math.max(1, cfg.getInt("global.rockets-per-item", 4));
        this.cannonAmmoPerBox = Math.max(10, cfg.getInt("global.cannon-ammo-per-box", 100));
        this.flaresPerPack = Math.max(1, cfg.getInt("global.flares-per-pack", 4));

        double startOrdPct = Math.max(0.0, Math.min(100.0, cfg.getDouble("global.aircraft-starting-ordnance-percent", 0.0)));
        double startFuelPct = Math.max(0.0, Math.min(100.0, cfg.getDouble("global.starting-fuel-percent", 100.0)));

        for (AircraftType type : AircraftType.values()) {
            profiles.put(type, new AircraftProfile(type, cfg, startOrdPct, startFuelPct));
        }
    }

    public AircraftProfile getProfile(AircraftType type) {
        return profiles.get(type);
    }
}
