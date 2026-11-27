package ru.navihacker.sunspire.tank;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftManager;
import ru.navihacker.sunspire.air.AircraftType;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Persists vehicles across chunk unloads and server restarts without leaving
 * vanilla persistent shulker/display entities baked into world chunk data.
 */
public final class VehicleStorage {

    public record ChunkKey(String worldName, int cx, int cz) {
    }

    public record VehicleSnapshot(
            UUID id,
            String kind,
            String typeId,
            String worldName,
            double x,
            double y,
            double z,
            double yaw,
            double hp,
            double fuel,
            boolean destroyed,
            int ammo,
            int smokeAmmo,
            int rockets,
            int cannonAmmo,
            int flares
    ) {
        public static VehicleSnapshot fromTank(TankEntity t) {
            Vector pos = t.getPos();
            return new VehicleSnapshot(
                    t.getId(),
                    "tank",
                    t.getType().id,
                    t.getWorld().getName(),
                    pos.getX(),
                    pos.getY(),
                    pos.getZ(),
                    t.getYaw(),
                    t.getHp(),
                    t.getFuel(),
                    t.isDestroyed(),
                    t.getAmmo(),
                    t.getSmokeAmmo(),
                    0,
                    0,
                    0
            );
        }

        public static VehicleSnapshot fromAircraft(AircraftEntity a) {
            Vector pos = a.getPos();
            return new VehicleSnapshot(
                    a.getId(),
                    "aircraft",
                    a.getType().id,
                    a.getWorld().getName(),
                    pos.getX(),
                    pos.getY(),
                    pos.getZ(),
                    a.getYaw(),
                    a.getHp(),
                    a.getFuel(),
                    a.isDestroyed(),
                    0,
                    0,
                    a.getRockets(),
                    a.getCannonAmmo(),
                    a.getFlares()
            );
        }

        public ChunkKey chunkKey() {
            return new ChunkKey(worldName, (int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
        }

        public Location toLocation() {
            World w = Bukkit.getWorld(worldName);
            if (w == null) return null;
            return new Location(w, x, y, z, (float) Math.toDegrees(yaw), 0.0f);
        }
    }

    private final Plugin plugin;
    private final TankManager tankManager;
    private final AircraftManager aircraftManager;
    private final File file;
    private final Map<UUID, VehicleSnapshot> hibernated = new LinkedHashMap<>();
    private final Map<ChunkKey, Set<UUID>> byChunk = new HashMap<>();
    private boolean dirty = false;
    private String lastSavedYaml = "";

    public VehicleStorage(Plugin plugin, TankManager tankManager, AircraftManager aircraftManager) {
        this.plugin = plugin;
        this.tankManager = tankManager;
        this.aircraftManager = aircraftManager;
        this.file = new File(plugin.getDataFolder(), "vehicles.yml");
    }

    public void markDirty() {
        this.dirty = true;
    }

    public boolean isDirty() {
        return dirty;
    }

    public int getHibernatedCount() {
        return hibernated.size();
    }

    public boolean hasHibernated(UUID id) {
        return hibernated.containsKey(id);
    }

    public Collection<VehicleSnapshot> getHibernatedSnapshots() {
        return List.copyOf(hibernated.values());
    }

    public void load() {
        hibernated.clear();
        byChunk.clear();
        if (!file.exists()) {
            dirty = false;
            return;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = cfg.getConfigurationSection("vehicles");
        if (sec == null) {
            dirty = false;
            return;
        }
        for (String key : sec.getKeys(false)) {
            ConfigurationSection s = sec.getConfigurationSection(key);
            if (s == null) continue;
            try {
                UUID id = UUID.fromString(key);
                String kind = s.getString("kind", "");
                String typeId = s.getString("type", "");
                String worldName = s.getString("world", "");
                if (worldName.isEmpty() || typeId.isEmpty()) continue;

                if ("tank".equalsIgnoreCase(kind)) {
                    if (TankType.fromInput(typeId) == null) {
                        plugin.getLogger().warning("Skipping unknown saved tank type '" + typeId + "' for " + key);
                        continue;
                    }
                } else if ("aircraft".equalsIgnoreCase(kind)) {
                    if (AircraftType.fromInput(typeId) == null) {
                        plugin.getLogger().warning("Skipping unknown saved aircraft type '" + typeId + "' for " + key);
                        continue;
                    }
                } else {
                    continue;
                }

                VehicleSnapshot snap = new VehicleSnapshot(
                        id,
                        kind.toLowerCase(Locale.ROOT),
                        typeId,
                        worldName,
                        s.getDouble("x"),
                        s.getDouble("y"),
                        s.getDouble("z"),
                        s.getDouble("yaw"),
                        s.getDouble("hp"),
                        s.getDouble("fuel"),
                        s.getBoolean("destroyed", false),
                        s.getInt("ammo"),
                        s.getInt("smokeAmmo"),
                        s.getInt("rockets"),
                        s.getInt("cannonAmmo"),
                        s.getInt("flares")
                );
                putHibernated(snap);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Skipping invalid saved vehicle key '" + key + "': " + ex.getMessage());
            }
        }
        dirty = false;
        lastSavedYaml = buildYamlString();
        plugin.getLogger().info("Loaded " + hibernated.size() + " persisted vehicles from vehicles.yml");
    }

    private void putHibernated(VehicleSnapshot snap) {
        VehicleSnapshot prev = hibernated.put(snap.id(), snap);
        if (prev != null) {
            removeChunkIndex(prev.chunkKey(), prev.id());
        }
        byChunk.computeIfAbsent(snap.chunkKey(), k -> new LinkedHashSet<>()).add(snap.id());
    }

    private void removeChunkIndex(ChunkKey key, UUID id) {
        Set<UUID> set = byChunk.get(key);
        if (set == null) return;
        set.remove(id);
        if (set.isEmpty()) {
            byChunk.remove(key);
        }
    }

    private boolean isActiveVehicleId(UUID id) {
        if (id == null) return false;
        return tankManager.findById(id) != null || aircraftManager.findById(id) != null;
    }

    private boolean isActiveEntityId(UUID entityId) {
        if (entityId == null) return false;
        return tankManager.findByEntity(entityId) != null || aircraftManager.findByEntity(entityId) != null;
    }

    /**
     * Hibernates all active vehicles whose center resides in the unloading chunk.
     */
    public int hibernateChunk(World world, int cx, int cz) {
        if (world == null) return 0;
        List<TankEntity> matchingTanks = new ArrayList<>();
        for (TankEntity t : tankManager.getAll()) {
            if (t.isRemoved() || !t.getWorld().equals(world)) continue;
            Vector pos = t.getPos();
            if ((pos.getBlockX() >> 4) == cx && (pos.getBlockZ() >> 4) == cz) {
                matchingTanks.add(t);
            }
        }
        List<AircraftEntity> matchingAir = new ArrayList<>();
        for (AircraftEntity a : aircraftManager.getAll()) {
            if (a.isRemoved() || !a.getWorld().equals(world)) continue;
            Vector pos = a.getPos();
            if ((pos.getBlockX() >> 4) == cx && (pos.getBlockZ() >> 4) == cz) {
                matchingAir.add(a);
            }
        }

        int count = 0;
        for (TankEntity t : matchingTanks) {
            putHibernated(VehicleSnapshot.fromTank(t));
            tankManager.hibernateRemove(t);
            count++;
        }
        for (AircraftEntity a : matchingAir) {
            putHibernated(VehicleSnapshot.fromAircraft(a));
            aircraftManager.hibernateRemove(a);
            count++;
        }

        if (count > 0) {
            dirty = true;
            saveAll();
        }
        return count;
    }

    /**
     * Purges any orphan/stale vehicle entities in the chunk and restores hibernated vehicles in that chunk.
     */
    public int restoreChunk(Chunk chunk) {
        return restoreChunk(chunk, null);
    }

    public int restoreChunk(Chunk chunk, Collection<? extends Entity> extraEntities) {
        if (chunk == null || chunk.getWorld() == null) return 0;
        if (extraEntities != null && !extraEntities.isEmpty()) {
            VehicleTags.purgeOrphanVehicleEntities(
                    extraEntities,
                    this::isActiveVehicleId,
                    this::isActiveEntityId
            );
        }
        VehicleTags.purgeOrphanVehicleEntities(
                Arrays.asList(chunk.getEntities()),
                this::isActiveVehicleId,
                this::isActiveEntityId
        );

        ChunkKey key = new ChunkKey(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
        Set<UUID> ids = byChunk.remove(key);
        if (ids == null || ids.isEmpty()) return 0;

        int restored = 0;
        for (UUID id : ids) {
            VehicleSnapshot snap = hibernated.remove(id);
            if (snap == null || isActiveVehicleId(id)) continue;
            if ("tank".equals(snap.kind())) {
                if (tankManager.restoreTank(snap) != null) {
                    restored++;
                }
            } else if ("aircraft".equals(snap.kind())) {
                if (aircraftManager.restoreAircraft(snap) != null) {
                    restored++;
                }
            }
        }
        if (restored > 0) {
            dirty = true;
        }
        return restored;
    }

    public void purgeAndRestoreLoadedChunks() {
        for (World world : Bukkit.getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                restoreChunk(chunk);
            }
        }
    }

    public void saveIfDirty() {
        if (!dirty && tankManager.getAll().isEmpty() && aircraftManager.getAll().isEmpty()) {
            return;
        }
        String yaml = buildYamlString();
        if (!dirty && yaml.equals(lastSavedYaml)) {
            return;
        }
        writeYamlAtomically(yaml);
    }

    public void saveAll() {
        writeYamlAtomically(buildYamlString());
    }

    private String buildYamlString() {
        Map<UUID, VehicleSnapshot> merged = new LinkedHashMap<>(hibernated);
        for (TankEntity t : tankManager.getAll()) {
            if (!t.isRemoved()) {
                merged.put(t.getId(), VehicleSnapshot.fromTank(t));
            }
        }
        for (AircraftEntity a : aircraftManager.getAll()) {
            if (!a.isRemoved()) {
                merged.put(a.getId(), VehicleSnapshot.fromAircraft(a));
            }
        }

        YamlConfiguration cfg = new YamlConfiguration();
        for (VehicleSnapshot snap : merged.values()) {
            String base = "vehicles." + snap.id();
            cfg.set(base + ".kind", snap.kind());
            cfg.set(base + ".type", snap.typeId());
            cfg.set(base + ".world", snap.worldName());
            cfg.set(base + ".x", snap.x());
            cfg.set(base + ".y", snap.y());
            cfg.set(base + ".z", snap.z());
            cfg.set(base + ".yaw", snap.yaw());
            cfg.set(base + ".hp", snap.hp());
            cfg.set(base + ".fuel", snap.fuel());
            cfg.set(base + ".destroyed", snap.destroyed());
            if ("tank".equals(snap.kind())) {
                cfg.set(base + ".ammo", snap.ammo());
                cfg.set(base + ".smokeAmmo", snap.smokeAmmo());
            } else {
                cfg.set(base + ".rockets", snap.rockets());
                cfg.set(base + ".cannonAmmo", snap.cannonAmmo());
                cfg.set(base + ".flares", snap.flares());
            }
        }
        return cfg.saveToString();
    }

    private void writeYamlAtomically(String yaml) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        Path target = file.toPath();
        Path tmp = target.resolveSibling(file.getName() + ".tmp");
        try {
            Files.writeString(tmp, yaml, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            lastSavedYaml = yaml;
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Failed to save vehicles.yml", ex);
        }
    }
}
