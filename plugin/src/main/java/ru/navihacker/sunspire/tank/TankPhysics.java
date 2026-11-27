package ru.navihacker.sunspire.tank;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Set;
import java.util.UUID;

/**
 * Multi-point track suspension, cliff-edge & terrain contact sampling,
 * wall/side collision, fragile block crushing, and entity ramming physics.
 */
public final class TankPhysics {

    public static final double[] CONTACT_LZ = {2.55, 1.275, 0.0, -1.275, -2.55};
    public static final double[] CONTACT_LX = {1.45, 0.0, -1.45}; // +X = left (-right), -X = right (+right)
    private static final double PIVOT_Y = 1.0;

    private TankPhysics() {
    }

    public static final class SuspensionSample {
        public final double fl, fr, rl, rr;
        public final double targetY;
        public final double targetPitchRad;
        public final double targetRollRad;

        public SuspensionSample(double fl, double fr, double rl, double rr, double targetY, double targetPitchRad, double targetRollRad) {
            this.fl = fl;
            this.fr = fr;
            this.rl = rl;
            this.rr = rr;
            this.targetY = targetY;
            this.targetPitchRad = targetPitchRad;
            this.targetRollRad = targetRollRad;
        }
    }

    public static void sampleContactGrid(
            World world,
            Vector pos,
            Vector forward,
            Vector right,
            double hullPitch,
            double hullRoll,
            double velY,
            double[] out15
    ) {
        double cosP = Math.cos(hullPitch);
        double sinP = Math.sin(hullPitch);
        double cosR = Math.cos(hullRoll);
        double sinR = Math.sin(hullRoll);
        double maxStepUp = velY < -0.15 ? 0.35 : 1.15;

        int idx = 0;
        for (int iz = 0; iz < CONTACT_LZ.length; iz++) {
            double lz = CONTACT_LZ[iz];
            for (int ix = 0; ix < CONTACT_LX.length; ix++) {
                double lx = CONTACT_LX[ix]; // +lx = left = -right
                double wx = pos.getX() + forward.getX() * lz - right.getX() * lx;
                double wz = pos.getZ() + forward.getZ() * lz - right.getZ() * lx;
                double pointY = pos.getY() + PIVOT_Y + (-PIVOT_Y * cosR + lx * sinR) * cosP + lz * sinP;
                double refY = Math.max(pos.getY() - 0.45, pointY);
                out15[idx++] = findGroundYOrNan(world, wx, refY, wz, 28.0, maxStepUp);
            }
        }
    }

    public static SuspensionSample sampleFourCorners(
            World world,
            Vector pos,
            Vector forward,
            Vector right,
            double halfLen,
            double halfWidth
    ) {
        double flRaw = findGroundYOrNan(world, pos.getX() + forward.getX() * halfLen - right.getX() * halfWidth, pos.getY(), pos.getZ() + forward.getZ() * halfLen - right.getZ() * halfWidth, 24.0, 1.15);
        double frRaw = findGroundYOrNan(world, pos.getX() + forward.getX() * halfLen + right.getX() * halfWidth, pos.getY(), pos.getZ() + forward.getZ() * halfLen + right.getZ() * halfWidth, 24.0, 1.15);
        double rlRaw = findGroundYOrNan(world, pos.getX() - forward.getX() * halfLen - right.getX() * halfWidth, pos.getY(), pos.getZ() - forward.getZ() * halfLen - right.getZ() * halfWidth, 24.0, 1.15);
        double rrRaw = findGroundYOrNan(world, pos.getX() - forward.getX() * halfLen + right.getX() * halfWidth, pos.getY(), pos.getZ() - forward.getZ() * halfLen + right.getZ() * halfWidth, 24.0, 1.15);
        double centerRaw = findGroundYOrNan(world, pos.getX(), pos.getY(), pos.getZ(), 24.0, 1.15);

        double[] all = {flRaw, frRaw, rlRaw, rrRaw, centerRaw};
        double maxY = Double.NEGATIVE_INFINITY;
        for (double v : all) {
            if (!Double.isNaN(v) && v > maxY) {
                maxY = v;
            }
        }
        if (maxY == Double.NEGATIVE_INFINITY) {
            double fallback = pos.getY() - 24.0;
            return new SuspensionSample(fallback, fallback, fallback, fallback, fallback, 0.0, 0.0);
        }

        // Only average points near the supporting surface so a corner over a cliff never pulls the vehicle underground
        double sumSupport = 0.0;
        int supportCount = 0;
        for (double v : all) {
            if (!Double.isNaN(v) && v >= maxY - 1.8) {
                sumSupport += v;
                supportCount++;
            }
        }
        double targetY = supportCount > 0 ? (sumSupport / supportCount) : maxY;
        if (!Double.isNaN(centerRaw) && centerRaw >= maxY - 1.8) {
            targetY = Math.max(targetY, centerRaw - 0.12);
        }

        double floorClamp = maxY - 2.2;
        double fl = Double.isNaN(flRaw) ? targetY : Math.max(floorClamp, flRaw);
        double fr = Double.isNaN(frRaw) ? targetY : Math.max(floorClamp, frRaw);
        double rl = Double.isNaN(rlRaw) ? targetY : Math.max(floorClamp, rlRaw);
        double rr = Double.isNaN(rrRaw) ? targetY : Math.max(floorClamp, rrRaw);

        double frontAvg = (fl + fr) * 0.5;
        double rearAvg = (rl + rr) * 0.5;
        double leftAvg = (fl + rl) * 0.5;
        double rightAvg = (fr + rr) * 0.5;

        double pitch = Math.atan2(frontAvg - rearAvg, halfLen * 2.0);
        double roll = Math.atan2(leftAvg - rightAvg, halfWidth * 2.0);

        double maxAngle = Math.toRadians(28.0);
        pitch = Math.max(-maxAngle, Math.min(maxAngle, pitch));
        roll = Math.max(-maxAngle, Math.min(maxAngle, roll));

        return new SuspensionSample(fl, fr, rl, rr, targetY, pitch, roll);
    }

    public static double findSurfaceY(World world, double x, double refY, double z, double maxDepth) {
        double y = findGroundYOrNan(world, x, refY, z, maxDepth, 1.15);
        return Double.isNaN(y) ? refY : y;
    }

    private static boolean isSolidSurfaceBlock(Block b) {
        return !b.isPassable() && !b.isLiquid() && !isFragile(b.getType());
    }

    private static double findGroundYOrNan(World world, double x, double refY, double z, double maxDepth, double maxStepUp) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int refBlockY = (int) Math.floor(refY);

        // If the column at vehicle track height is a vertical wall (solid at refY AND solid above it), do not treat as floor
        if (isSolidSurfaceBlock(world.getBlockAt(bx, refBlockY, bz))
                && isSolidSurfaceBlock(world.getBlockAt(bx, refBlockY + 1, bz))) {
            return Double.NaN;
        }

        int startY = (int) Math.floor(refY + maxStepUp);
        int minY = Math.max(world.getMinHeight(), (int) Math.floor(refY - maxDepth));

        for (int y = startY; y >= minY; y--) {
            Block b = world.getBlockAt(bx, y, bz);
            if (!isSolidSurfaceBlock(b)) continue;
            // Require open/non-solid space directly above so sides of tall walls/overhangs are skipped
            if (isSolidSurfaceBlock(world.getBlockAt(bx, y + 1, bz))) continue;

            BoundingBox box = b.getBoundingBox();
            double topY = box.getVolume() > 0 ? box.getMaxY() : (y + 1.0);
            if (topY > refY + maxStepUp + 0.08) continue;
            return topY;
        }
        return refY - maxDepth;
    }

    public static boolean checkFlightObstacle(World world, Vector pos, Vector dir3d, Vector right, double speed, boolean breakFragile) {
        double reach = Math.max(4.5, speed + 3.2);
        for (double side : new double[]{-2.2, 0.0, 2.2}) {
            Vector check = pos.clone()
                    .add(new Vector(0.0, 1.2, 0.0))
                    .add(dir3d.clone().multiply(reach))
                    .add(right.clone().multiply(side));
            int bx = (int) Math.floor(check.getX());
            int by = (int) Math.floor(check.getY());
            int bz = (int) Math.floor(check.getZ());
            Block b = world.getBlockAt(bx, by, bz);
            if (b.isPassable() || b.isLiquid()) continue;
            if (breakFragile && isFragile(b.getType())) {
                b.breakNaturally();
                continue;
            }
            return true;
        }
        return false;
    }

    public static boolean resolveWallCollision(
            World world,
            Vector nextPos,
            Vector forward,
            Vector right,
            double speed,
            boolean breakFragile
    ) {
        return resolveWallCollision(world, nextPos, forward, right, speed, breakFragile, false);
    }

    public static boolean resolveWallCollision(
            World world,
            Vector nextPos,
            Vector forward,
            Vector right,
            double speed,
            boolean breakFragile,
            boolean airborne
    ) {
        if (Math.abs(speed) < 0.008) {
            return false;
        }
        double dirSign = speed >= 0 ? 1.0 : -1.0;
        double checkDist = 3.25;
        int minDy = airborne ? 0 : 1;

        for (double side : new double[]{-1.35, 0.0, 1.35}) {
            double cx = nextPos.getX() + forward.getX() * (checkDist * dirSign) + right.getX() * side;
            double cz = nextPos.getZ() + forward.getZ() * (checkDist * dirSign) + right.getZ() * side;
            int bx = (int) Math.floor(cx);
            int bz = (int) Math.floor(cz);

            for (int dy = minDy; dy <= 2; dy++) {
                int by = (int) Math.floor(nextPos.getY() + 0.35 + dy);
                Block b = world.getBlockAt(bx, by, bz);
                if (b.isPassable() || b.isLiquid()) continue;

                if (breakFragile && isFragile(b.getType())) {
                    b.breakNaturally();
                    world.playSound(b.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.7f, 0.9f);
                } else {
                    BoundingBox box = b.getBoundingBox();
                    double topY = box.getVolume() > 0 ? box.getMaxY() : (by + 1.0);
                    if (airborne || topY > nextPos.getY() + 1.18) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static boolean isSideBlocked(
            World world,
            Vector pos,
            Vector forward,
            Vector right,
            double sideSign,
            boolean breakFragile
    ) {
        double sideDist = 1.75 * sideSign;
        for (double lz : new double[]{-2.1, 0.0, 2.1}) {
            double cx = pos.getX() + forward.getX() * lz + right.getX() * sideDist;
            double cz = pos.getZ() + forward.getZ() * lz + right.getZ() * sideDist;
            int bx = (int) Math.floor(cx);
            int bz = (int) Math.floor(cz);

            for (int dy = 1; dy <= 2; dy++) {
                int by = (int) Math.floor(pos.getY() + 0.35 + dy);
                Block b = world.getBlockAt(bx, by, bz);
                if (b.isPassable() || b.isLiquid()) continue;

                if (breakFragile && isFragile(b.getType())) {
                    b.breakNaturally();
                    world.playSound(b.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.7f, 0.9f);
                } else {
                    BoundingBox box = b.getBoundingBox();
                    double topY = box.getVolume() > 0 ? box.getMaxY() : (by + 1.0);
                    if (topY > pos.getY() + 1.18) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static void handleRamming(
            World world,
            Vector pos,
            Vector forward,
            double speed,
            double baseDamage,
            Set<UUID> immuneIds,
            org.bukkit.entity.Player attacker
    ) {
        if (Math.abs(speed) < 0.14) return;
        for (Entity e : world.getNearbyEntities(pos.toLocation(world), 2.3, 1.8, 2.3)) {
            if (!(e instanceof LivingEntity living)) continue;
            if (immuneIds.contains(e.getUniqueId())) continue;
            if (e.getVehicle() != null && immuneIds.contains(e.getVehicle().getUniqueId())) continue;

            Vector knock = e.getLocation().toVector().subtract(pos).setY(0.35);
            if (knock.lengthSquared() < 0.01) {
                knock = forward.clone().setY(0.35);
            } else {
                knock.normalize().multiply(0.9 + Math.abs(speed) * 1.4).setY(0.42);
            }
            e.setVelocity(knock);
            double dmg = baseDamage * Math.min(1.5, Math.abs(speed) / 0.35);
            if (attacker != null && attacker.isOnline()) {
                living.damage(dmg, attacker);
            } else {
                living.damage(dmg);
            }
        }
    }

    private static boolean isFragile(Material m) {
        return Tag.LEAVES.isTagged(m)
                || Tag.FENCES.isTagged(m)
                || Tag.FENCE_GATES.isTagged(m)
                || Tag.FLOWERS.isTagged(m)
                || Tag.CROPS.isTagged(m)
                || m == Material.GLASS
                || m == Material.GLASS_PANE
                || m == Material.TINTED_GLASS
                || m == Material.SNOW
                || m == Material.BAMBOO
                || m == Material.SUGAR_CANE;
    }
}
