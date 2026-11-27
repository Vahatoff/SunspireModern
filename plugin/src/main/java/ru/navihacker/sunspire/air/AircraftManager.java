package ru.navihacker.sunspire.air;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import ru.navihacker.sunspire.tank.ProjectileSystem;
import ru.navihacker.sunspire.tank.TankConfig;
import ru.navihacker.sunspire.tank.TankManager;
import ru.navihacker.sunspire.tank.VehicleStorage;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Lifecycle manager for all active and downed aircraft.
 */
public final class AircraftManager {

    private final AircraftConfig airConfig;
    private final TankConfig tankConfig;
    private final ProjectileSystem projectiles;
    private final TankManager tankManager;
    private final List<AircraftEntity> aircraftList = new ArrayList<>();
    private VehicleStorage vehicleStorage;

    public AircraftManager(AircraftConfig airConfig, TankConfig tankConfig, TankManager tankManager) {
        this.airConfig = airConfig;
        this.tankConfig = tankConfig;
        this.tankManager = tankManager;
        this.projectiles = tankManager.getProjectiles();
    }

    public AircraftConfig getAirConfig() {
        return airConfig;
    }

    public void setVehicleStorage(VehicleStorage vehicleStorage) {
        this.vehicleStorage = vehicleStorage;
    }

    public AircraftEntity spawnAircraft(Location loc, AircraftType type) {
        AircraftEntity ac = new AircraftEntity(loc, type, airConfig, tankConfig, projectiles);
        aircraftList.add(ac);
        if (vehicleStorage != null) vehicleStorage.markDirty();
        return ac;
    }

    public AircraftEntity restoreAircraft(VehicleStorage.VehicleSnapshot snapshot) {
        if (snapshot == null) return null;
        AircraftEntity existing = findById(snapshot.id());
        if (existing != null) return existing;
        AircraftType type = AircraftType.fromInput(snapshot.typeId());
        Location loc = snapshot.toLocation();
        if (type == null || loc == null) return null;
        AircraftEntity ac = new AircraftEntity(snapshot.id(), loc, type, airConfig, tankConfig, projectiles, snapshot);
        aircraftList.add(ac);
        return ac;
    }

    public void hibernateRemove(AircraftEntity ac) {
        if (ac == null) return;
        ac.remove();
        aircraftList.remove(ac);
    }

    public void tick() {
        Iterator<AircraftEntity> it = aircraftList.iterator();
        while (it.hasNext()) {
            AircraftEntity ac = it.next();
            if (ac.isRemoved()) {
                it.remove();
                if (vehicleStorage != null) vehicleStorage.markDirty();
            }
        }

        for (AircraftEntity ac : aircraftList) {
            if (ac.getTowingTarget() != null) {
                if (!ac.stepTowingAsTractor()) {
                    tankManager.detachTow(ac, null);
                }
            }
        }

        for (AircraftEntity ac : aircraftList) {
            if (!ac.isRemoved()) {
                ac.tick();
            }
        }
    }

    public AircraftEntity findById(UUID id) {
        if (id == null) return null;
        for (AircraftEntity ac : aircraftList) {
            if (!ac.isRemoved() && ac.getId().equals(id)) {
                return ac;
            }
        }
        return null;
    }

    public AircraftEntity findByEntity(UUID entityId) {
        for (AircraftEntity ac : aircraftList) {
            if (!ac.isRemoved() && ac.ownsEntity(entityId)) {
                return ac;
            }
        }
        return null;
    }

    public AircraftEntity findByPilot(Player player) {
        for (AircraftEntity ac : aircraftList) {
            if (!ac.isRemoved() && player.equals(ac.getPilot())) {
                return ac;
            }
        }
        return null;
    }

    public AircraftEntity findNearest(Location loc, double maxDistance, boolean includeDestroyed) {
        if (loc == null || loc.getWorld() == null) return null;
        double bestSq = maxDistance * maxDistance;
        AircraftEntity best = null;
        for (AircraftEntity ac : aircraftList) {
            if (ac.isRemoved()) continue;
            if (!includeDestroyed && ac.isDestroyed()) continue;
            if (!loc.getWorld().equals(ac.getCenterLocation().getWorld())) continue;
            double dSq = ac.getCenterLocation().distanceSquared(loc);
            if (dSq < bestSq) {
                bestSq = dSq;
                best = ac;
            }
        }
        return best;
    }

    public AircraftEntity findHitAircraft(World world, Vector point, Set<UUID> ignoredIds) {
        if (world == null || point == null) return null;
        for (AircraftEntity ac : aircraftList) {
            if (ac.isRemoved() || ac.ownsAny(ignoredIds)) continue;
            Location loc = ac.getCenterLocation();
            if (loc.getWorld() == null || !loc.getWorld().equals(world)) continue;
            if (ac.containsAirframePoint(point)) {
                return ac;
            }
        }
        return null;
    }

    public void damageAircraftFromBlast(Location center, double maxDamage, double radius, UUID directHitId) {
        if (center == null || center.getWorld() == null || maxDamage <= 0.0 || radius <= 0.0) return;
        Vector cVec = center.toVector();
        for (AircraftEntity ac : new ArrayList<>(aircraftList)) {
            if (ac.isRemoved() || ac.isDestroyed()) continue;
            Location loc = ac.getCenterLocation();
            if (loc.getWorld() == null || !loc.getWorld().equals(center.getWorld())) continue;
            double dist = (directHitId != null && ac.getId().equals(directHitId))
                    ? 0.0
                    : loc.toVector().add(new Vector(0.0, 1.2, 0.0)).distance(cVec);
            if (dist > radius) continue;
            double factor = 1.0 - 0.65 * (dist / radius);
            ac.applyDamage(maxDamage * factor, center);
        }
    }

    public int removeNearest(Location loc, double maxDistance) {
        AircraftEntity best = findNearest(loc, maxDistance, true);
        if (best != null) {
            best.remove();
            aircraftList.remove(best);
            if (vehicleStorage != null) vehicleStorage.markDirty();
            return 1;
        }
        return 0;
    }

    public int removeAll() {
        int count = aircraftList.size();
        for (AircraftEntity ac : aircraftList) {
            ac.remove();
        }
        aircraftList.clear();
        return count;
    }

    public List<AircraftEntity> getAll() {
        return List.copyOf(aircraftList);
    }
}
