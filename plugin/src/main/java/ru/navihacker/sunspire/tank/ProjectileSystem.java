package ru.navihacker.sunspire.tank;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import ru.navihacker.sunspire.air.AircraftConfig;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Simulates tank cannon shells, air-to-ground НУР rockets, aircraft autocannon bullets,
 * decoy flares (ЛТЦ), and thick tactical smoke screens.
 */
public final class ProjectileSystem {

    private static final class Shell {
        final World world;
        final Vector pos;
        final Vector vel;
        final Set<UUID> ignoredIds;
        final double gravity;
        final float explosionPower;
        final double directDamage;
        final double blastDamage;
        final Player shooter;
        final boolean isRocket;
        int ageTicks = 0;

        Shell(World world, Vector pos, Vector vel, Set<UUID> ignoredIds,
              double gravity, float explosionPower, double directDamage, double blastDamage,
              Player shooter, boolean isRocket) {
            this.world = world;
            this.pos = pos;
            this.vel = vel;
            this.ignoredIds = ignoredIds;
            this.gravity = gravity;
            this.explosionPower = explosionPower;
            this.directDamage = directDamage;
            this.blastDamage = blastDamage;
            this.shooter = shooter;
            this.isRocket = isRocket;
        }
    }

    private static final class Bullet {
        final World world;
        final Vector pos;
        final Vector vel;
        final Set<UUID> ignoredIds;
        final double airDamage;
        final double tankDamage;
        final Player shooter;
        int ageTicks = 0;

        Bullet(World world, Vector pos, Vector vel, Set<UUID> ignoredIds,
               double airDamage, double tankDamage, Player shooter) {
            this.world = world;
            this.pos = pos;
            this.vel = vel;
            this.ignoredIds = ignoredIds;
            this.airDamage = airDamage;
            this.tankDamage = tankDamage;
            this.shooter = shooter;
        }
    }

    private static final class Flare {
        final World world;
        final Vector pos;
        final Vector vel;
        int lifeTicks = 38;

        Flare(World world, Vector pos, Vector vel) {
            this.world = world;
            this.pos = pos;
            this.vel = vel;
        }
    }

    private static final class SmokeGrenade {
        final World world;
        final Vector pos;
        final Vector vel;
        int ageTicks = 0;
        boolean deployed = false;
        int smokeTicksLeft = 260;

        SmokeGrenade(World world, Vector pos, Vector vel) {
            this.world = world;
            this.pos = pos;
            this.vel = vel;
        }
    }

    private final TankConfig config;
    private final TankManager tankManager;
    private AircraftManager aircraftManager;
    private final List<Shell> shells = new ArrayList<>();
    private final List<Bullet> bullets = new ArrayList<>();
    private final List<Flare> flares = new ArrayList<>();
    private final List<SmokeGrenade> smokeGrenades = new ArrayList<>();
    private int suppressExplodeDepth = 0;
    private int weaponDamageDepth = 0;
    private Set<UUID> activeBlastTouchedIds = null;

    public ProjectileSystem(TankConfig config, TankManager tankManager) {
        this.config = config;
        this.tankManager = tankManager;
    }

    public void setAircraftManager(AircraftManager aircraftManager) {
        this.aircraftManager = aircraftManager;
    }

    public void runWithSuppressedExplodeEvents(Runnable action) {
        suppressExplodeDepth++;
        try {
            action.run();
        } finally {
            suppressExplodeDepth--;
        }
    }

    public boolean isSuppressingExplodeEvents() {
        return suppressExplodeDepth > 0;
    }

    public void runWithWeaponDamage(Runnable action) {
        weaponDamageDepth++;
        try {
            action.run();
        } finally {
            weaponDamageDepth--;
        }
    }

    public boolean isDealingWeaponDamage() {
        return weaponDamageDepth > 0;
    }

    public void recordBlastDamageEvent(UUID targetId) {
        if (activeBlastTouchedIds != null && targetId != null) {
            activeBlastTouchedIds.add(targetId);
        }
    }

    public void spawnShell(Location muzzle, Vector direction, Set<UUID> ignoredIds, TankConfig.TankProfile profile, Player shooter) {
        spawnShell(null, muzzle, direction, ignoredIds, profile, shooter);
    }

    public void spawnShell(Location chamberStart, Location muzzle, Vector direction, Set<UUID> ignoredIds, TankConfig.TankProfile profile, Player shooter) {
        Vector dir = direction.clone().normalize();
        Set<UUID> ignoredCopy = new HashSet<>(ignoredIds);
        Shell shell = new Shell(
                muzzle.getWorld(),
                muzzle.toVector(),
                dir.clone().multiply(profile.muzzleVelocity),
                ignoredCopy,
                profile.gravity,
                profile.explosionPower,
                profile.directDamage,
                profile.shellBlastDamage,
                shooter,
                false
        );

        // Long tank/artillery barrels (up to ~6m) place muzzle ahead of targets touching the hull.
        // Sweep the outer barrel segment [chamberStart -> muzzle] immediately so point-blank targets aren't skipped.
        if (chamberStart != null && chamberStart.getWorld() != null && chamberStart.getWorld().equals(muzzle.getWorld())) {
            double chamberDist = chamberStart.distance(muzzle);
            if (chamberDist > 0.25) {
                RayTraceResult closeHit = chamberStart.getWorld().rayTrace(
                        chamberStart,
                        dir,
                        chamberDist,
                        FluidCollisionMode.NEVER,
                        true,
                        0.38,
                        e -> isCombatRayTarget(e, ignoredCopy)
                );
                double maxClose = (closeHit != null && closeHit.getHitPosition() != null)
                        ? closeHit.getHitPosition().distance(chamberStart.toVector())
                        : chamberDist;
                int steps = Math.max(2, (int) Math.ceil(maxClose * 2.5));
                for (int i = 0; i <= steps; i++) {
                    double d = maxClose * (i / (double) steps);
                    Vector sample = chamberStart.toVector().add(dir.clone().multiply(d));
                    TankEntity hitTank = tankManager.findHitTank(muzzle.getWorld(), sample, ignoredCopy);
                    if (hitTank != null) {
                        detonateShell(shell, sample.toLocation(muzzle.getWorld()), null, null, hitTank.getId(), null);
                        return;
                    }
                    if (aircraftManager != null) {
                        AircraftEntity hitAir = aircraftManager.findHitAircraft(muzzle.getWorld(), sample, ignoredCopy);
                        if (hitAir != null) {
                            detonateShell(shell, sample.toLocation(muzzle.getWorld()), null, null, null, hitAir.getId());
                            return;
                        }
                    }
                }
                if (closeHit != null && closeHit.getHitPosition() != null) {
                    Vector hp = closeHit.getHitPosition();
                    Location impact = new Location(muzzle.getWorld(), hp.getX(), hp.getY(), hp.getZ());
                    detonateShell(shell, impact, closeHit.getHitEntity(), closeHit.getHitBlockFace(), null, null);
                    return;
                }
            }
        }

        shells.add(shell);
    }

    public void spawnRocket(Location muzzle, Vector direction, Set<UUID> ignoredIds,
                            AircraftConfig.AircraftProfile profile, Player shooter) {
        Vector vel = direction.clone().normalize().multiply(profile.rocketSpeed);
        shells.add(new Shell(
                muzzle.getWorld(),
                muzzle.toVector(),
                vel,
                new HashSet<>(ignoredIds),
                profile.rocketGravity,
                profile.rocketExplosionPower,
                profile.rocketDirectDamage,
                profile.rocketTankBlastDamage,
                shooter,
                true
        ));
    }

    public void spawnBullet(Location muzzle, Vector direction, double speed, double airDamage,
                            double tankDamage, Set<UUID> ignoredIds, Player shooter) {
        Vector vel = direction.clone().normalize().multiply(speed);
        bullets.add(new Bullet(
                muzzle.getWorld(),
                muzzle.toVector(),
                vel,
                new HashSet<>(ignoredIds),
                airDamage,
                tankDamage,
                shooter
        ));
    }

    public void spawnFlares(Location tailCenter, Vector forward, Vector right) {
        World w = tailCenter.getWorld();
        Vector base = tailCenter.toVector();
        for (int s : new int[]{-1, 1}) {
            for (int k = 0; k < 4; k++) {
                Vector v = forward.clone().multiply(-0.35 - k * 0.08)
                        .add(right.clone().multiply(s * (0.42 + k * 0.14)))
                        .add(new Vector((Math.random() - 0.5) * 0.12, -0.18 - k * 0.05, (Math.random() - 0.5) * 0.12));
                flares.add(new Flare(w, base.clone(), v));
            }
        }
    }

    public void spawnSmokeSalvo(Location origin, Vector turretForward, Vector turretRight) {
        World w = origin.getWorld();
        double[] outerSpreads = {-0.95, -0.58, -0.20, 0.20, 0.58, 0.95};
        for (int i = 0; i < outerSpreads.length; i++) {
            double speed = 0.95 + (i % 2) * 0.16;
            Vector dir = turretForward.clone().multiply(0.85)
                    .add(turretRight.clone().multiply(outerSpreads[i]))
                    .add(new Vector(0, 0.45, 0))
                    .normalize()
                    .multiply(speed);
            smokeGrenades.add(new SmokeGrenade(w, origin.toVector(), dir));
        }
        double[] innerSpreads = {-0.65, -0.22, 0.22, 0.65};
        for (double spread : innerSpreads) {
            Vector dir = turretForward.clone().multiply(0.75)
                    .add(turretRight.clone().multiply(spread))
                    .add(new Vector(0, 0.34, 0))
                    .normalize()
                    .multiply(0.62);
            smokeGrenades.add(new SmokeGrenade(w, origin.toVector(), dir));
        }
    }

    public void tick() {
        tickShells();
        tickBullets();
        tickFlares();
        tickSmokeGrenades();
    }

    private boolean isCombatRayTarget(Entity e, Set<UUID> ignoredIds) {
        if (ignoredIds.contains(e.getUniqueId())) return false;
        if (e instanceof Interaction || e instanceof ArmorStand) return false;
        if (e instanceof Shulker && (tankManager.findByEntity(e.getUniqueId()) != null
                || (aircraftManager != null && aircraftManager.findByEntity(e.getUniqueId()) != null))) {
            return false;
        }
        if (e instanceof Player p && (tankManager.findByDriver(p) != null
                || tankManager.findByGunner(p) != null
                || (aircraftManager != null && aircraftManager.findByPilot(p) != null))) {
            return false;
        }
        var compat = tankManager.getCompat();
        if (compat != null && compat.isModelEngineHitbox(e)
                && tankManager.findByEntity(e.getUniqueId()) == null
                && (aircraftManager == null || aircraftManager.findByEntity(e.getUniqueId()) == null)) {
            return true;
        }
        return e instanceof LivingEntity;
    }

    private void tickShells() {
        Iterator<Shell> it = shells.iterator();
        while (it.hasNext()) {
            Shell s = it.next();
            s.ageTicks++;
            if (s.ageTicks > 320) {
                it.remove();
                continue;
            }

            double stepLen = s.vel.length();
            if (stepLen < 1e-4) {
                it.remove();
                continue;
            }
            Vector dir = s.vel.clone().normalize();
            Location startLoc = s.pos.toLocation(s.world);

            RayTraceResult hit = s.world.rayTrace(
                    startLoc,
                    dir,
                    stepLen,
                    FluidCollisionMode.NEVER,
                    true,
                    0.38,
                    e -> isCombatRayTarget(e, s.ignoredIds)
            );

            double maxStep = (hit != null && hit.getHitPosition() != null)
                    ? hit.getHitPosition().distance(s.pos)
                    : stepLen;
            int subSteps = Math.max(4, (int) Math.ceil(maxStep * 2.5));
            TankEntity hitTank = null;
            AircraftEntity hitAircraft = null;
            Vector vehicleImpactPos = null;

            for (int i = 0; i <= subSteps; i++) {
                double d = maxStep * (i / (double) subSteps);
                Vector sample = s.pos.clone().add(dir.clone().multiply(d));
                TankEntity candidateTank = tankManager.findHitTank(s.world, sample, s.ignoredIds);
                if (candidateTank != null) {
                    hitTank = candidateTank;
                    vehicleImpactPos = sample;
                    break;
                }
                if (aircraftManager != null) {
                    AircraftEntity candidateAir = aircraftManager.findHitAircraft(s.world, sample, s.ignoredIds);
                    if (candidateAir != null) {
                        hitAircraft = candidateAir;
                        vehicleImpactPos = sample;
                        break;
                    }
                }
            }

            if (hitTank != null || hitAircraft != null) {
                Location impact = vehicleImpactPos.toLocation(s.world);
                detonateShell(s, impact, null, null,
                        hitTank != null ? hitTank.getId() : null,
                        hitAircraft != null ? hitAircraft.getId() : null);
                it.remove();
                continue;
            }

            if (hit != null && hit.getHitPosition() != null) {
                Vector hp = hit.getHitPosition();
                Location impact = new Location(s.world, hp.getX(), hp.getY(), hp.getZ());
                detonateShell(s, impact, hit.getHitEntity(), hit.getHitBlockFace(), null, null);
                it.remove();
                continue;
            }

            int samples = s.isRocket ? 4 : 3;
            for (int i = 0; i < samples; i++) {
                Vector p = s.pos.clone().add(s.vel.clone().multiply(i / (double) samples));
                if (s.isRocket) {
                    s.world.spawnParticle(Particle.FLAME, p.getX(), p.getY(), p.getZ(), 2, 0.04, 0.04, 0.04, 0.01);
                    s.world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, p.getX(), p.getY(), p.getZ(), 1, 0.06, 0.06, 0.06, 0.01);
                } else {
                    s.world.spawnParticle(Particle.FLAME, p.getX(), p.getY(), p.getZ(), 1, 0.02, 0.02, 0.02, 0.0);
                    s.world.spawnParticle(Particle.SMOKE, p.getX(), p.getY(), p.getZ(), 1, 0.05, 0.05, 0.05, 0.01);
                }
            }

            s.pos.add(s.vel);
            s.vel.setY(s.vel.getY() - s.gravity);
            if (s.isRocket && s.ageTicks <= 10) {
                s.vel.multiply(1.018);
            } else {
                s.vel.multiply(0.996);
            }
        }
    }

    private boolean isProtectedCrewOrVehicle(Entity e) {
        if (e == null) return false;
        if (tankManager.findVehicleByEntity(e.getUniqueId()) != null) return true;
        if (e instanceof Player p) {
            return tankManager.findByDriver(p) != null
                    || tankManager.findByGunner(p) != null
                    || (aircraftManager != null && aircraftManager.findByPilot(p) != null);
        }
        return false;
    }

    private Location computeOpenBlastCenter(Location impact, Vector vel, BlockFace hitFace) {
        Location center;
        if (hitFace != null) {
            Vector normal = hitFace.getDirection();
            center = impact.clone().add(normal.multiply(0.28));
        } else if (vel != null && vel.lengthSquared() > 1e-6) {
            center = impact.clone().subtract(vel.clone().normalize().multiply(0.28));
        } else {
            center = impact.clone().add(0.0, 0.28, 0.0);
        }
        if (center.getBlock().getType().isSolid()) {
            Location raised = impact.clone().add(0.0, 0.38, 0.0);
            if (!raised.getBlock().getType().isSolid()) {
                return raised;
            }
        }
        return center;
    }

    private void detonateShell(Shell s, Location impact, Entity directHit, BlockFace hitFace, UUID directHitTankId, UUID directHitAircraftId) {
        World w = impact.getWorld();
        var compat = tankManager.getCompat();
        LivingEntity living = compat != null
                ? compat.resolveTargetLivingEntity(directHit)
                : (directHit instanceof LivingEntity l ? l : null);
        UUID directLivingId = null;
        if (living != null && !isProtectedCrewOrVehicle(living)) {
            directLivingId = living.getUniqueId();
            runWithWeaponDamage(() -> {
                if (s.shooter != null && s.shooter.isOnline()) {
                    living.damage(s.directDamage, s.shooter);
                } else {
                    living.damage(s.directDamage);
                }
            });
        }

        boolean nearVehicle = tankManager.hasVehicleNear(impact, 4.2);
        boolean breakBlocks = (directHitTankId == null && directHitAircraftId == null && !nearVehicle) && config.explosionBreakBlocks;
        Location blastCenter = computeOpenBlastCenter(impact, s.vel, hitFace);

        Set<UUID> touchedByExplosion = new HashSet<>();
        if (directLivingId != null) {
            touchedByExplosion.add(directLivingId);
        }
        Set<UUID> prevTracked = this.activeBlastTouchedIds;
        this.activeBlastTouchedIds = touchedByExplosion;
        try {
            runWithSuppressedExplodeEvents(() -> runWithWeaponDamage(() -> {
                if (s.shooter != null && s.shooter.isOnline()) {
                    w.createExplosion(blastCenter, s.explosionPower, false, breakBlocks, s.shooter);
                } else {
                    w.createExplosion(blastCenter, s.explosionPower, false, breakBlocks);
                }
            }));
        } finally {
            this.activeBlastTouchedIds = prevTracked;
        }

        // Fallback AoE HE/concussion splash for entities (including ModelEngine bosses)
        // missed by vanilla explosion occlusion around slabs, snow, fences, or non-breaking blasts.
        if (s.explosionPower >= 1.5f) {
            double splashRadius = Math.max(4.5, s.explosionPower * 1.45);
            double coreRadius = Math.max(3.2, s.explosionPower * 0.65);
            double baseSplash = s.isRocket ? s.directDamage * 0.85 : s.directDamage * 0.80;
            Vector blastVec = blastCenter.toVector();

            for (Entity nearby : w.getNearbyEntities(blastCenter, splashRadius, splashRadius, splashRadius)) {
                LivingEntity target = compat != null
                        ? compat.resolveTargetLivingEntity(nearby)
                        : (nearby instanceof LivingEntity l ? l : null);
                if (target == null || target.isDead() || !target.isValid() || target.isInvulnerable()) continue;
                if (isProtectedCrewOrVehicle(target) || touchedByExplosion.contains(target.getUniqueId())) continue;

                Location bodyCenter = target.getLocation().add(0.0, Math.max(0.4, target.getHeight() * 0.5), 0.0);
                double distTarget = bodyCenter.toVector().distance(blastVec);
                double distProxy = nearby.getLocation().toVector().distance(blastVec);
                double dist = Math.min(distTarget, distProxy);
                if (dist > splashRadius) continue;

                if (dist > coreRadius) {
                    Vector toTarget = bodyCenter.toVector().subtract(blastVec);
                    double len = toTarget.length();
                    if (len > 0.25 && w.rayTraceBlocks(blastCenter, toTarget.normalize(), len, FluidCollisionMode.NEVER, true) != null) {
                        continue;
                    }
                }

                touchedByExplosion.add(target.getUniqueId());
                double falloff = Math.max(0.18, 1.0 - 0.78 * (dist / splashRadius));
                double splashDmg = baseSplash * falloff;
                runWithWeaponDamage(() -> {
                    if (s.shooter != null && s.shooter.isOnline()) {
                        target.damage(splashDmg, s.shooter);
                    } else {
                        target.damage(splashDmg);
                    }
                });
            }
        }

        tankManager.damageTanksFromBlast(
                impact,
                s.blastDamage,
                Math.max(5.0, s.explosionPower + 2.0),
                directHitTankId
        );
        if (aircraftManager != null) {
            aircraftManager.damageAircraftFromBlast(
                    impact,
                    s.blastDamage,
                    Math.max(5.5, s.explosionPower + 2.5),
                    directHitAircraftId
            );
        }
        w.spawnParticle(Particle.EXPLOSION_EMITTER, blastCenter, s.isRocket ? 3 : 2, 0.7, 0.5, 0.7, 0.0);
        w.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, blastCenter, 18, 1.5, 1.0, 1.5, 0.04);
        w.playSound(blastCenter, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 10.0f, s.isRocket ? 0.62f : 0.7f);
    }

    private void tickBullets() {
        Iterator<Bullet> it = bullets.iterator();
        while (it.hasNext()) {
            Bullet b = it.next();
            b.ageTicks++;
            if (b.ageTicks > 48) {
                it.remove();
                continue;
            }

            double stepLen = b.vel.length();
            Vector dir = b.vel.clone().normalize();
            Location startLoc = b.pos.toLocation(b.world);

            RayTraceResult hit = b.world.rayTrace(
                    startLoc,
                    dir,
                    stepLen,
                    FluidCollisionMode.NEVER,
                    true,
                    0.30,
                    e -> isCombatRayTarget(e, b.ignoredIds)
            );

            double maxStep = (hit != null && hit.getHitPosition() != null)
                    ? hit.getHitPosition().distance(b.pos)
                    : stepLen;
            int subSteps = Math.max(4, (int) Math.ceil(maxStep * 2.0));
            TankEntity hitTank = null;
            AircraftEntity hitAir = null;
            Vector impactVec = null;

            for (int i = 0; i <= subSteps; i++) {
                double d = maxStep * (i / (double) subSteps);
                Vector sample = b.pos.clone().add(dir.clone().multiply(d));
                if (aircraftManager != null) {
                    AircraftEntity candAir = aircraftManager.findHitAircraft(b.world, sample, b.ignoredIds);
                    if (candAir != null) {
                        hitAir = candAir;
                        impactVec = sample;
                        break;
                    }
                }
                TankEntity candTank = tankManager.findHitTank(b.world, sample, b.ignoredIds);
                if (candTank != null) {
                    hitTank = candTank;
                    impactVec = sample;
                    break;
                }
            }

            if (hitAir != null) {
                Location imp = impactVec.toLocation(b.world);
                b.world.spawnParticle(Particle.CRIT, imp, 8, 0.35, 0.35, 0.35, 0.2);
                b.world.spawnParticle(Particle.FLAME, imp, 4, 0.2, 0.2, 0.2, 0.05);
                b.world.spawnParticle(Particle.SMOKE, imp, 4, 0.3, 0.3, 0.3, 0.02);
                b.world.playSound(imp, Sound.ENTITY_IRON_GOLEM_HURT, SoundCategory.MASTER, 1.8f, 1.35f);
                hitAir.applyDamage(b.airDamage, imp);
                if (b.shooter != null && b.shooter.isOnline()) {
                    b.shooter.playSound(b.shooter.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.55f, 1.65f);
                }
                it.remove();
                continue;
            }

            if (hitTank != null) {
                Location imp = impactVec.toLocation(b.world);
                b.world.spawnParticle(Particle.CRIT, imp, 6, 0.25, 0.25, 0.25, 0.15);
                b.world.spawnParticle(Particle.FLAME, imp, 2, 0.1, 0.1, 0.1, 0.02);
                b.world.playSound(imp, Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.MASTER, 1.6f, 1.45f);
                if (b.tankDamage > 0.0) {
                    hitTank.applyBulletDamage(b.tankDamage, imp);
                }
                it.remove();
                continue;
            }

            if (hit != null && hit.getHitPosition() != null) {
                Location imp = new Location(b.world, hit.getHitPosition().getX(), hit.getHitPosition().getY(), hit.getHitPosition().getZ());
                Entity eHit = hit.getHitEntity();
                var compat = tankManager.getCompat();
                LivingEntity living = compat != null
                        ? compat.resolveTargetLivingEntity(eHit)
                        : (eHit instanceof LivingEntity l ? l : null);
                if (living != null && !isProtectedCrewOrVehicle(living)) {
                    runWithWeaponDamage(() -> {
                        if (b.shooter != null && b.shooter.isOnline()) {
                            living.damage(b.airDamage, b.shooter);
                            b.shooter.playSound(b.shooter.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.5f);
                        } else {
                            living.damage(b.airDamage);
                        }
                    });
                } else if (living == null) {
                    b.world.spawnParticle(Particle.SMOKE, imp, 3, 0.12, 0.12, 0.12, 0.02);
                    b.world.spawnParticle(Particle.CRIT, imp, 3, 0.15, 0.15, 0.15, 0.08);
                    b.world.playSound(imp, Sound.BLOCK_STONE_HIT, SoundCategory.MASTER, 0.9f, 1.35f);
                }
                it.remove();
                continue;
            }

            int tracers = Math.max(2, (int) Math.round(stepLen / 1.8));
            for (int i = 0; i < tracers; i++) {
                Vector p = b.pos.clone().add(b.vel.clone().multiply(i / (double) tracers));
                b.world.spawnParticle(Particle.CRIT, p.getX(), p.getY(), p.getZ(), 1, 0.01, 0.01, 0.01, 0.0);
                if (i == 0) {
                    b.world.spawnParticle(Particle.FLAME, p.getX(), p.getY(), p.getZ(), 1, 0.0, 0.0, 0.0, 0.0);
                }
            }

            b.pos.add(b.vel);
            b.vel.setY(b.vel.getY() - 0.008);
            b.vel.multiply(0.995);
        }
    }

    private void tickFlares() {
        Iterator<Flare> it = flares.iterator();
        while (it.hasNext()) {
            Flare f = it.next();
            f.lifeTicks--;
            f.pos.add(f.vel);
            f.vel.setY(f.vel.getY() - 0.022);
            f.vel.multiply(0.95);
            f.world.spawnParticle(Particle.END_ROD, f.pos.getX(), f.pos.getY(), f.pos.getZ(), 1, 0.05, 0.05, 0.05, 0.01);
            f.world.spawnParticle(Particle.FLAME, f.pos.getX(), f.pos.getY(), f.pos.getZ(), 1, 0.08, 0.08, 0.08, 0.01);
            f.world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, f.pos.getX(), f.pos.getY(), f.pos.getZ(), 1, 0.1, 0.1, 0.1, 0.005);
            if (f.lifeTicks <= 0) {
                it.remove();
            }
        }
    }

    private void tickSmokeGrenades() {
        Iterator<SmokeGrenade> it = smokeGrenades.iterator();
        while (it.hasNext()) {
            SmokeGrenade g = it.next();
            g.ageTicks++;
            if (!g.deployed) {
                g.pos.add(g.vel);
                g.vel.setY(g.vel.getY() - 0.045);
                g.world.spawnParticle(Particle.SMOKE, g.pos.getX(), g.pos.getY(), g.pos.getZ(), 2, 0.05, 0.05, 0.05, 0.01);

                Location loc = g.pos.toLocation(g.world);
                if (g.ageTicks >= 10 || loc.getBlock().getType().isSolid()) {
                    g.deployed = true;
                    g.world.playSound(loc, Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.MASTER, 2.2f, 0.75f);
                    g.world.playSound(loc, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.MASTER, 1.4f, 0.7f);
                    g.world.spawnParticle(Particle.CLOUD, loc.clone().add(0, 0.6, 0), 30, 1.6, 1.0, 1.6, 0.05);
                    g.world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, loc.clone().add(0, 0.4, 0), 22, 1.5, 0.9, 1.5, 0.03);
                    g.world.spawnParticle(Particle.LARGE_SMOKE, loc.clone().add(0, 0.5, 0), 10, 1.3, 0.7, 1.3, 0.02);
                }
            } else {
                g.smokeTicksLeft--;
                g.world.spawnParticle(Particle.CLOUD, g.pos.getX(), g.pos.getY() + 1.1, g.pos.getZ(),
                        7, 2.4, 1.3, 2.4, 0.015);
                g.world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, g.pos.getX(), g.pos.getY() + 0.7, g.pos.getZ(),
                        6, 2.2, 1.1, 2.2, 0.022);
                g.world.spawnParticle(Particle.LARGE_SMOKE, g.pos.getX(), g.pos.getY() + 0.9, g.pos.getZ(),
                        3, 1.9, 1.0, 1.9, 0.01);
                if (g.smokeTicksLeft % 12 == 0) {
                    g.world.playSound(g.pos.toLocation(g.world), Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.MASTER, 0.7f, 0.65f);
                }
                if (g.smokeTicksLeft <= 0) {
                    it.remove();
                }
            }
        }
    }
}
