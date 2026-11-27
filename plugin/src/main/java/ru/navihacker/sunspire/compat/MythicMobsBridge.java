package ru.navihacker.sunspire.compat;

import io.lumine.mythic.api.adapters.AbstractEntity;
import io.lumine.mythic.api.adapters.AbstractLocation;
import io.lumine.mythic.api.config.MythicLineConfig;
import io.lumine.mythic.api.skills.ITargetedEntitySkill;
import io.lumine.mythic.api.skills.ITargetedLocationSkill;
import io.lumine.mythic.api.skills.SkillMetadata;
import io.lumine.mythic.api.skills.SkillResult;
import io.lumine.mythic.api.skills.conditions.IEntityCondition;
import io.lumine.mythic.api.skills.conditions.ILocationCondition;
import io.lumine.mythic.bukkit.BukkitAdapter;
import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.bukkit.events.MythicConditionLoadEvent;
import io.lumine.mythic.bukkit.events.MythicMechanicLoadEvent;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftManager;
import ru.navihacker.sunspire.air.AircraftType;
import ru.navihacker.sunspire.tank.TankEntity;
import ru.navihacker.sunspire.tank.TankManager;
import ru.navihacker.sunspire.tank.TankType;

import java.util.Locale;

/**
 * Registers custom MythicMobs mechanics/conditions and resolves Mythic items.
 * Mechanics:
 *   - sunspirespawntank{type=t90m} (alias: spawntank)
 *   - sunspiredamagetank{amount=45;radius=6} (alias: damagetank)
 *   - sunspirerefueltank{amount=400;radius=6} (alias: refueltank)
 *   - sunspirerepairtank{amount=50;radius=6} (alias: repairtank)
 * Conditions:
 *   - insunspiretank{type=any}
 *   - nearsunspiretank{radius=8}
 */
public final class MythicMobsBridge implements Listener {

    private final TankManager manager;

    public MythicMobsBridge(TankManager manager) {
        this.manager = manager;
    }

    public String getItemId(ItemStack item) {
        if (item == null) return null;
        try {
            return MythicBukkit.inst().getItemManager().getMythicTypeFromItem(item);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @EventHandler
    public void onMechanicLoad(MythicMechanicLoadEvent event) {
        String name = event.getMechanicName().toLowerCase(Locale.ROOT);
        MythicLineConfig cfg = event.getConfig();
        switch (name) {
            case "sunspirespawntank", "spawntank" -> {
                String rawType = cfg.getString(new String[]{"type", "t", "tank"}, "t90m");
                TankType parsed = TankType.fromInput(rawType);
                TankType tankType = parsed != null ? parsed : TankType.T90M;
                event.register((ITargetedLocationSkill) (SkillMetadata data, AbstractLocation target) -> {
                    Location loc = BukkitAdapter.adapt(target);
                    if (loc == null || loc.getWorld() == null) return SkillResult.INVALID_TARGET;
                    manager.spawnTank(loc, tankType);
                    return SkillResult.SUCCESS;
                });
            }
            case "sunspiredamagetank", "damagetank" -> {
                double amount = cfg.getDouble(new String[]{"amount", "a", "damage", "d"}, 40.0);
                double radius = cfg.getDouble(new String[]{"radius", "r"}, 6.0);
                event.register(new TankTargetedMechanic(manager, radius, (tank, loc) -> {
                    tank.applyExplosionDamage(amount, loc);
                    return true;
                }));
            }
            case "sunspirerefueltank", "refueltank" -> {
                double amount = cfg.getDouble(new String[]{"amount", "a", "fuel"}, 400.0);
                double radius = cfg.getDouble(new String[]{"radius", "r"}, 6.0);
                event.register(new TankTargetedMechanic(manager, radius, (tank, loc) -> tank.addFuel(amount, null) > 0.0));
            }
            case "sunspirerepairtank", "repairtank" -> {
                double amount = cfg.getDouble(new String[]{"amount", "a", "hp"}, 50.0);
                double radius = cfg.getDouble(new String[]{"radius", "r"}, 6.0);
                event.register(new TankTargetedMechanic(manager, radius, (tank, loc) -> tank.repair(amount) > 0.0));
            }
            case "sunspirespawnplane", "spawnplane" -> {
                String rawType = cfg.getString(new String[]{"type", "t", "plane"}, "su25");
                AircraftType parsed = AircraftType.fromInput(rawType);
                AircraftType planeType = parsed != null ? parsed : AircraftType.SU25;
                event.register((ITargetedLocationSkill) (SkillMetadata data, AbstractLocation target) -> {
                    Location loc = BukkitAdapter.adapt(target);
                    AircraftManager airMgr = manager.getAircraftManager();
                    if (loc == null || loc.getWorld() == null || airMgr == null) return SkillResult.INVALID_TARGET;
                    airMgr.spawnAircraft(loc, planeType);
                    return SkillResult.SUCCESS;
                });
            }
            case "sunspiredamageplane", "damageplane" -> {
                double amount = cfg.getDouble(new String[]{"amount", "a", "damage", "d"}, 40.0);
                double radius = cfg.getDouble(new String[]{"radius", "r"}, 10.0);
                event.register(new PlaneTargetedMechanic(manager, radius, (ac, loc) -> {
                    ac.applyDamage(amount, loc);
                    return true;
                }));
            }
            case "sunspirerefuelplane", "refuelplane" -> {
                double amount = cfg.getDouble(new String[]{"amount", "a", "fuel"}, 400.0);
                double radius = cfg.getDouble(new String[]{"radius", "r"}, 8.0);
                event.register(new PlaneTargetedMechanic(manager, radius, (ac, loc) -> ac.addFuel(amount, null) > 0.0));
            }
            default -> {
            }
        }
    }

    @EventHandler
    public void onConditionLoad(MythicConditionLoadEvent event) {
        String name = event.getConditionName().toLowerCase(Locale.ROOT);
        MythicLineConfig cfg = event.getConfig();
        switch (name) {
            case "insunspiretank", "intank" -> {
                String typeFilter = cfg.getString(new String[]{"type", "t"}, "any");
                TankType reqType = typeFilter.equalsIgnoreCase("any") ? null : TankType.fromInput(typeFilter);
                event.register((IEntityCondition) (AbstractEntity ae) -> {
                    Entity bukkit = BukkitAdapter.adapt(ae);
                    if (!(bukkit instanceof Player player)) return false;
                    TankEntity tank = manager.findByDriver(player);
                    if (tank == null) tank = manager.findByGunner(player);
                    if (tank == null || tank.isRemoved()) return false;
                    return reqType == null || tank.getType() == reqType;
                });
            }
            case "nearsunspiretank", "neartank" -> {
                double radius = cfg.getDouble(new String[]{"radius", "r", "distance", "d"}, 8.0);
                event.register((ILocationCondition) (AbstractLocation al) -> {
                    Location loc = BukkitAdapter.adapt(al);
                    return loc != null && manager.findNearestTank(loc, radius, false) != null;
                });
            }
            case "insunspireplane", "inplane" -> {
                String typeFilter = cfg.getString(new String[]{"type", "t"}, "any");
                AircraftType reqType = typeFilter.equalsIgnoreCase("any") ? null : AircraftType.fromInput(typeFilter);
                event.register((IEntityCondition) (AbstractEntity ae) -> {
                    Entity bukkit = BukkitAdapter.adapt(ae);
                    AircraftManager airMgr = manager.getAircraftManager();
                    if (!(bukkit instanceof Player player) || airMgr == null) return false;
                    AircraftEntity ac = airMgr.findByPilot(player);
                    if (ac == null || ac.isRemoved()) return false;
                    return reqType == null || ac.getType() == reqType;
                });
            }
            case "nearsunspireplane", "nearplane" -> {
                double radius = cfg.getDouble(new String[]{"radius", "r", "distance", "d"}, 12.0);
                event.register((ILocationCondition) (AbstractLocation al) -> {
                    Location loc = BukkitAdapter.adapt(al);
                    AircraftManager airMgr = manager.getAircraftManager();
                    return loc != null && airMgr != null && airMgr.findNearest(loc, radius, false) != null;
                });
            }
            default -> {
            }
        }
    }

    @FunctionalInterface
    private interface TankAction {
        boolean apply(TankEntity tank, Location sourceLoc);
    }

    private static final class TankTargetedMechanic implements ITargetedLocationSkill, ITargetedEntitySkill {
        private final TankManager manager;
        private final double radius;
        private final TankAction action;

        TankTargetedMechanic(TankManager manager, double radius, TankAction action) {
            this.manager = manager;
            this.radius = radius;
            this.action = action;
        }

        @Override
        public SkillResult castAtEntity(SkillMetadata data, AbstractEntity target) {
            Entity bukkit = BukkitAdapter.adapt(target);
            if (bukkit == null) return SkillResult.INVALID_TARGET;
            TankEntity tank = manager.findByEntity(bukkit.getUniqueId());
            if (tank == null) {
                tank = manager.findNearestTank(bukkit.getLocation(), radius, false);
            }
            if (tank == null) return SkillResult.CONDITION_FAILED;
            return action.apply(tank, bukkit.getLocation()) ? SkillResult.SUCCESS : SkillResult.CONDITION_FAILED;
        }

        @Override
        public SkillResult castAtLocation(SkillMetadata data, AbstractLocation target) {
            Location loc = BukkitAdapter.adapt(target);
            if (loc == null) return SkillResult.INVALID_TARGET;
            TankEntity tank = manager.findNearestTank(loc, radius, false);
            if (tank == null) return SkillResult.CONDITION_FAILED;
            return action.apply(tank, loc) ? SkillResult.SUCCESS : SkillResult.CONDITION_FAILED;
        }
    }

    @FunctionalInterface
    private interface PlaneAction {
        boolean apply(AircraftEntity ac, Location sourceLoc);
    }

    private static final class PlaneTargetedMechanic implements ITargetedLocationSkill, ITargetedEntitySkill {
        private final TankManager manager;
        private final double radius;
        private final PlaneAction action;

        PlaneTargetedMechanic(TankManager manager, double radius, PlaneAction action) {
            this.manager = manager;
            this.radius = radius;
            this.action = action;
        }

        @Override
        public SkillResult castAtEntity(SkillMetadata data, AbstractEntity target) {
            Entity bukkit = BukkitAdapter.adapt(target);
            AircraftManager airMgr = manager.getAircraftManager();
            if (bukkit == null || airMgr == null) return SkillResult.INVALID_TARGET;
            AircraftEntity ac = airMgr.findByEntity(bukkit.getUniqueId());
            if (ac == null) ac = airMgr.findNearest(bukkit.getLocation(), radius, false);
            if (ac == null) return SkillResult.CONDITION_FAILED;
            return action.apply(ac, bukkit.getLocation()) ? SkillResult.SUCCESS : SkillResult.CONDITION_FAILED;
        }

        @Override
        public SkillResult castAtLocation(SkillMetadata data, AbstractLocation target) {
            Location loc = BukkitAdapter.adapt(target);
            AircraftManager airMgr = manager.getAircraftManager();
            if (loc == null || airMgr == null) return SkillResult.INVALID_TARGET;
            AircraftEntity ac = airMgr.findNearest(loc, radius, false);
            if (ac == null) return SkillResult.CONDITION_FAILED;
            return action.apply(ac, loc) ? SkillResult.SUCCESS : SkillResult.CONDITION_FAILED;
        }
    }
}
