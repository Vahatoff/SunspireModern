package ru.navihacker.sunspire.tank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftManager;
import ru.navihacker.sunspire.api.TankSpawnEvent;
import ru.navihacker.sunspire.api.TankTowEvent;
import ru.navihacker.sunspire.compat.CompatManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

public final class TankManager {

    public record FuelProvider(String id, Predicate<ItemStack> matcher, double litersPerItem, ItemStack remainderItem) {
    }

    private final TankConfig config;
    private final ProjectileSystem projectiles;
    private final CompatManager compat;
    private VehicleStorage vehicleStorage;
    private AircraftManager aircraftManager;
    private final List<TankEntity> tanks = new ArrayList<>();
    private final Map<UUID, UUID> pendingTowAnchor = new HashMap<>();
    private final List<FuelProvider> externalFuels = new CopyOnWriteArrayList<>();

    public TankManager(TankConfig config, CompatManager compat) {
        this.config = config;
        this.compat = compat;
        this.projectiles = new ProjectileSystem(config, this);
    }

    public void registerExternalFuel(String id, Predicate<ItemStack> matcher, double litersPerItem, ItemStack remainderItem) {
        if (id == null || matcher == null || litersPerItem <= 0.0) return;
        externalFuels.removeIf(fp -> fp.id().equalsIgnoreCase(id));
        externalFuels.add(new FuelProvider(id, matcher, litersPerItem, remainderItem == null ? null : remainderItem.clone()));
    }

    public FuelProvider matchExternalFuel(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return null;
        for (FuelProvider fp : externalFuels) {
            try {
                if (fp.matcher().test(stack)) return fp;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    public static boolean refuelVehicle(
            SunspireVehicle vehicle,
            Player player,
            ItemStack hand,
            double litersPerItem,
            ItemStack remainderItem,
            boolean fillAll,
            NamedTextColor barColor
    ) {
        if (vehicle == null || player == null || hand == null || hand.getType().isAir()) return false;
        if (vehicle.isDestroyed()) {
            player.sendActionBar(Component.text(vehicle.getShortName() + " уничтожен — заправлять нельзя!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return false;
        }
        double fuel = vehicle.getFuel();
        double maxFuel = vehicle.getMaxFuel();
        if (fuel >= maxFuel - 0.1) {
            player.sendActionBar(Component.text("Бак полон (" + Math.round(fuel) + "/" + Math.round(maxFuel) + " л)!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        double perUnit = Math.max(1.0, litersPerItem);
        int unitsNeeded = Math.max(1, (int) Math.ceil((maxFuel - fuel) / perUnit));
        int consume = fillAll ? Math.min(unitsNeeded, hand.getAmount()) : 1;
        double added = vehicle.addFuel(consume * perUnit, player);
        if (added <= 0.0) return false;

        if (player.getGameMode() != GameMode.CREATIVE) {
            int left = hand.getAmount() - consume;
            if (left <= 0) {
                if (remainderItem != null && !remainderItem.getType().isAir()) {
                    ItemStack inHand = remainderItem.clone();
                    int put = Math.min(consume, inHand.getMaxStackSize());
                    inHand.setAmount(put);
                    player.getInventory().setItemInMainHand(inHand);
                    giveRemainderItems(player, remainderItem, consume - put);
                } else {
                    player.getInventory().setItemInMainHand(null);
                }
            } else {
                hand.setAmount(left);
                if (remainderItem != null && !remainderItem.getType().isAir()) {
                    giveRemainderItems(player, remainderItem, consume);
                }
            }
        }

        Location fx = vehicle.getPos().toLocation(vehicle.getWorld()).add(0, 1.2, 0);
        vehicle.getWorld().playSound(fx, Sound.ITEM_BUCKET_EMPTY, SoundCategory.MASTER, 1.2f, 0.8f);
        vehicle.getWorld().playSound(fx, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 0.9f, 1.1f);
        vehicle.getWorld().spawnParticle(Particle.SPLASH, fx, 14, 0.5, 0.3, 0.5, 0.05);
        int pct = (int) Math.round(100.0 * vehicle.getFuel() / Math.max(1.0, maxFuel));
        player.sendActionBar(Component.text(
                "[" + vehicle.getShortName() + "] Заправлено +" + Math.round(added)
                        + " л | Бак: " + Math.round(vehicle.getFuel()) + "/" + Math.round(maxFuel) + " л (" + pct + "%)",
                barColor != null ? barColor : NamedTextColor.GREEN
        ));
        return true;
    }

    private static void giveRemainderItems(Player player, ItemStack template, int count) {
        if (count <= 0) return;
        int maxStack = Math.max(1, template.getMaxStackSize());
        int rem = count;
        while (rem > 0) {
            int stackAmt = Math.min(rem, maxStack);
            ItemStack st = template.clone();
            st.setAmount(stackAmt);
            var overflow = player.getInventory().addItem(st);
            for (ItemStack drop : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
            rem -= stackAmt;
        }
    }

    public void setAircraftManager(AircraftManager aircraftManager) {
        this.aircraftManager = aircraftManager;
        this.projectiles.setAircraftManager(aircraftManager);
    }

    public AircraftManager getAircraftManager() {
        return aircraftManager;
    }

    public CompatManager getCompat() {
        return compat;
    }

    public ProjectileSystem getProjectiles() {
        return projectiles;
    }

    public TankConfig getConfig() {
        return config;
    }

    public void setVehicleStorage(VehicleStorage vehicleStorage) {
        this.vehicleStorage = vehicleStorage;
    }

    public VehicleStorage getVehicleStorage() {
        return vehicleStorage;
    }

    public List<TankEntity> getAll() {
        return List.copyOf(tanks);
    }

    public TankEntity spawnTank(Location location) {
        return spawnTank(location, TankType.T90M, null);
    }

    public TankEntity spawnTank(Location location, TankType type) {
        return spawnTank(location, type, null);
    }

    public TankEntity spawnTank(Location location, TankType type, Player spawner) {
        TankEntity tank = new TankEntity(location, type, config, projectiles);
        tanks.add(tank);
        if (vehicleStorage != null) vehicleStorage.markDirty();
        Bukkit.getPluginManager().callEvent(new TankSpawnEvent(tank, location, spawner));
        return tank;
    }

    public TankEntity restoreTank(VehicleStorage.VehicleSnapshot snapshot) {
        if (snapshot == null) return null;
        TankEntity existing = findById(snapshot.id());
        if (existing != null) return existing;
        TankType type = TankType.fromInput(snapshot.typeId());
        Location loc = snapshot.toLocation();
        if (type == null || loc == null) return null;
        TankEntity tank = new TankEntity(snapshot.id(), loc, type, config, projectiles, snapshot);
        tanks.add(tank);
        return tank;
    }

    public void hibernateRemove(TankEntity tank) {
        if (tank == null) return;
        tank.remove();
        tanks.remove(tank);
    }

    public void tick() {
        Iterator<TankEntity> it = tanks.iterator();
        while (it.hasNext()) {
            TankEntity tank = it.next();
            if (tank.isRemoved()) {
                it.remove();
                if (vehicleStorage != null) vehicleStorage.markDirty();
            }
        }

        for (TankEntity tank : tanks) {
            if (tank.getTowingTarget() != null) {
                if (!tank.stepTowingAsTractor()) {
                    detachTow(tank, null);
                }
            }
        }

        for (TankEntity tank : tanks) {
            if (!tank.isRemoved()) {
                tank.tick();
            }
        }
        projectiles.tick();
    }

    public TankEntity findById(UUID tankId) {
        if (tankId == null) return null;
        for (TankEntity tank : tanks) {
            if (!tank.isRemoved() && tank.getId().equals(tankId)) {
                return tank;
            }
        }
        return null;
    }

    public TankEntity findByEntity(UUID entityId) {
        for (TankEntity tank : tanks) {
            if (!tank.isRemoved() && tank.ownsEntity(entityId)) {
                return tank;
            }
        }
        return null;
    }

    public TankEntity findByGunner(Player player) {
        for (TankEntity tank : tanks) {
            if (!tank.isRemoved() && player.equals(tank.getGunner())) {
                return tank;
            }
        }
        return null;
    }

    public TankEntity findByDriver(Player player) {
        for (TankEntity tank : tanks) {
            if (!tank.isRemoved() && player.equals(tank.getDriver())) {
                return tank;
            }
        }
        return null;
    }

    public SunspireVehicle findVehicleById(UUID id) {
        TankEntity t = findById(id);
        if (t != null) return t;
        return aircraftManager != null ? aircraftManager.findById(id) : null;
    }

    public SunspireVehicle findVehicleByEntity(UUID entityId) {
        TankEntity t = findByEntity(entityId);
        if (t != null) return t;
        return aircraftManager != null ? aircraftManager.findByEntity(entityId) : null;
    }

    public TankEntity findNearestTank(Location loc, double maxDistance, boolean includeDestroyed) {
        if (loc == null || loc.getWorld() == null) return null;
        double bestSq = maxDistance * maxDistance;
        TankEntity best = null;
        for (TankEntity tank : tanks) {
            if (tank.isRemoved()) continue;
            if (!includeDestroyed && tank.isDestroyed()) continue;
            if (!loc.getWorld().equals(tank.getCenterLocation().getWorld())) continue;
            double dSq = tank.getCenterLocation().distanceSquared(loc);
            if (dSq < bestSq) {
                bestSq = dSq;
                best = tank;
            }
        }
        return best;
    }

    public void handleTowClick(Player player, SunspireVehicle clicked) {
        if (clicked.getTowingTarget() != null || clicked.getTowedBy() != null) {
            detachTow(clicked, player);
            pendingTowAnchor.remove(player.getUniqueId());
            return;
        }

        UUID firstId = pendingTowAnchor.get(player.getUniqueId());
        if (firstId == null) {
            pendingTowAnchor.put(player.getUniqueId(), clicked.getId());
            Location fx = clicked.getCenterLocation().add(0, 1.5, 0);
            fx.getWorld().spawnParticle(Particle.CRIT, fx, 14, 0.8, 0.4, 0.8, 0.05);
            player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.9f, 1.25f);
            String stateTag = clicked.isDestroyed() ? " (уничтожен)" : "";
            player.sendMessage(Component.text(
                    "Выбрана 1-я машина: " + clicked.getShortName() + stateTag
                            + ". ПКМ тросом по 2-й машине для сцепки (макс. "
                            + Math.round(config.towMaxAttachDistance) + "м).",
                    NamedTextColor.YELLOW
            ));
            return;
        }

        pendingTowAnchor.remove(player.getUniqueId());
        if (firstId.equals(clicked.getId())) {
            player.sendMessage(Component.text("Выбор сцепки отменён.", NamedTextColor.GRAY));
            return;
        }

        SunspireVehicle first = findVehicleById(firstId);
        if (first == null || first.isRemoved()) {
            player.sendMessage(Component.text("Первая машина больше недоступна.", NamedTextColor.RED));
            return;
        }
        if (!first.getWorld().equals(clicked.getWorld())) {
            player.sendMessage(Component.text("Машины находятся в разных мирах!", NamedTextColor.RED));
            return;
        }
        double dist = first.getCenterLocation().distance(clicked.getCenterLocation());
        if (dist > config.towMaxAttachDistance) {
            player.sendMessage(Component.text(
                    String.format("Слишком далеко (%.1fм > %.0fм) — подгоните тягач ближе!", dist, config.towMaxAttachDistance),
                    NamedTextColor.RED
            ));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.8f);
            return;
        }

        if (!first.canTow() && !clicked.canTow()) {
            player.sendMessage(Component.text("Обе машины не на ходу (или в воздухе) — нужен хотя бы один исправный тягач на земле!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return;
        }

        SunspireVehicle tractor;
        SunspireVehicle trailer;
        if (!first.canTow()) {
            tractor = clicked;
            trailer = first;
        } else {
            tractor = first;
            trailer = clicked;
        }

        if (tractor.getTowingTarget() != null || trailer.getTowedBy() != null || tractor.getTowedBy() == trailer) {
            player.sendMessage(Component.text("Одна из машин уже сцеплена!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.8f);
            return;
        }

        if (tractor instanceof TankEntity tTractor && trailer instanceof TankEntity tTrailer) {
            TankTowEvent event = new TankTowEvent(tTractor, tTrailer, player, true);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled()) return;
        }

        tractor.setTowPairInternal(trailer, tractor.getTowedBy());
        trailer.setTowPairInternal(trailer.getTowingTarget(), tractor);

        Location h1 = tractor.getRearTowHookWorld().toLocation(tractor.getWorld());
        Location h2 = trailer.getFrontTowHookWorld().toLocation(trailer.getWorld());
        h1.getWorld().playSound(h1, Sound.BLOCK_CHAIN_PLACE, SoundCategory.MASTER, 1.5f, 0.85f);
        h1.getWorld().playSound(h2, Sound.BLOCK_ANVIL_LAND, SoundCategory.MASTER, 0.7f, 1.4f);
        h1.getWorld().spawnParticle(Particle.CRIT, h1, 12, 0.25, 0.25, 0.25, 0.1);
        h1.getWorld().spawnParticle(Particle.CRIT, h2, 12, 0.25, 0.25, 0.25, 0.1);

        String trailerTag = trailer.isDestroyed() ? " (подбита)" : "";
        player.sendMessage(Component.text(
                "Сцепка установлена: " + tractor.getShortName() + " ➔ тянет ➔ " + trailer.getShortName() + trailerTag,
                NamedTextColor.GREEN
        ));
    }

    public boolean detachTow(SunspireVehicle vehicle, Player actor) {
        if (vehicle == null) return false;
        SunspireVehicle tractor;
        SunspireVehicle trailer;
        if (vehicle.getTowingTarget() != null) {
            tractor = vehicle;
            trailer = vehicle.getTowingTarget();
        } else if (vehicle.getTowedBy() != null) {
            tractor = vehicle.getTowedBy();
            trailer = vehicle;
        } else {
            return false;
        }

        if (tractor instanceof TankEntity tTractor && trailer instanceof TankEntity tTrailer) {
            TankTowEvent event = new TankTowEvent(tTractor, tTrailer, actor, false);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled() && actor != null) return false;
        }

        tractor.setTowPairInternal(null, tractor.getTowedBy());
        trailer.setTowPairInternal(trailer.getTowingTarget(), null);

        Location loc = tractor.getCenterLocation();
        loc.getWorld().playSound(loc, Sound.BLOCK_CHAIN_BREAK, SoundCategory.MASTER, 1.3f, 0.9f);
        if (actor != null) {
            actor.sendMessage(Component.text(
                    "Буксировочный трос отцеплен (" + tractor.getShortName() + " / " + trailer.getShortName() + ").",
                    NamedTextColor.YELLOW
            ));
        }
        return true;
    }

    public int detachNearestTow(Location loc, double maxDistance, Player actor) {
        SunspireVehicle best = null;
        double bestSq = maxDistance * maxDistance;
        for (TankEntity tank : tanks) {
            if (tank.isRemoved()) continue;
            if (tank.getTowingTarget() == null && tank.getTowedBy() == null) continue;
            if (!loc.getWorld().equals(tank.getCenterLocation().getWorld())) continue;
            double dSq = tank.getCenterLocation().distanceSquared(loc);
            if (dSq < bestSq) {
                bestSq = dSq;
                best = tank;
            }
        }
        if (aircraftManager != null) {
            for (AircraftEntity ac : aircraftManager.getAll()) {
                if (ac.isRemoved()) continue;
                if (ac.getTowingTarget() == null && ac.getTowedBy() == null) continue;
                if (!loc.getWorld().equals(ac.getCenterLocation().getWorld())) continue;
                double dSq = ac.getCenterLocation().distanceSquared(loc);
                if (dSq < bestSq) {
                    bestSq = dSq;
                    best = ac;
                }
            }
        }
        return (best != null && detachTow(best, actor)) ? 1 : 0;
    }

    public int removeNearest(Location loc, double maxDistance) {
        double bestSq = maxDistance * maxDistance;
        TankEntity best = null;
        for (TankEntity tank : tanks) {
            if (tank.isRemoved()) continue;
            if (!tank.getCenterLocation().getWorld().equals(loc.getWorld())) continue;
            double dSq = tank.getCenterLocation().distanceSquared(loc);
            if (dSq < bestSq) {
                bestSq = dSq;
                best = tank;
            }
        }
        if (best != null) {
            best.remove();
            tanks.remove(best);
            if (vehicleStorage != null) vehicleStorage.markDirty();
            return 1;
        }
        return 0;
    }

    public TankEntity findHitTank(World world, Vector point, Set<UUID> ignoredIds) {
        if (world == null || point == null) return null;
        for (TankEntity tank : tanks) {
            if (tank.isRemoved() || tank.ownsAny(ignoredIds)) continue;
            Location loc = tank.getCenterLocation();
            if (loc.getWorld() == null || !loc.getWorld().equals(world)) continue;
            if (tank.containsArmorPoint(point)) {
                return tank;
            }
        }
        return null;
    }

    public boolean hasVehicleNear(Location loc, double radius) {
        if (loc == null || loc.getWorld() == null) return false;
        double rSq = radius * radius;
        Vector pt = loc.toVector();
        for (TankEntity tank : tanks) {
            if (tank.isRemoved()) continue;
            Location tLoc = tank.getCenterLocation();
            if (tLoc.getWorld() == null || !tLoc.getWorld().equals(loc.getWorld())) continue;
            if (tLoc.toVector().add(new Vector(0.0, 1.0, 0.0)).distanceSquared(pt) <= rSq) {
                return true;
            }
        }
        if (aircraftManager != null) {
            for (AircraftEntity ac : aircraftManager.getAll()) {
                if (ac.isRemoved()) continue;
                Location aLoc = ac.getCenterLocation();
                if (aLoc.getWorld() == null || !aLoc.getWorld().equals(loc.getWorld())) continue;
                if (aLoc.toVector().add(new Vector(0.0, 1.0, 0.0)).distanceSquared(pt) <= rSq) {
                    return true;
                }
            }
        }
        return false;
    }

    public void damageTanksFromBlast(Location center, double maxDamage, double radius, UUID directHitTankId) {
        if (center == null || center.getWorld() == null || maxDamage <= 0.0 || radius <= 0.0) return;
        Vector cVec = center.toVector();
        for (TankEntity tank : new ArrayList<>(tanks)) {
            if (tank.isRemoved() || tank.isDestroyed()) continue;
            Location tankLoc = tank.getCenterLocation();
            if (tankLoc.getWorld() == null || !tankLoc.getWorld().equals(center.getWorld())) continue;
            double dist = (directHitTankId != null && tank.getId().equals(directHitTankId))
                    ? 0.0
                    : tankLoc.toVector().add(new Vector(0.0, 1.1, 0.0)).distance(cVec);
            if (dist > radius) continue;
            double factor = 1.0 - 0.65 * (dist / radius);
            tank.applyExplosionDamage(maxDamage * factor, center);
        }
    }

    public int removeAll() {
        int count = tanks.size();
        for (TankEntity tank : tanks) {
            tank.remove();
        }
        tanks.clear();
        pendingTowAnchor.clear();
        return count;
    }
}
