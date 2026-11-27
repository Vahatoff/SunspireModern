package ru.navihacker.sunspire.tank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.LootContext;
import org.bukkit.loot.LootTable;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import ru.navihacker.sunspire.air.AircraftType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * PersistentDataContainer tags and orphan-cleanup helpers for multi-entity vehicles.
 */
public final class VehicleTags {

    public static final NamespacedKey VEHICLE_ID_KEY = new NamespacedKey("sunspire", "vehicle_id");
    public static final NamespacedKey VEHICLE_COLLIDER_KEY = new NamespacedKey("sunspire", "vehicle_collider");
    private static final LootTable EMPTY_LOOT_TABLE = new LootTable() {
        private final NamespacedKey key = NamespacedKey.minecraft("empty");

        @Override
        public Collection<ItemStack> populateLoot(Random random, LootContext context) {
            return List.of();
        }

        @Override
        public void fillInventory(Inventory inventory, Random random, LootContext context) {
        }

        @Override
        public NamespacedKey getKey() {
            return key;
        }
    };

    private static final Set<String> LEGACY_SEAT_NAMES = new HashSet<>();
    private static final List<String> LEGACY_MOUNT_PREFIXES = new ArrayList<>();

    static {
        for (TankType type : TankType.values()) {
            LEGACY_SEAT_NAMES.add(type.id + "_Driver");
            LEGACY_SEAT_NAMES.add(type.id + "_Gunner");
            LEGACY_MOUNT_PREFIXES.add(type.id + "_ColMount_");
        }
        for (AircraftType type : AircraftType.values()) {
            LEGACY_SEAT_NAMES.add(type.id + "_Pilot");
            LEGACY_MOUNT_PREFIXES.add(type.id + "_ColMount_");
        }
    }

    private VehicleTags() {
    }

    public static void tagPart(Entity entity, UUID vehicleId) {
        if (entity == null || vehicleId == null) return;
        entity.setPersistent(false);
        entity.getPersistentDataContainer().set(VEHICLE_ID_KEY, PersistentDataType.STRING, vehicleId.toString());
    }

    public static void tagCollider(Shulker shulker, UUID vehicleId) {
        if (shulker == null) return;
        tagPart(shulker, vehicleId);
        shulker.getPersistentDataContainer().set(VEHICLE_COLLIDER_KEY, PersistentDataType.BYTE, (byte) 1);
        LootTable empty = Bukkit.getLootTable(NamespacedKey.minecraft("empty"));
        shulker.setLootTable(empty != null ? empty : EMPTY_LOOT_TABLE);
    }

    public static UUID getVehicleId(Entity entity) {
        if (entity == null) return null;
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        String raw = pdc.get(VEHICLE_ID_KEY, PersistentDataType.STRING);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static boolean isCollider(Entity entity) {
        if (entity == null) return false;
        Byte val = entity.getPersistentDataContainer().get(VEHICLE_COLLIDER_KEY, PersistentDataType.BYTE);
        return val != null && val == (byte) 1;
    }

    public static boolean isLegacyVehicleArmorStand(Entity entity) {
        if (!(entity instanceof ArmorStand stand)) return false;
        Component comp = stand.customName();
        if (comp == null) return false;
        String name = PlainTextComponentSerializer.plainText().serialize(comp);
        if (LEGACY_SEAT_NAMES.contains(name)) return true;
        for (String prefix : LEGACY_MOUNT_PREFIXES) {
            if (name.startsWith(prefix)) return true;
        }
        return false;
    }

    public static boolean isProtectedVehicleEntity(Entity entity) {
        if (entity == null || entity instanceof Player) return false;
        if (isCollider(entity) || getVehicleId(entity) != null || isLegacyVehicleArmorStand(entity)) {
            return true;
        }
        if (entity instanceof Shulker shulker && shulker.getVehicle() instanceof ArmorStand mount) {
            return isLegacyVehicleArmorStand(mount) || getVehicleId(mount) != null;
        }
        return false;
    }

    /**
     * Removes any tagged or legacy vehicle entities that do not belong to a live controller entity set.
     */
    public static int purgeOrphanVehicleEntities(
            Collection<? extends Entity> entities,
            Predicate<UUID> isKnownActiveVehicle,
            Predicate<UUID> isKnownActiveEntity
    ) {
        if (entities == null || entities.isEmpty()) return 0;
        int removedCount = 0;
        for (Entity entity : new ArrayList<>(entities)) {
            if (entity == null || entity instanceof Player || !entity.isValid()) continue;
            UUID entityId = entity.getUniqueId();
            if (isKnownActiveEntity.test(entityId)) continue;

            UUID ownerVehicle = getVehicleId(entity);
            boolean shouldRemove = false;
            if (ownerVehicle != null) {
                // Even if the controller exists, an unreferenced entity with its tag is a stale duplicate.
                shouldRemove = !isKnownActiveVehicle.test(ownerVehicle) || !isKnownActiveEntity.test(entityId);
            } else if (isCollider(entity) || isLegacyVehicleArmorStand(entity)) {
                shouldRemove = true;
            } else if (entity instanceof Shulker shulker
                    && shulker.getVehicle() instanceof ArmorStand mount
                    && isLegacyVehicleArmorStand(mount)
                    && !isKnownActiveEntity.test(mount.getUniqueId())) {
                shouldRemove = true;
            }

            if (shouldRemove) {
                for (Entity passenger : new ArrayList<>(entity.getPassengers())) {
                    if (passenger instanceof Player) {
                        entity.removePassenger(passenger);
                    } else if (!isKnownActiveEntity.test(passenger.getUniqueId())) {
                        passenger.remove();
                        removedCount++;
                    }
                }
                entity.remove();
                removedCount++;
            }
        }
        return removedCount;
    }
}
