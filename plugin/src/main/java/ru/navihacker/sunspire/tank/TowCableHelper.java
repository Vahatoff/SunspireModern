package ru.navihacker.sunspire.tank;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.UUID;

/**
 * Shared 3D steel tow cable physics step and catenary segment renderer for any SunspireVehicle pair.
 */
public final class TowCableHelper {

    public static final int TOW_CABLE_SEGMENTS = 5;

    private TowCableHelper() {
    }

    public static boolean stepTowing(SunspireVehicle tractor, TankConfig config, ItemDisplay[] displaysHolder, int tickCount) {
        SunspireVehicle trailer = tractor.getTowingTarget();
        if (trailer == null || tractor.isRemoved() || !tractor.canTow() || trailer.isRemoved()) {
            return false;
        }
        World world = tractor.getWorld();
        if (world == null || !world.equals(trailer.getWorld())) {
            return false;
        }

        double centerDist = tractor.getPos().distance(trailer.getPos());
        if (centerDist > config.towBreakDistance) {
            Location breakLoc = tractor.getRearTowHookWorld().toLocation(world);
            world.playSound(breakLoc, Sound.BLOCK_CHAIN_BREAK, SoundCategory.MASTER, 1.5f, 0.75f);
            world.playSound(breakLoc, Sound.ENTITY_ITEM_BREAK, SoundCategory.MASTER, 1.2f, 0.7f);
            return false;
        }

        tractor.setTowSpeedScale(trailer.isDestroyed() ? 0.62 : 0.74);

        Vector rearHitch = tractor.getRearTowHookWorld();
        Vector tPos = trailer.getPos();
        double dx = rearHitch.getX() - tPos.getX();
        double dz = rearHitch.getZ() - tPos.getZ();
        double horizDist = Math.hypot(dx, dz);

        double frontOffset = Math.max(2.5, trailer.getFrontTowHookWorld().clone().subtract(tPos).setY(0).length());
        final double restHitchDist = frontOffset + 1.05;
        final double minHitchDist = Math.max(2.8, frontOffset + 0.35);

        double nextX = tPos.getX();
        double nextZ = tPos.getZ();
        double nextYaw = trailer.getYaw();
        double signedRoll = 0.0;

        if (horizDist > 0.05) {
            double dirX = dx / horizDist;
            double dirZ = dz / horizDist;
            double targetX = nextX;
            double targetZ = nextZ;

            if (horizDist > restHitchDist) {
                double pull = Math.min(0.68, horizDist - restHitchDist);
                targetX += dirX * pull;
                targetZ += dirZ * pull;
            } else if (horizDist < minHitchDist) {
                double push = Math.min(0.28, (minHitchDist - horizDist) * 0.6);
                targetX -= dirX * push;
                targetZ -= dirZ * push;
            }

            double stepX = targetX - tPos.getX();
            double stepZ = targetZ - tPos.getZ();
            double stepLen = Math.hypot(stepX, stepZ);
            if (stepLen > 0.002) {
                Vector moveDir = new Vector(stepX / stepLen, 0.0, stepZ / stepLen);
                Vector moveRight = new Vector(-moveDir.getZ(), 0.0, moveDir.getX());
                Vector candidate = new Vector(targetX, tPos.getY(), targetZ);
                boolean blocked = TankPhysics.resolveWallCollision(
                        world, candidate, moveDir, moveRight, stepLen, config.breakFragileBlocks
                );
                if (!blocked) {
                    nextX = targetX;
                    nextZ = targetZ;
                    double yawToHitch = Math.atan2(-dirX, dirZ);
                    double yawDiff = normalizeYaw(yawToHitch - trailer.getYaw());
                    double steerScale = Math.min(1.0, stepLen * 3.5);
                    nextYaw = normalizeYaw(trailer.getYaw() + yawDiff * 0.14 * steerScale);

                    Vector trFwd = new Vector(-Math.sin(nextYaw), 0.0, Math.cos(nextYaw));
                    double dotFwd = moveDir.getX() * trFwd.getX() + moveDir.getZ() * trFwd.getZ();
                    signedRoll = stepLen * (Math.abs(dotFwd) > 0.2 ? Math.signum(dotFwd) : 1.0);
                }
            }
        }

        trailer.applyTowStep(nextX, nextZ, nextYaw, signedRoll);

        if (Math.abs(signedRoll) > 0.04 && tickCount % 3 == 0 && trailer.isDestroyed()) {
            world.spawnParticle(Particle.SMOKE, nextX, trailer.getPos().getY() + 0.25, nextZ, 2, 0.9, 0.1, 0.9, 0.01);
        }

        updateVisuals(world, displaysHolder, tractor.getId(), rearHitch, trailer.getFrontTowHookWorld());
        return true;
    }

    public static void updateVisuals(World world, ItemDisplay[] displays, Vector hookA, Vector hookB) {
        updateVisuals(world, displays, null, hookA, hookB);
    }

    public static void updateVisuals(World world, ItemDisplay[] displays, UUID tractorId, Vector hookA, Vector hookB) {
        if (displays[0] == null || !displays[0].isValid()) {
            clearDisplays(displays);
            ItemStack segItem = new ItemStack(Material.PAPER);
            ItemMeta meta = segItem.getItemMeta();
            meta.setItemModel(new NamespacedKey("sunspire", "tow_segment"));
            segItem.setItemMeta(meta);
            Location spawnLoc = hookA.toLocation(world);
            for (int i = 0; i < displays.length; i++) {
                displays[i] = world.spawn(spawnLoc, ItemDisplay.class, d -> {
                    d.setItemStack(segItem);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    d.setDisplayWidth(3.0f);
                    d.setDisplayHeight(3.0f);
                    d.setTeleportDuration(1);
                    d.setInterpolationDuration(1);
                    d.setInterpolationDelay(0);
                    d.setPersistent(false);
                    if (tractorId != null) {
                        VehicleTags.tagPart(d, tractorId);
                    }
                });
            }
        }

        double span = hookA.distance(hookB);
        double sag = span < 1.2 ? 0.30 : (span < 1.8 ? 0.14 : 0.04);

        Vector prevPt = hookA;
        for (int i = 0; i < displays.length; i++) {
            double t1 = (i + 1) / (double) displays.length;
            Vector nextPt = hookA.clone().multiply(1.0 - t1).add(hookB.clone().multiply(t1));
            nextPt.setY(nextPt.getY() - sag * 4.0 * t1 * (1.0 - t1));

            Vector mid = prevPt.clone().add(nextPt).multiply(0.5);
            Vector delta = nextPt.clone().subtract(prevPt);
            float len = Math.max(0.08f, (float) delta.length() + 0.04f);

            ItemDisplay seg = displays[i];
            if (seg != null && seg.isValid()) {
                seg.teleport(mid.toLocation(world));
                Vector3f dir = new Vector3f((float) delta.getX(), (float) delta.getY(), (float) delta.getZ());
                if (dir.lengthSquared() < 1e-6f) dir.set(0, 0, 1);
                dir.normalize();
                Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), dir);
                seg.setInterpolationDelay(0);
                seg.setTransformation(new Transformation(new Vector3f(), q, new Vector3f(1.0f, 1.0f, len), new Quaternionf()));
            }
            prevPt = nextPt;
        }
    }

    public static void clearDisplays(ItemDisplay[] displays) {
        if (displays == null) return;
        for (int i = 0; i < displays.length; i++) {
            if (displays[i] != null && displays[i].isValid()) {
                displays[i].remove();
            }
            displays[i] = null;
        }
    }

    private static double normalizeYaw(double a) {
        while (a > Math.PI) a -= 2.0 * Math.PI;
        while (a < -Math.PI) a += 2.0 * Math.PI;
        return a;
    }
}
