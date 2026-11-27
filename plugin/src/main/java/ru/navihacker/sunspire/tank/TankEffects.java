package ru.navihacker.sunspire.tank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import ru.navihacker.sunspire.air.AircraftType;

/**
 * Handles particle effects, sound effects, and crew ActionBar HUDs for Sunspire Modern vehicles.
 */
public final class TankEffects {

    private TankEffects() {
    }

    public static void playEngineAndTrackEffects(
            World world,
            Vector pos,
            Vector forward,
            Vector right,
            double speed,
            int tickCount
    ) {
        double absSpeed = Math.abs(speed);

        if (tickCount % (absSpeed > 0.05 ? 2 : 6) == 0) {
            Vector exhaust = pos.clone()
                    .add(forward.clone().multiply(-1.35))
                    .add(right.clone().multiply(-1.05))
                    .add(new Vector(0, 0.8, 0));
            world.spawnParticle(Particle.SMOKE, exhaust.getX(), exhaust.getY(), exhaust.getZ(),
                    absSpeed > 0.05 ? 3 : 1, 0.12, 0.08, 0.12, 0.02);
        }

        if (absSpeed > 0.06 && tickCount % 2 == 0) {
            for (double side : new double[]{-1.15, 1.15}) {
                Vector trackPos = pos.clone()
                        .add(forward.clone().multiply(speed > 0 ? -1.4 : 1.4))
                        .add(right.clone().multiply(side));
                Block under = world.getBlockAt(
                        (int) Math.floor(trackPos.getX()),
                        (int) Math.floor(trackPos.getY() - 0.2),
                        (int) Math.floor(trackPos.getZ())
                );
                if (under.getType().isSolid()) {
                    BlockData data = under.getBlockData();
                    world.spawnParticle(Particle.BLOCK, trackPos.getX(), trackPos.getY() + 0.15, trackPos.getZ(),
                            3, 0.25, 0.1, 0.25, 0.04, data);
                } else {
                    world.spawnParticle(Particle.CLOUD, trackPos.getX(), trackPos.getY() + 0.15, trackPos.getZ(),
                            1, 0.15, 0.05, 0.15, 0.01);
                }
            }
        }

        if (absSpeed > 0.06 && tickCount % 5 == 0) {
            Location loc = pos.toLocation(world);
            world.playSound(loc, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.35f, 0.55f);
            world.playSound(loc, Sound.ENTITY_MINECART_RIDING, 0.4f, 0.6f);
        } else if (tickCount % 16 == 0) {
            world.playSound(pos.toLocation(world), Sound.BLOCK_CAMPFIRE_CRACKLE, 0.25f, 0.5f);
        }
    }

    public static void playMuzzleBlast(Location muzzle, Vector barrelDir, Player driver, Player gunner) {
        World w = muzzle.getWorld();
        w.spawnParticle(Particle.FLASH, muzzle, 2, 0.0, 0.0, 0.0, 0.0, Color.fromRGB(255, 210, 110));
        w.spawnParticle(Particle.EXPLOSION_EMITTER, muzzle, 1, 0.1, 0.1, 0.1, 0.0);
        for (int i = 0; i < 18; i++) {
            Vector p = barrelDir.clone().multiply(0.3 + i * 0.25);
            w.spawnParticle(Particle.FLAME, muzzle.getX() + p.getX(), muzzle.getY() + p.getY(), muzzle.getZ() + p.getZ(),
                    1, 0.12, 0.12, 0.12, 0.03);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, muzzle.getX() + p.getX(), muzzle.getY() + p.getY(), muzzle.getZ() + p.getZ(),
                    2, 0.25, 0.25, 0.25, 0.02);
        }
        w.playSound(muzzle, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 8.0f, 0.55f);
        w.playSound(muzzle, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.MASTER, 7.0f, 0.45f);
        w.playSound(muzzle, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, SoundCategory.MASTER, 5.0f, 0.6f);

        if (gunner != null) {
            gunner.playSound(gunner.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 1.5f, 0.55f);
            gunner.playSound(gunner.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.MASTER, 1.2f, 0.45f);
        }
        if (driver != null) {
            driver.playSound(driver.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 1.2f, 0.5f);
        }
    }

    public static void sendDriverHud(
            TankType type,
            Player driver,
            double speedBlocksPerTick,
            Player gunner,
            double hp,
            double maxHp,
            double fuel,
            double maxFuel,
            String towLabel,
            int ammo,
            int maxAmmo,
            int smokeAmmo,
            int maxSmokeAmmo
    ) {
        int kmh = (int) Math.round(Math.abs(speedBlocksPerTick) * 72.0);
        String dir = speedBlocksPerTick < -0.01 ? "R" : (speedBlocksPerTick > 0.01 ? "D" : "N");
        String gunnerName = gunner != null ? gunner.getName() : "пусто";

        NamedTextColor hpColor = hp > maxHp * 0.5 ? NamedTextColor.GREEN : (hp > maxHp * 0.25 ? NamedTextColor.YELLOW : NamedTextColor.RED);
        int fuelPct = maxFuel > 0 ? (int) Math.round(100.0 * fuel / maxFuel) : 0;
        NamedTextColor fuelColor = fuel <= 0.0 ? NamedTextColor.RED : (fuelPct > 25 ? NamedTextColor.GREEN : NamedTextColor.YELLOW);
        NamedTextColor ammoColor = ammo > 4 ? NamedTextColor.AQUA : (ammo > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED);
        String swapHint = gunner == null ? " | [F] Наводчик" : "";

        Component hud = Component.text(type.shortName + " [МЕХВОД] ", NamedTextColor.GOLD, TextDecoration.BOLD);
        if (fuel <= 0.0) {
            hud = hud.append(Component.text("НЕТ ТОПЛИВА!", NamedTextColor.RED, TextDecoration.BOLD));
        } else {
            hud = hud.append(Component.text("[" + dir + "] " + kmh + " км/ч", NamedTextColor.GREEN));
        }
        hud = hud.append(Component.text(" | Топл ", NamedTextColor.GRAY))
                .append(Component.text(fuelPct + "%", fuelColor))
                .append(Component.text(" | ХП ", NamedTextColor.GRAY))
                .append(Component.text(String.format("%d/%d", Math.round(hp), Math.round(maxHp)), hpColor))
                .append(Component.text(" | БК ", NamedTextColor.GRAY))
                .append(Component.text(ammo + "/" + maxAmmo, ammoColor))
                .append(Component.text(" | Дым " + smokeAmmo + "/" + maxSmokeAmmo, smokeAmmo > 0 ? NamedTextColor.GRAY : NamedTextColor.RED));
        if (towLabel != null && !towLabel.isEmpty()) {
            hud = hud.append(Component.text(" | " + towLabel, NamedTextColor.LIGHT_PURPLE));
        }
        hud = hud.append(Component.text(" | Нав: " + gunnerName + swapHint, NamedTextColor.DARK_GRAY));
        driver.sendActionBar(hud);
    }

    public static void sendGunnerHud(
            TankType type,
            Player gunner,
            double relTurretYawDeg,
            double gunPitchDeg,
            int reloadTicksLeft,
            int maxReloadTicks,
            int smokeCooldownTicks,
            double hp,
            double maxHp,
            int ammo,
            int maxAmmo,
            int smokeAmmo,
            int maxSmokeAmmo
    ) {
        String reloadText;
        NamedTextColor reloadColor;
        if (ammo <= 0) {
            reloadText = "БК ПУСТ (0/" + maxAmmo + ")";
            reloadColor = NamedTextColor.RED;
        } else if (type.role == TankType.VehicleRole.SPAAG || reloadTicksLeft <= 0) {
            reloadText = "ГОТОВ";
            reloadColor = NamedTextColor.GREEN;
        } else {
            double sec = reloadTicksLeft / 20.0;
            int filled = (int) Math.round(6.0 * (1.0 - (double) reloadTicksLeft / Math.max(1, maxReloadTicks)));
            String bar = "█".repeat(Math.max(0, filled)) + "░".repeat(Math.max(0, 6 - filled));
            reloadText = String.format("ЗАРЯД [%s] %.1fc", bar, sec);
            reloadColor = NamedTextColor.YELLOW;
        }

        NamedTextColor hpColor = hp > maxHp * 0.5 ? NamedTextColor.GREEN : (hp > maxHp * 0.25 ? NamedTextColor.YELLOW : NamedTextColor.RED);
        NamedTextColor ammoColor = ammo > 4 ? NamedTextColor.AQUA : (ammo > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED);
        String smokeText;
        if (smokeAmmo <= 0) {
            smokeText = "Дым:0/" + maxSmokeAmmo;
        } else if (smokeCooldownTicks <= 0) {
            smokeText = "Дым[F]:" + smokeAmmo + "/" + maxSmokeAmmo;
        } else {
            smokeText = String.format("Дым:%ds(%d)", (int) Math.ceil(smokeCooldownTicks / 20.0), smokeAmmo);
        }

        Component hud = Component.text(type.shortName + " [НАВОДЧИК] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(reloadText, reloadColor))
                .append(Component.text(" | БК ", NamedTextColor.GRAY))
                .append(Component.text(ammo + "/" + maxAmmo, ammoColor))
                .append(Component.text(" | ХП ", NamedTextColor.GRAY))
                .append(Component.text(String.format("%d", Math.round(hp)), hpColor))
                .append(Component.text(String.format(" | %+d°/%+.0f° | %s", Math.round(relTurretYawDeg), gunPitchDeg, smokeText),
                        smokeAmmo > 0 ? NamedTextColor.DARK_AQUA : NamedTextColor.RED));
        gunner.sendActionBar(hud);
    }

    public static void sendAircraftHud(
            AircraftType type,
            Player pilot,
            double forwardSpeed,
            double throttle,
            double agl,
            boolean airborne,
            double hp,
            double maxHp,
            double fuel,
            double maxFuel,
            int cannonAmmo,
            int maxCannonAmmo,
            int rockets,
            int maxRockets,
            int rocketCooldownTicks,
            int flares,
            int maxFlares,
            String towLabel
    ) {
        int kmh = (int) Math.round(Math.abs(forwardSpeed) * 720.0);
        int throtPct = (int) Math.round(throttle * 100.0);
        int fuelPct = maxFuel > 0.0 ? (int) Math.round((fuel / maxFuel) * 100.0) : 0;

        NamedTextColor spdColor = !airborne ? NamedTextColor.GREEN
                : (forwardSpeed < type.defaultMinCruiseSpeed * 0.85 ? NamedTextColor.RED : NamedTextColor.AQUA);
        NamedTextColor hpColor = hp > maxHp * 0.5 ? NamedTextColor.GREEN : (hp > maxHp * 0.25 ? NamedTextColor.YELLOW : NamedTextColor.RED);
        NamedTextColor nurColor = rockets > 0 ? (rocketCooldownTicks <= 0 ? NamedTextColor.GOLD : NamedTextColor.YELLOW) : NamedTextColor.RED;
        String nurTag = rockets <= 0 ? "0/" + maxRockets
                : (rocketCooldownTicks <= 0 ? rockets + "/" + maxRockets : String.format("%d (%.1fc)", rockets, rocketCooldownTicks / 20.0));

        Component hud = Component.text(type.shortName + " ", NamedTextColor.AQUA, TextDecoration.BOLD);
        if (fuel <= 0.0) {
            hud = hud.append(Component.text("НЕТ КЕРОСИНА! ", NamedTextColor.RED, TextDecoration.BOLD));
        } else if (throttle > 1.01) {
            hud = hud.append(Component.text("ФОРСАЖ " + kmh + " км/ч ", NamedTextColor.GOLD, TextDecoration.BOLD));
        } else {
            hud = hud.append(Component.text(kmh + " км/ч ", spdColor));
        }
        hud = hud.append(Component.text(airborne ? String.format("В:%.0fм", agl) : "[ШАССИ]", airborne ? NamedTextColor.WHITE : NamedTextColor.GRAY))
                .append(Component.text(" | Тяга " + throtPct + "%", NamedTextColor.GRAY))
                .append(Component.text(" | Пушка " + cannonAmmo + "/" + maxCannonAmmo, cannonAmmo > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED))
                .append(Component.text(" | НУР ", NamedTextColor.GRAY))
                .append(Component.text(nurTag, nurColor))
                .append(Component.text(" | ЛТЦ[F]:" + flares + "/" + maxFlares, flares > 0 ? NamedTextColor.AQUA : NamedTextColor.RED))
                .append(Component.text(" | Топл " + fuelPct + "%", fuelPct > 25 ? NamedTextColor.GREEN : NamedTextColor.RED))
                .append(Component.text(" | ХП " + Math.round(hp) + "/" + Math.round(maxHp), hpColor));
        if (towLabel != null && !towLabel.isEmpty()) {
            hud = hud.append(Component.text(" | " + towLabel, NamedTextColor.LIGHT_PURPLE));
        }
        pilot.sendActionBar(hud);
    }
}
