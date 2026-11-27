package ru.navihacker.sunspire.compat;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftType;
import ru.navihacker.sunspire.tank.TankEntity;
import ru.navihacker.sunspire.tank.TankManager;
import ru.navihacker.sunspire.tank.TankType;

import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Unified compatibility manager for MythicMobs, ModelEngine, ItemsAdder, and Nexo.
 */
public final class CompatManager {

    public enum ItemRole {
        NONE(null, null),
        SHELL(null, null),
        ARTILLERY_SHELL(null, null),
        FUEL(null, null),
        SMOKE(null, null),
        TOW_CABLE(null, null),
        ROCKET(null, null),
        AIRCRAFT_AMMO(null, null),
        FLARE(null, null),
        TANK_T90M(TankType.T90M, null),
        TANK_LEOPARD2A6M(TankType.LEOPARD_2A6M, null),
        TANK_M1A1(TankType.M1A1, null),
        TANK_RAAMSAGOL(TankType.RAAM_SAGOL, null),
        TANK_GEPARD(TankType.GEPARD, null),
        TANK_TUNGUSKA(TankType.TUNGUSKA, null),
        TANK_PALADIN(TankType.PALADIN, null),
        TANK_KOALITSIYA(TankType.KOALITSIYA, null),
        PLANE_SU57(null, AircraftType.SU57),
        PLANE_SU25(null, AircraftType.SU25),
        PLANE_F35A(null, AircraftType.F35A),
        PLANE_A10C(null, AircraftType.A10C);

        public final TankType tankType;
        public final AircraftType aircraftType;

        ItemRole(TankType tankType, AircraftType aircraftType) {
            this.tankType = tankType;
            this.aircraftType = aircraftType;
        }

        public static ItemRole forTank(TankType type) {
            return switch (type) {
                case T90M -> TANK_T90M;
                case LEOPARD_2A6M -> TANK_LEOPARD2A6M;
                case M1A1 -> TANK_M1A1;
                case RAAM_SAGOL -> TANK_RAAMSAGOL;
                case GEPARD -> TANK_GEPARD;
                case TUNGUSKA -> TANK_TUNGUSKA;
                case PALADIN -> TANK_PALADIN;
                case KOALITSIYA -> TANK_KOALITSIYA;
            };
        }

        public static ItemRole forAircraft(AircraftType type) {
            return switch (type) {
                case SU57 -> PLANE_SU57;
                case SU25 -> PLANE_SU25;
                case F35A -> PLANE_F35A;
                case A10C -> PLANE_A10C;
            };
        }
    }

    private final Map<String, ItemRole> itemsAdderIds = new HashMap<>();
    private final Map<String, ItemRole> nexoIds = new HashMap<>();
    private final Map<String, ItemRole> mythicIds = new HashMap<>();

    private ItemsAdderBridge itemsAdder;
    private NexoBridge nexo;
    private ModelEngineBridge modelEngine;
    private MythicMobsBridge mythicMobs;

    public void init(JavaPlugin plugin, TankManager manager) {
        Logger log = plugin.getLogger();
        PluginManager pm = Bukkit.getPluginManager();

        loadMappings(plugin.getConfig().getConfigurationSection("compat.itemsadder"), itemsAdderIds);
        loadMappings(plugin.getConfig().getConfigurationSection("compat.nexo"), nexoIds);
        loadMappings(plugin.getConfig().getConfigurationSection("compat.mythicmobs"), mythicIds);

        if (pm.isPluginEnabled("ItemsAdder")) {
            try {
                this.itemsAdder = new ItemsAdderBridge();
                log.info("[Compat] ItemsAdder detected & hooked.");
            } catch (Throwable t) {
                log.warning("[Compat] Failed to hook ItemsAdder: " + t.getMessage());
            }
        }
        if (pm.isPluginEnabled("Nexo")) {
            try {
                this.nexo = new NexoBridge();
                log.info("[Compat] Nexo detected & hooked.");
            } catch (Throwable t) {
                log.warning("[Compat] Failed to hook Nexo: " + t.getMessage());
            }
        }
        if (pm.isPluginEnabled("ModelEngine")) {
            try {
                this.modelEngine = new ModelEngineBridge();
                log.info("[Compat] ModelEngine detected & hooked.");
            } catch (Throwable t) {
                log.warning("[Compat] Failed to hook ModelEngine: " + t.getMessage());
            }
        }
        if (pm.isPluginEnabled("MythicMobs")) {
            try {
                this.mythicMobs = new MythicMobsBridge(manager);
                pm.registerEvents(mythicMobs, plugin);
                log.info("[Compat] MythicMobs detected & custom mechanics/conditions registered.");
            } catch (Throwable t) {
                log.warning("[Compat] Failed to hook MythicMobs: " + t.getMessage());
            }
        }
    }

    private static void loadMappings(ConfigurationSection sec, Map<String, ItemRole> target) {
        if (sec == null) return;
        putIfPresent(sec, "shell", ItemRole.SHELL, target);
        putIfPresent(sec, "artillery_shell", ItemRole.ARTILLERY_SHELL, target);
        putIfPresent(sec, "fuel", ItemRole.FUEL, target);
        putIfPresent(sec, "smoke", ItemRole.SMOKE, target);
        putIfPresent(sec, "tow_cable", ItemRole.TOW_CABLE, target);
        putIfPresent(sec, "rocket_nur", ItemRole.ROCKET, target);
        putIfPresent(sec, "aircraft_ammo", ItemRole.AIRCRAFT_AMMO, target);
        putIfPresent(sec, "flare_cartridge", ItemRole.FLARE, target);
        putIfPresent(sec, "tank_t90m", ItemRole.TANK_T90M, target);
        putIfPresent(sec, "tank_leopard2a6m", ItemRole.TANK_LEOPARD2A6M, target);
        putIfPresent(sec, "tank_m1a1", ItemRole.TANK_M1A1, target);
        putIfPresent(sec, "tank_raamsagol", ItemRole.TANK_RAAMSAGOL, target);
        putIfPresent(sec, "tank_gepard", ItemRole.TANK_GEPARD, target);
        putIfPresent(sec, "tank_tunguska", ItemRole.TANK_TUNGUSKA, target);
        putIfPresent(sec, "tank_paladin", ItemRole.TANK_PALADIN, target);
        putIfPresent(sec, "tank_koalitsiya", ItemRole.TANK_KOALITSIYA, target);
        putIfPresent(sec, "plane_su57", ItemRole.PLANE_SU57, target);
        putIfPresent(sec, "plane_su25", ItemRole.PLANE_SU25, target);
        putIfPresent(sec, "plane_f35a", ItemRole.PLANE_F35A, target);
        putIfPresent(sec, "plane_a10c", ItemRole.PLANE_A10C, target);
    }

    private static void putIfPresent(ConfigurationSection sec, String key, ItemRole role, Map<String, ItemRole> target) {
        String val = sec.getString(key);
        if (val != null && !val.isBlank()) {
            target.put(val.trim(), role);
        }
    }

    public ItemRole identifyItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return ItemRole.NONE;

        ItemRole pdc = TankEntity.identifyPdcRole(item);
        if (pdc != ItemRole.NONE) return pdc;

        ItemRole airPdc = AircraftEntity.detectItemRole(item);
        if (airPdc != ItemRole.NONE) return airPdc;

        if (itemsAdder != null) {
            String iaId = itemsAdder.getNamespacedId(item);
            if (iaId != null) {
                ItemRole role = itemsAdderIds.get(iaId);
                if (role != null) return role;
            }
        }

        if (nexo != null) {
            String nexoId = nexo.getItemId(item);
            if (nexoId != null) {
                ItemRole role = nexoIds.get(nexoId);
                if (role != null) return role;
            }
        }

        if (mythicMobs != null) {
            String mmId = mythicMobs.getItemId(item);
            if (mmId != null) {
                ItemRole role = mythicIds.get(mmId);
                if (role != null) return role;
            }
        }

        // Vanilla fallback conveniences
        Material mat = item.getType();
        if (mat == Material.TNT || mat == Material.FIRE_CHARGE) return ItemRole.SHELL;
        if (mat == Material.GUNPOWDER) return ItemRole.SMOKE;

        return ItemRole.NONE;
    }

    public LivingEntity resolveTargetLivingEntity(Entity entity) {
        if (entity == null) return null;
        if (entity instanceof LivingEntity living) return living;
        if (modelEngine != null) {
            return modelEngine.resolveLivingEntity(entity);
        }
        return null;
    }

    public boolean isModelEngineHitbox(Entity entity) {
        return modelEngine != null && modelEngine.isModelEngineHitbox(entity);
    }
}
