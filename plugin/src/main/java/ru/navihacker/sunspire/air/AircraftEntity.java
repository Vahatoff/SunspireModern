package ru.navihacker.sunspire.air;

import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.navihacker.sunspire.compat.CompatManager;
import ru.navihacker.sunspire.tank.NativePhysics;
import ru.navihacker.sunspire.tank.ProjectileSystem;
import ru.navihacker.sunspire.tank.SunspireVehicle;
import ru.navihacker.sunspire.tank.TankConfig;
import ru.navihacker.sunspire.tank.TankEffects;
import ru.navihacker.sunspire.tank.TankManager;
import ru.navihacker.sunspire.tank.TankPhysics;
import ru.navihacker.sunspire.tank.TowCableHelper;
import ru.navihacker.sunspire.tank.VehicleStorage;
import ru.navihacker.sunspire.tank.VehicleTags;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Combat jet entity backed by Rust 6-DOF aerodynamics/taxi physics, multi-part ItemDisplay
 * airframe with retracting landing gear and dynamic afterburner, autocannon, air-to-ground НУР
 * rockets, decoy flares, persistent shoot-down crash physics, and ground towing support.
 */
public final class AircraftEntity implements SunspireVehicle {

    private static final float AIRCRAFT_MODEL_SCALE = 16.0f / 2.2f; // 7.2727273f
    private static final float PIVOT_Y = 1.20f;

    // Columns: {localX, localY_base, localZ_fwd, scale}
    private static final float[][] GROUND_COLLIDERS = {
            {0.0f, 0.2f, 2.8f, 1.35f},
            {0.0f, 0.2f, -0.5f, 1.45f},
            {0.0f, 0.2f, -3.8f, 1.25f},
    };

    private static final NamespacedKey ROCKET_KEY = new NamespacedKey("sunspire", "rocket_nur");
    private static final NamespacedKey AMMO_KEY = new NamespacedKey("sunspire", "aircraft_ammo");
    private static final NamespacedKey FLARE_KEY = new NamespacedKey("sunspire", "flare_cartridge");
    private static final NamespacedKey PLANE_ITEM_KEY = new NamespacedKey("sunspire", "plane_item_type");

    private final UUID id;
    private final World world;
    private final AircraftType type;
    private final AircraftConfig airConfig;
    private final TankConfig tankConfig;
    private final AircraftConfig.AircraftProfile profile;
    private final ProjectileSystem projectiles;

    private double hp;
    private final double maxHp;
    private int rockets;
    private final int maxRockets;
    private int cannonAmmo;
    private final int maxCannonAmmo;
    private int flares;
    private final int maxFlares;
    private double fuel;
    private final double maxFuel;
    private boolean destroyed = false;
    private boolean wreckLanded = false;

    private SunspireVehicle towingTarget;
    private SunspireVehicle towedBy;
    private final ItemDisplay[] towCableDisplays = new ItemDisplay[TowCableHelper.TOW_CABLE_SEGMENTS];
    private int idleWakeTicks = 40;
    private boolean groundedForSleep;
    private double prevStepY = Double.NaN;
    private int wreckNearCheckTick = -20;
    private boolean cachedWreckPlayerNear;

    private void wakeIdle() {
        idleWakeTicks = 40;
    }

    private boolean hasNearbyPlayer(double maxDistSq) {
        double vx = pos.getX(), vy = pos.getY(), vz = pos.getZ();
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - vx, dy = l.getY() - vy, dz = l.getZ() - vz;
            if (dx * dx + dy * dy + dz * dz <= maxDistSq) return true;
        }
        return false;
    }

    private long nativeHandle;
    private final ByteBuffer ioByteBuffer;
    private final DoubleBuffer io;

    private final Vector pos;
    private double yaw;
    private double pitch = 0.0;
    private double roll = 0.0;
    private double forwardSpeed = 0.0;
    private double throttle = 0.0;
    private boolean airborne = false;
    private boolean gearDeployed = true;
    private double groundY;

    private int gunCooldownTicks = 0;
    private int gunTriggerTicks = 0;
    private int rocketCooldownTicks = 0;
    private int flareCooldownTicks = 0;
    private boolean podToggle = false;
    private boolean prevSpace = false;
    private int fuelWarnCooldown = 0;
    private int tickCount = 0;
    private boolean forceTransformSync = true;
    private boolean removed = false;
    private int invalidEntityTicks = 0;
    private boolean wasInvalidEntities = false;

    private ItemDisplay fuselageDisplay;
    private ItemDisplay leftWingDisplay;
    private ItemDisplay rightWingDisplay;
    private ItemDisplay tailDisplay;
    private ItemDisplay canopyDisplay;
    private ItemDisplay gearDisplay;
    private ItemDisplay afterburnerDisplay;

    private ArmorStand pilotSeat;
    private Interaction frontInteraction;
    private Interaction rearInteraction;
    private final ArmorStand[] colliderMounts = new ArmorStand[GROUND_COLLIDERS.length];
    private final Shulker[] colliderBoxes = new Shulker[GROUND_COLLIDERS.length];

    private Location lastDisplayOrigin;
    private final Quaternionf prevAirframeQ = new Quaternionf(Float.NaN, 0, 0, 1);
    private final Quaternionf lastSentQ = new Quaternionf(Float.NaN, 0, 0, 1);
    private float lastSentFlameScale = -1.0f;
    private boolean lastSentGearVisible = true;
    private UUID hiddenCanopyPilotId;

    public AircraftEntity(Location spawnLoc, AircraftType type, AircraftConfig airConfig, TankConfig tankConfig, ProjectileSystem projectiles) {
        this(null, spawnLoc, type, airConfig, tankConfig, projectiles, null);
    }

    public AircraftEntity(UUID existingId, Location spawnLoc, AircraftType type, AircraftConfig airConfig, TankConfig tankConfig, ProjectileSystem projectiles, VehicleStorage.VehicleSnapshot snapshot) {
        this.id = existingId != null ? existingId : UUID.randomUUID();
        this.world = spawnLoc.getWorld();
        this.type = type;
        this.airConfig = airConfig;
        this.tankConfig = tankConfig;
        this.profile = airConfig.getProfile(type);
        this.projectiles = projectiles;

        this.maxHp = profile.maxHp;
        this.maxRockets = profile.maxRockets;
        this.maxCannonAmmo = profile.maxCannonAmmo;
        this.maxFlares = profile.maxFlares;
        this.maxFuel = profile.maxFuel;

        if (snapshot != null) {
            this.hp = Math.max(0.0, Math.min(this.maxHp, snapshot.hp()));
            this.rockets = Math.max(0, Math.min(this.maxRockets, snapshot.rockets()));
            this.cannonAmmo = Math.max(0, Math.min(this.maxCannonAmmo, snapshot.cannonAmmo()));
            this.flares = Math.max(0, Math.min(this.maxFlares, snapshot.flares()));
            this.fuel = Math.max(0.0, Math.min(this.maxFuel, snapshot.fuel()));
            this.destroyed = snapshot.destroyed() || this.hp <= 0.0;
        } else {
            this.hp = this.maxHp;
            this.rockets = profile.startingRockets;
            this.cannonAmmo = profile.startingCannonAmmo;
            this.flares = profile.startingFlares;
            this.fuel = profile.startingFuel;
        }

        double surfY = TankPhysics.findSurfaceY(world, spawnLoc.getX(), spawnLoc.getY(), spawnLoc.getZ(), 24.0);
        this.groundY = surfY > spawnLoc.getY() - 12.0 ? surfY : spawnLoc.getY();
        if (snapshot != null) {
            this.pos = spawnLoc.toVector();
            this.yaw = normalizeYaw(snapshot.yaw());
            if (this.destroyed && this.pos.getY() <= this.groundY + 0.5) {
                this.wreckLanded = true;
            }
        } else {
            this.pos = new Vector(spawnLoc.getX(), this.groundY, spawnLoc.getZ());
            this.yaw = normalizeYaw(Math.toRadians(spawnLoc.getYaw()));
        }

        this.ioByteBuffer = ByteBuffer.allocateDirect(32 * 8).order(ByteOrder.nativeOrder());
        this.io = ioByteBuffer.asDoubleBuffer();

        this.nativeHandle = NativePhysics.createAircraft(
                pos.getX(), pos.getY(), pos.getZ(), yaw,
                profile.maxSpeed, profile.takeoffSpeed, profile.minCruiseSpeed,
                profile.accel, profile.turnRateRad, profile.pitchRateRad
        );

        spawnAllEntities(pos.toLocation(world));
        if (this.destroyed) {
            applyWreckVisuals();
        }
        updateTransformsAndSeats();
    }

    private void spawnAllEntities(Location baseLoc) {
        Location displayOrigin = new Location(world, pos.getX(), pos.getY() + PIVOT_Y, pos.getZ());
        this.fuselageDisplay = spawnPart(displayOrigin, "fuselage");
        this.leftWingDisplay = spawnPart(displayOrigin, "left_wing");
        this.rightWingDisplay = spawnPart(displayOrigin, "right_wing");
        this.tailDisplay = spawnPart(displayOrigin, "tail");
        this.canopyDisplay = spawnPart(displayOrigin, "canopy");
        this.gearDisplay = spawnPart(displayOrigin, "gear");
        this.afterburnerDisplay = spawnPart(displayOrigin, "afterburner");

        this.pilotSeat = spawnSeat(baseLoc, type.id + "_Pilot");
        this.frontInteraction = spawnHitbox(baseLoc, 4.4f, 2.5f);
        this.rearInteraction = spawnHitbox(baseLoc, 4.8f, 2.3f);

        for (int i = 0; i < GROUND_COLLIDERS.length; i++) {
            ArmorStand mount = spawnSeat(baseLoc, type.id + "_ColMount_" + i);
            final float boxScale = GROUND_COLLIDERS[i][3];
            Shulker shulker = world.spawn(baseLoc, Shulker.class, s -> {
                s.setAI(false);
                s.setAware(false);
                s.setGravity(false);
                s.setSilent(true);
                s.setInvulnerable(true);
                s.setInvisible(true);
                s.setPeek(0.0f);
                s.setCollidable(true);
                s.setPersistent(false);
                s.setRemoveWhenFarAway(false);
                AttributeInstance attr = s.getAttribute(Attribute.SCALE);
                if (attr != null) {
                    attr.setBaseValue(boxScale);
                }
                VehicleTags.tagCollider(s, id);
            });
            mount.addPassenger(shulker);
            colliderMounts[i] = mount;
            colliderBoxes[i] = shulker;
        }

        this.lastDisplayOrigin = null;
        this.forceTransformSync = true;
        this.prevAirframeQ.set(Float.NaN, 0, 0, 1);
        this.lastSentQ.set(Float.NaN, 0, 0, 1);
        this.lastSentFlameScale = -1.0f;
        this.lastSentGearVisible = true;
    }

    private void respawnEntities() {
        if (removed) return;
        UUID prevPilotId = null;
        Player p = pilotSeat != null ? getPilot() : null;
        if (p != null) prevPilotId = p.getUniqueId();

        syncPilotCanopyVisibility(null);
        removeSpawnedEntities();
        spawnAllEntities(pos.toLocation(world));
        if (destroyed) {
            applyWreckVisuals();
        }
        updateTransformsAndSeats();

        if (!destroyed && prevPilotId != null) {
            Player pp = Bukkit.getPlayer(prevPilotId);
            if (pp != null && pp.isOnline() && pp.getVehicle() == null) {
                pilotSeat.addPassenger(pp);
                applyPilotInvisibility(pp);
                syncPilotCanopyVisibility(pp);
            }
        }
    }

    private void removeSpawnedEntities() {
        if (fuselageDisplay != null) fuselageDisplay.remove();
        if (leftWingDisplay != null) leftWingDisplay.remove();
        if (rightWingDisplay != null) rightWingDisplay.remove();
        if (tailDisplay != null) tailDisplay.remove();
        if (canopyDisplay != null) canopyDisplay.remove();
        if (gearDisplay != null) gearDisplay.remove();
        if (afterburnerDisplay != null) afterburnerDisplay.remove();
        if (pilotSeat != null) {
            pilotSeat.eject();
            pilotSeat.remove();
        }
        if (frontInteraction != null) frontInteraction.remove();
        if (rearInteraction != null) rearInteraction.remove();
        for (int i = 0; i < GROUND_COLLIDERS.length; i++) {
            if (colliderMounts[i] != null) {
                colliderMounts[i].eject();
                colliderMounts[i].remove();
            }
            if (colliderBoxes[i] != null) colliderBoxes[i].remove();
        }
    }

    private boolean isEntityMissingOrInvalid(org.bukkit.entity.Entity e) {
        if (e == null) return true;
        if (e.isValid()) return false;
        Location l = e.getLocation();
        int cx = l.getBlockX() >> 4;
        int cz = l.getBlockZ() >> 4;
        return world.isChunkLoaded(cx, cz)
                && world.getChunkAt(cx, cz).getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING;
    }

    private boolean areEntitiesValid() {
        if (fuselageDisplay == null || !fuselageDisplay.isValid()
                || leftWingDisplay == null || !leftWingDisplay.isValid()
                || rightWingDisplay == null || !rightWingDisplay.isValid()
                || tailDisplay == null || !tailDisplay.isValid()
                || canopyDisplay == null || !canopyDisplay.isValid()
                || gearDisplay == null || !gearDisplay.isValid()
                || afterburnerDisplay == null || !afterburnerDisplay.isValid()
                || pilotSeat == null || !pilotSeat.isValid()
                || frontInteraction == null || !frontInteraction.isValid()
                || rearInteraction == null || !rearInteraction.isValid()) {
            return false;
        }
        for (int i = 0; i < GROUND_COLLIDERS.length; i++) {
            if (isEntityMissingOrInvalid(colliderMounts[i]) || isEntityMissingOrInvalid(colliderBoxes[i])) {
                return false;
            }
        }
        return true;
    }

    private ItemDisplay spawnPart(Location loc, String partName) {
        return world.spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(makeModelItem(partName));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setDisplayWidth(22.0f);
            d.setDisplayHeight(22.0f);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setInterpolationDelay(0);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setPersistent(false);
            VehicleTags.tagPart(d, id);
        });
    }

    private ArmorStand spawnSeat(Location loc, String name) {
        return world.spawn(loc, ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setMarker(true);
            stand.setGravity(false);
            stand.setSmall(true);
            stand.setBasePlate(false);
            stand.setInvulnerable(true);
            stand.setPersistent(false);
            stand.customName(Component.text(name));
            stand.setCustomNameVisible(false);
            VehicleTags.tagPart(stand, id);
        });
    }

    private Interaction spawnHitbox(Location loc, float width, float height) {
        return world.spawn(loc, Interaction.class, i -> {
            i.setInteractionWidth(width);
            i.setInteractionHeight(height);
            i.setResponsive(true);
            i.setPersistent(false);
            VehicleTags.tagPart(i, id);
        });
    }

    private ItemStack makeModelItem(String partName) {
        ItemStack stack = new ItemStack(Material.PAPER);
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", type.id + "/" + partName));
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack createRocketItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "rocket_nur"));
        meta.displayName(Component.text("НУР Ракета (Воздух-Земля)", NamedTextColor.GOLD, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("ПКМ по самолёту — зарядить блок НУР", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Shift+ПКМ — зарядить весь стек", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));
        meta.getPersistentDataContainer().set(ROCKET_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack createCannonAmmoItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "aircraft_ammo"));
        meta.displayName(Component.text("Лента 30мм/25мм пушки", NamedTextColor.YELLOW, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("ПКМ по самолёту — пополнить ленту (+100 сн.)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Shift+ПКМ — зарядить полностью", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));
        meta.getPersistentDataContainer().set(AMMO_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack createFlareItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "flare_cartridge"));
        meta.displayName(Component.text("Кассета ЛТЦ (Тепловые ловушки)", NamedTextColor.AQUA, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("ПКМ по самолёту — зарядить ловушки (+4 залпа)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("F в кабине — отстрел ЛТЦ", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));
        meta.getPersistentDataContainer().set(FLARE_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack createPlaneItem(AircraftType type, int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "plane_" + type.id));
        meta.displayName(Component.text("Самолёт " + type.displayName, NamedTextColor.AQUA, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Пушка: " + type.cannonName, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Ракеты: " + type.rocketName + " | Броня: " + Math.round(type.defaultMaxHp) + " HP", NamedTextColor.DARK_AQUA).decoration(TextDecoration.ITALIC, false),
                Component.text("ПКМ по земле — развернуть на полосе", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)
        ));
        meta.getPersistentDataContainer().set(PLANE_ITEM_KEY, PersistentDataType.STRING, type.id);
        stack.setItemMeta(meta);
        return stack;
    }

    public static CompatManager.ItemRole detectItemRole(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) {
            return CompatManager.ItemRole.NONE;
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        if (pdc.has(ROCKET_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.ROCKET;
        if (pdc.has(AMMO_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.AIRCRAFT_AMMO;
        if (pdc.has(FLARE_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.FLARE;
        String planeId = pdc.get(PLANE_ITEM_KEY, PersistentDataType.STRING);
        if (planeId != null) {
            AircraftType parsed = AircraftType.fromInput(planeId);
            if (parsed != null) return CompatManager.ItemRole.forAircraft(parsed);
        }
        return CompatManager.ItemRole.NONE;
    }

    public static boolean isRocketItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        return item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(ROCKET_KEY, PersistentDataType.BYTE);
    }

    public static boolean isCannonAmmoItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        return item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(AMMO_KEY, PersistentDataType.BYTE);
    }

    public static boolean isFlareItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        return item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(FLARE_KEY, PersistentDataType.BYTE);
    }

    public static AircraftType parsePlaneItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(PLANE_ITEM_KEY, PersistentDataType.STRING);
        return AircraftType.fromInput(id);
    }

    @Override
    public UUID getId() {
        return id;
    }

    public AircraftType getType() {
        return type;
    }

    @Override
    public String getShortName() {
        return type.shortName;
    }

    @Override
    public String getDisplayName() {
        return type.displayName;
    }

    @Override
    public World getWorld() {
        return world;
    }

    @Override
    public Vector getPos() {
        return pos;
    }

    @Override
    public double getYaw() {
        return yaw;
    }

    @Override
    public Location getCenterLocation() {
        return pos.toLocation(world);
    }

    @Override
    public boolean isRemoved() {
        return removed;
    }

    @Override
    public boolean isDestroyed() {
        return destroyed;
    }

    public boolean isAirborne() {
        return airborne;
    }

    @Override
    public boolean canTow() {
        return !removed && !destroyed && !airborne;
    }

    public double getHp() {
        return hp;
    }

    public double getMaxHp() {
        return maxHp;
    }

    public int getRockets() {
        return rockets;
    }

    public int getMaxRockets() {
        return maxRockets;
    }

    public int getCannonAmmo() {
        return cannonAmmo;
    }

    public int getMaxCannonAmmo() {
        return maxCannonAmmo;
    }

    public int getFlares() {
        return flares;
    }

    public int getMaxFlares() {
        return maxFlares;
    }

    public double getFuel() {
        return fuel;
    }

    public double getMaxFuel() {
        return maxFuel;
    }

    public void setOrdnance(int rockets, int cannonAmmo, int flares) {
        this.rockets = Math.max(0, Math.min(maxRockets, rockets));
        this.cannonAmmo = Math.max(0, Math.min(maxCannonAmmo, cannonAmmo));
        this.flares = Math.max(0, Math.min(maxFlares, flares));
    }

    @Override
    public SunspireVehicle getTowingTarget() {
        return towingTarget;
    }

    @Override
    public SunspireVehicle getTowedBy() {
        return towedBy;
    }

    @Override
    public void setTowPairInternal(SunspireVehicle target, SunspireVehicle pulledBy) {
        wakeIdle();
        this.towingTarget = target;
        this.towedBy = pulledBy;
        if (target == null) {
            clearTowDisplays();
        }
    }

    @Override
    public void applyTowStep(double newX, double newZ, double newYaw, double signedRollDist) {
        wakeIdle();
        if (nativeHandle != 0) {
            NativePhysics.applyAircraftTowStep(nativeHandle, newX, newZ, newYaw);
        }
        pos.setX(newX);
        pos.setZ(newZ);
        yaw = newYaw;
    }

    @Override
    public void setTowSpeedScale(double scale) {
        // Aircraft ground tow speed is controlled by throttle/drag; kept light cleanly on ground
    }

    @Override
    public void clearTowDisplays() {
        TowCableHelper.clearDisplays(towCableDisplays);
    }

    @Override
    public Vector getFrontTowHookWorld() {
        Vector3f off = computeAirframeRotation().transform(new Vector3f(0.0f, 0.55f, (float) type.frontHookOffset));
        return new Vector(pos.getX() + off.x, pos.getY() + off.y, pos.getZ() + off.z);
    }

    @Override
    public Vector getRearTowHookWorld() {
        Vector3f off = computeAirframeRotation().transform(new Vector3f(0.0f, 0.80f, (float) -type.rearHookOffset));
        return new Vector(pos.getX() + off.x, pos.getY() + off.y, pos.getZ() + off.z);
    }

    public boolean stepTowingAsTractor() {
        return TowCableHelper.stepTowing(this, tankConfig, towCableDisplays, tickCount);
    }

    @Override
    public double addFuel(double liters, Player actor) {
        if (destroyed || removed || liters <= 0.0 || fuel >= maxFuel) return 0.0;
        double added = Math.min(maxFuel - fuel, liters);
        fuel += added;
        return added;
    }

    public boolean tryRefuel(Player player, ItemStack hand, boolean fillAll) {
        return TankManager.refuelVehicle(this, player, hand, tankConfig.fuelPerCanister, null, fillAll, NamedTextColor.GOLD);
    }

    public boolean tryLoadRockets(Player player, ItemStack hand, boolean fillAll) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " сбит — подвешивать НУР нельзя!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return false;
        }
        if (rockets >= maxRockets) {
            player.sendActionBar(Component.text("Подвески НУР полны (" + rockets + "/" + maxRockets + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int perItem = airConfig.rocketsPerItem;
        int itemsNeeded = Math.max(1, (int) Math.ceil((maxRockets - rockets) / (double) perItem));
        int consume = fillAll ? Math.min(itemsNeeded, hand.getAmount()) : 1;
        int gained = Math.min(maxRockets - rockets, consume * perItem);
        rockets += gained;
        consumeHand(player, hand, consume);
        world.playSound(pos.toLocation(world), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 1.2f, 1.2f);
        world.playSound(pos.toLocation(world), Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.MASTER, 1.1f, 0.9f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Подвешено +" + gained + " НУР | БК: " + rockets + "/" + maxRockets, NamedTextColor.GOLD));
        return true;
    }

    public boolean tryLoadCannonAmmo(Player player, ItemStack hand, boolean fillAll) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " сбит — заряжать пушку нельзя!", NamedTextColor.RED));
            return false;
        }
        if (cannonAmmo >= maxCannonAmmo) {
            player.sendActionBar(Component.text("Лента пушки полна (" + cannonAmmo + "/" + maxCannonAmmo + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int perBox = airConfig.cannonAmmoPerBox;
        int itemsNeeded = Math.max(1, (int) Math.ceil((maxCannonAmmo - cannonAmmo) / (double) perBox));
        int consume = fillAll ? Math.min(itemsNeeded, hand.getAmount()) : 1;
        int gained = Math.min(maxCannonAmmo - cannonAmmo, consume * perBox);
        cannonAmmo += gained;
        consumeHand(player, hand, consume);
        world.playSound(pos.toLocation(world), Sound.BLOCK_CHAIN_PLACE, SoundCategory.MASTER, 1.2f, 1.4f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Заряжено +" + gained + " сн. | Лента: " + cannonAmmo + "/" + maxCannonAmmo, NamedTextColor.YELLOW));
        return true;
    }

    public boolean tryLoadFlares(Player player, ItemStack hand, boolean fillAll) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " сбит — заряжать ЛТЦ нельзя!", NamedTextColor.RED));
            return false;
        }
        if (flares >= maxFlares) {
            player.sendActionBar(Component.text("Кассеты ЛТЦ полны (" + flares + "/" + maxFlares + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int perPack = airConfig.flaresPerPack;
        int itemsNeeded = Math.max(1, (int) Math.ceil((maxFlares - flares) / (double) perPack));
        int consume = fillAll ? Math.min(itemsNeeded, hand.getAmount()) : 1;
        int gained = Math.min(maxFlares - flares, consume * perPack);
        flares += gained;
        consumeHand(player, hand, consume);
        world.playSound(pos.toLocation(world), Sound.BLOCK_PISTON_EXTEND, SoundCategory.MASTER, 1.1f, 1.3f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Заряжено +" + gained + " ЛТЦ | Запас: " + flares + "/" + maxFlares, NamedTextColor.AQUA));
        return true;
    }

    private void consumeHand(Player player, ItemStack hand, int consume) {
        if (player.getGameMode() == GameMode.CREATIVE) return;
        int left = hand.getAmount() - consume;
        if (left <= 0) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(left);
        }
    }

    public void applyDamage(double damage, Location hitLoc) {
        if (removed || destroyed || damage <= 0.0) return;
        wakeIdle();
        hp = Math.max(0.0, hp - damage);
        if (hitLoc != null) {
            world.spawnParticle(Particle.CRIT, hitLoc, 8, 0.4, 0.4, 0.4, 0.15);
            world.playSound(hitLoc, Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.MASTER, 1.4f, 1.3f);
        }
        if (hp <= 0.0) {
            triggerDestruction();
        }
    }

    public void triggerDestruction() {
        if (destroyed) return;
        destroyed = true;
        wakeIdle();
        rockets = Math.min(rockets, 0);
        if (towingTarget != null) {
            towingTarget.setTowPairInternal(null, null);
            setTowPairInternal(null, this.towedBy);
        }

        Player p = getPilot();
        if (p != null) {
            pilotSeat.removePassenger(p);
            p.removePotionEffect(PotionEffectType.INVISIBILITY);
            syncPilotCanopyVisibility(null);
            p.damage(8.0);
            Location ejectLoc = getExitLocation().add(0, 1.5, 0);
            p.teleport(ejectLoc);
            p.setVelocity(new Vector((Math.random() - 0.5) * 0.4, 0.85, (Math.random() - 0.5) * 0.4));
            p.sendMessage(Component.text("💥 Ваш " + type.displayName + " сбит! Катапультирование!", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        }

        applyWreckVisuals();
        Location blast = pos.toLocation(world).add(0, 1.5, 0);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, blast, 5, 1.6, 1.2, 1.6, 0.0);
        world.spawnParticle(Particle.FLAME, blast, 55, 1.8, 1.2, 1.8, 0.14);
        world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, blast, 25, 1.4, 1.0, 1.4, 0.05);
        world.playSound(blast, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 11.0f, 0.45f);
        world.playSound(blast, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.MASTER, 9.0f, 0.4f);
    }

    private void applyWreckVisuals() {
        fuselageDisplay.setItemStack(makeModelItem("fuselage_wreck"));
        leftWingDisplay.setItemStack(makeModelItem("left_wing_wreck"));
        rightWingDisplay.setItemStack(makeModelItem("right_wing_wreck"));
        tailDisplay.setItemStack(makeModelItem("tail_wreck"));
        for (ItemDisplay d : new ItemDisplay[]{fuselageDisplay, leftWingDisplay, rightWingDisplay, tailDisplay}) {
            d.setBrightness(new Display.Brightness(6, 6));
        }
        forceTransformSync = true;
    }

    public Player getPilot() {
        for (var e : pilotSeat.getPassengers()) {
            if (e instanceof Player p) return p;
        }
        return null;
    }

    public boolean ownsEntity(UUID uuid) {
        if (uuid == null) return false;
        if ((fuselageDisplay != null && fuselageDisplay.getUniqueId().equals(uuid))
                || (leftWingDisplay != null && leftWingDisplay.getUniqueId().equals(uuid))
                || (rightWingDisplay != null && rightWingDisplay.getUniqueId().equals(uuid))
                || (tailDisplay != null && tailDisplay.getUniqueId().equals(uuid))
                || (canopyDisplay != null && canopyDisplay.getUniqueId().equals(uuid))
                || (gearDisplay != null && gearDisplay.getUniqueId().equals(uuid))
                || (afterburnerDisplay != null && afterburnerDisplay.getUniqueId().equals(uuid))
                || (pilotSeat != null && pilotSeat.getUniqueId().equals(uuid))
                || (frontInteraction != null && frontInteraction.getUniqueId().equals(uuid))
                || (rearInteraction != null && rearInteraction.getUniqueId().equals(uuid))) {
            return true;
        }
        for (ArmorStand m : colliderMounts) {
            if (m != null && m.getUniqueId().equals(uuid)) return true;
        }
        for (Shulker s : colliderBoxes) {
            if (s != null && s.getUniqueId().equals(uuid)) return true;
        }
        for (ItemDisplay d : towCableDisplays) {
            if (d != null && d.getUniqueId().equals(uuid)) return true;
        }
        return false;
    }

    public boolean ownsAny(Set<UUID> ids) {
        for (UUID u : ids) {
            if (ownsEntity(u)) return true;
        }
        return false;
    }

    public Set<UUID> getAllEntityIds() {
        Set<UUID> ids = new HashSet<>();
        ids.add(fuselageDisplay.getUniqueId());
        ids.add(leftWingDisplay.getUniqueId());
        ids.add(rightWingDisplay.getUniqueId());
        ids.add(tailDisplay.getUniqueId());
        ids.add(canopyDisplay.getUniqueId());
        ids.add(gearDisplay.getUniqueId());
        ids.add(afterburnerDisplay.getUniqueId());
        ids.add(pilotSeat.getUniqueId());
        ids.add(frontInteraction.getUniqueId());
        ids.add(rearInteraction.getUniqueId());
        for (ArmorStand m : colliderMounts) ids.add(m.getUniqueId());
        for (Shulker s : colliderBoxes) ids.add(s.getUniqueId());
        return ids;
    }

    public boolean containsAirframePoint(Vector worldPoint) {
        Vector rel = worldPoint.clone().subtract(new Vector(pos.getX(), pos.getY() + PIVOT_Y, pos.getZ()));
        Vector3f local = computeAirframeRotation().conjugate().transform(new Vector3f((float) rel.getX(), (float) rel.getY(), (float) rel.getZ()));
        float lx = Math.abs(local.x);
        float ly = local.y;
        float lz = local.z;
        boolean inFuselage = lx <= 1.50f && ly >= -0.80f && ly <= 1.65f && Math.abs(lz) <= 8.6f;
        boolean inWings = lx <= 8.20f && ly >= -0.75f && ly <= 0.95f && lz >= -4.2f && lz <= 2.6f;
        boolean inTail = lx <= 3.70f && ly >= -0.50f && ly <= 3.00f && lz >= -9.0f && lz <= -4.2f;
        return inFuselage || inWings || inTail;
    }

    public void boardPlayer(Player player) {
        if (removed) return;
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " сбит — сесть в кабину нельзя!", NamedTextColor.RED));
            return;
        }
        if (player.getVehicle() != null) return;
        if (getPilot() != null) {
            player.sendActionBar(Component.text("Кабина " + type.shortName + " занята!", NamedTextColor.RED));
            return;
        }
        wakeIdle();
        pilotSeat.addPassenger(player);
        applyPilotInvisibility(player);
        syncPilotCanopyVisibility(player);
        player.sendMessage(Component.text(
                "Вы в кабине " + type.displayName + ". Мышь — курс/тангаж | W/S — тяга | Пробел — форсаж | ЛКМ — пушка | ПКМ — НУР | F — ЛТЦ.",
                NamedTextColor.AQUA
        ));
    }

    public void handleDismount(Player player) {
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        syncPilotCanopyVisibility(null);
        gunTriggerTicks = 0;
        Location exit = getExitLocation();
        player.getScheduler().run(
                Bukkit.getPluginManager().getPlugin("SunspireModern"),
                task -> {
                    if (player.isOnline()) {
                        player.teleport(exit);
                    }
                },
                null
        );
    }

    public Location getExitLocation() {
        double extraY = airborne ? 1.8 : 2.35;
        return new Location(world, pos.getX(), pos.getY() + extraY, pos.getZ());
    }

    private static void applyPilotInvisibility(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 60, 0, false, false, false));
    }

    private void syncPilotCanopyVisibility(Player currentPilot) {
        Plugin plugin = JavaPlugin.getProvidingPlugin(AircraftEntity.class);
        UUID curId = currentPilot != null ? currentPilot.getUniqueId() : null;
        if (hiddenCanopyPilotId != null && !hiddenCanopyPilotId.equals(curId)) {
            Player prev = Bukkit.getPlayer(hiddenCanopyPilotId);
            if (prev != null && prev.isOnline() && canopyDisplay.isValid()) {
                prev.showEntity(plugin, canopyDisplay);
            }
            hiddenCanopyPilotId = null;
        }
        if (currentPilot != null && !currentPilot.getUniqueId().equals(hiddenCanopyPilotId) && canopyDisplay.isValid()) {
            currentPilot.hideEntity(plugin, canopyDisplay);
            hiddenCanopyPilotId = curId;
        }
    }

    public void triggerGunBurst() {
        if (destroyed) return;
        gunTriggerTicks = 6;
    }

    public void fireRocketSalvo(Player pilot) {
        if (destroyed) return;
        if (rockets <= 0) {
            pilot.playSound(pilot.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.9f, 0.75f);
            pilot.sendActionBar(Component.text("НУР ИЗРАСХОДОВАНЫ (0/" + maxRockets + ") — подвесьте ракеты ПКМ!", NamedTextColor.RED, TextDecoration.BOLD));
            return;
        }
        if (rocketCooldownTicks > 0) {
            pilot.playSound(pilot.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.75f, 1.25f);
            return;
        }

        int count = Math.min(rockets, profile.rocketSalvoSize);
        rockets -= count;
        rocketCooldownTicks = profile.rocketCooldownTicks;

        Quaternionf q = computeAirframeRotation();
        Vector dir = getForward3D();
        Set<UUID> ignored = getAllEntityIds();
        ignored.add(pilot.getUniqueId());

        for (int i = 0; i < count; i++) {
            float side = (count == 1 ? (podToggle ? 1f : -1f) : (i % 2 == 0 ? -1f : 1f));
            podToggle = !podToggle;
            Vector3f podLocal = q.transform(new Vector3f(side * type.podX, type.podY - PIVOT_Y, 0.4f));
            Location muzzle = new Location(
                    world,
                    pos.getX() + podLocal.x + dir.getX() * 1.4,
                    pos.getY() + PIVOT_Y + podLocal.y + dir.getY() * 1.4,
                    pos.getZ() + podLocal.z + dir.getZ() * 1.4
            );
            projectiles.spawnRocket(muzzle, dir, ignored, profile, pilot);
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, muzzle, 6, 0.25, 0.25, 0.25, 0.03);
            world.spawnParticle(Particle.FLAME, muzzle, 4, 0.15, 0.15, 0.15, 0.02);
        }

        world.playSound(pos.toLocation(world), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.MASTER, 3.6f, 0.55f);
        world.playSound(pos.toLocation(world), Sound.ENTITY_BLAZE_SHOOT, SoundCategory.MASTER, 2.8f, 0.65f);
    }

    public void deployFlares(Player pilot) {
        if (destroyed) return;
        if (flares <= 0) {
            pilot.playSound(pilot.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.9f, 0.8f);
            pilot.sendActionBar(Component.text("КАССЕТЫ ЛТЦ ПУСТЫ (0/" + maxFlares + ")!", NamedTextColor.RED));
            return;
        }
        if (flareCooldownTicks > 0) {
            pilot.playSound(pilot.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.7f, 1.3f);
            return;
        }
        flares--;
        flareCooldownTicks = profile.flareCooldownTicks;
        Vector fwd = getForward3D();
        Vector right = getRight3D();
        Location tailCenter = pos.toLocation(world).add(0, 1.1, 0).subtract(fwd.clone().multiply(3.5));
        projectiles.spawnFlares(tailCenter, fwd, right);
        world.playSound(tailCenter, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, SoundCategory.MASTER, 3.0f, 1.3f);
        world.playSound(tailCenter, Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.MASTER, 2.5f, 1.6f);
        pilot.sendActionBar(Component.text("✦ Сброшены ЛТЦ (" + flares + "/" + maxFlares + ") ✦", NamedTextColor.AQUA));
    }

    public void tick() {
        if (isRemoved() || nativeHandle == 0) return;
        int cx = pos.getBlockX() >> 4;
        int cz = pos.getBlockZ() >> 4;
        if (!world.isChunkLoaded(cx, cz)) {
            invalidEntityTicks = 0;
            wasInvalidEntities = true;
            return;
        }
        Chunk.LoadLevel loadLevel = world.getChunkAt(cx, cz).getLoadLevel();
        if (loadLevel == Chunk.LoadLevel.INACCESSIBLE || loadLevel == Chunk.LoadLevel.UNLOADED) {
            invalidEntityTicks = 0;
            wasInvalidEntities = true;
            return;
        }
        if (!areEntitiesValid()) {
            wasInvalidEntities = true;
            if (loadLevel == Chunk.LoadLevel.ENTITY_TICKING) {
                invalidEntityTicks++;
                if (invalidEntityTicks >= 10) {
                    invalidEntityTicks = 0;
                    respawnEntities();
                    wasInvalidEntities = false;
                }
            }
            return;
        }
        invalidEntityTicks = 0;
        if (wasInvalidEntities) {
            wasInvalidEntities = false;
            forceTransformSync = true;
            wakeIdle();
        }
        tickCount++;
        if (idleWakeTicks > 0) idleWakeTicks--;

        if (gunCooldownTicks > 0) gunCooldownTicks--;
        if (gunTriggerTicks > 0) gunTriggerTicks--;
        if (rocketCooldownTicks > 0) rocketCooldownTicks--;
        if (flareCooldownTicks > 0) flareCooldownTicks--;
        if (fuelWarnCooldown > 0) fuelWarnCooldown--;

        Player pilot = destroyed ? null : getPilot();
        if (pilot != null || hiddenCanopyPilotId != null) {
            syncPilotCanopyVisibility(pilot);
        }
        if (!destroyed && pilot != null && tickCount % 40 == 0) {
            applyPilotInvisibility(pilot);
        }

        if (destroyed) {
            if (tickCount - wreckNearCheckTick >= 10) {
                wreckNearCheckTick = tickCount;
                cachedWreckPlayerNear = hasNearbyPlayer(64.0 * 64.0);
            }
            if (cachedWreckPlayerNear) {
                if (tickCount % 2 == 0) {
                    Location fireLoc = pos.toLocation(world).add(0, 1.4, 0);
                    world.spawnParticle(Particle.FLAME, fireLoc, wreckLanded ? 5 : 9, 0.9, 0.4, 1.3, 0.03);
                    world.spawnParticle(Particle.LARGE_SMOKE, fireLoc.clone().add(0, 0.7, 0), wreckLanded ? 4 : 8, 0.8, 0.5, 1.0, 0.04);
                    world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, fireLoc.clone().add(0, 1.2, 0), 2, 0.4, 0.3, 0.4, 0.05);
                }
                if (tickCount % 30 == 0) {
                    world.playSound(pos.toLocation(world), Sound.BLOCK_FIRE_AMBIENT, SoundCategory.MASTER, 1.2f, 0.75f);
                }
            }
        }

        boolean idleSleep = pilot == null
                && (!airborne || (destroyed && wreckLanded))
                && towingTarget == null && towedBy == null
                && gunCooldownTicks <= 0 && gunTriggerTicks <= 0
                && rocketCooldownTicks <= 0 && flareCooldownTicks <= 0 && fuelWarnCooldown <= 0
                && idleWakeTicks <= 0
                && Math.abs(forwardSpeed) < 0.002 && throttle < 0.002
                && groundedForSleep;
        if (idleSleep && (tickCount % 20) != 0) {
            return;
        }

        boolean w = false, s = false, a = false, d = false, space = false;
        double targetYaw = yaw;
        double targetPitch = pitch;

        if (pilot != null) {
            var input = pilot.getCurrentInput();
            w = input.isForward();
            s = input.isBackward();
            a = input.isLeft();
            d = input.isRight();
            space = input.isJump();
            targetYaw = normalizeYaw(Math.toRadians(pilot.getLocation().getYaw()));
            targetPitch = -Math.toRadians(pilot.getLocation().getPitch());

            if (fuel > 0.0) {
                double burn = (profile.fuelIdlePerTick * 0.4)
                        + (throttle * profile.fuelIdlePerTick * 2.5)
                        + (Math.abs(forwardSpeed) * profile.fuelBurnPerBlock)
                        + (space ? profile.fuelIdlePerTick * 3.0 : 0.0);
                fuel = Math.max(0.0, fuel - burn);
                if (fuel <= 0.0) {
                    pilot.playSound(pilot.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 0.55f);
                    pilot.sendMessage(Component.text("⛽ [" + type.shortName + "] Керосин кончился — переход на планирование!", NamedTextColor.RED));
                }
            } else if ((w || space) && fuelWarnCooldown <= 0) {
                pilot.playSound(pilot.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.75f, 0.65f);
                fuelWarnCooldown = 25;
            }

            if (gunTriggerTicks > 0 && gunCooldownTicks <= 0) {
                fireAutocannonRound(pilot);
            }
            prevSpace = space;
        }

        // Ground height + slope under aircraft
        double rawSurf = TankPhysics.findSurfaceY(world, pos.getX(), pos.getY(), pos.getZ(), 96.0);
        this.groundY = rawSurf;
        Vector fwdH = new Vector(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vector rightH = new Vector(-Math.cos(yaw), 0.0, -Math.sin(yaw));
        TankPhysics.SuspensionSample groundSample = (airborne && !destroyed && (pos.getY() - rawSurf) >= 26.0)
                ? null
                : TankPhysics.sampleFourCorners(world, pos, fwdH, rightH, 3.6, 1.6);

        Vector fwd3d = getForward3D();
        boolean wallBlocked;
        if (airborne || destroyed) {
            wallBlocked = TankPhysics.checkFlightObstacle(world, pos, fwd3d, rightH, forwardSpeed, tankConfig.breakFragileBlocks);
        } else {
            Vector cand = pos.clone().add(fwdH.clone().multiply(forwardSpeed));
            wallBlocked = TankPhysics.resolveWallCollision(world, cand, fwdH, rightH, forwardSpeed, tankConfig.breakFragileBlocks);
        }

        io.put(0, w ? 1.0 : 0.0);
        io.put(1, s ? 1.0 : 0.0);
        io.put(2, a ? 1.0 : 0.0);
        io.put(3, d ? 1.0 : 0.0);
        io.put(4, space ? 1.0 : 0.0);
        io.put(5, targetYaw);
        io.put(6, targetPitch);
        io.put(7, fuel > 0.0 ? 1.0 : 0.0);
        io.put(8, (airborne || groundSample == null) ? groundY : groundSample.targetY);
        io.put(9, groundSample != null ? groundSample.targetPitchRad : 0.0);
        io.put(10, groundSample != null ? groundSample.targetRollRad : 0.0);
        io.put(11, wallBlocked ? 1.0 : 0.0);
        io.put(12, destroyed ? 1.0 : 0.0);
        io.put(13, pilot != null ? 1.0 : 0.0);

        NativePhysics.stepAircraft(nativeHandle, ioByteBuffer);

        pos.setX(io.get(14));
        pos.setY(io.get(15));
        pos.setZ(io.get(16));
        double effGroundY = (groundSample != null) ? groundSample.targetY : rawSurf;
        groundedForSleep = !Double.isNaN(prevStepY)
                && Math.abs(pos.getY() - prevStepY) < 0.0015
                && Math.abs(pos.getY() - effGroundY) < 0.25;
        prevStepY = pos.getY();
        forwardSpeed = io.get(17);
        throttle = io.get(18);
        yaw = io.get(19);
        pitch = io.get(20);
        roll = io.get(21);
        airborne = io.get(22) > 0.5;
        gearDeployed = io.get(23) > 0.5;
        double crashImpact = io.get(25);
        boolean landedWreckNow = io.get(26) > 0.5;

        if (landedWreckNow && !wreckLanded) {
            wreckLanded = true;
            Location crashLoc = pos.toLocation(world);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, crashLoc, 6, 2.2, 1.0, 2.2, 0.0);
            world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, crashLoc, 28, 2.0, 1.2, 2.0, 0.06);
            world.playSound(crashLoc, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 12.0f, 0.4f);
            world.playSound(crashLoc, Sound.ENTITY_WITHER_BREAK_BLOCK, SoundCategory.MASTER, 6.0f, 0.5f);
        }

        if (!destroyed && crashImpact > 0.1) {
            double dmg = crashImpact * 58.0;
            world.spawnParticle(Particle.CRIT, pos.toLocation(world).add(0, 1.0, 0), 16, 1.2, 0.6, 1.2, 0.25);
            world.playSound(pos.toLocation(world), Sound.ENTITY_IRON_GOLEM_DAMAGE, SoundCategory.MASTER, 4.0f, 0.65f);
            applyDamage(dmg, pos.toLocation(world));
        }

        if (airborne && towingTarget != null && towedBy == null) {
            // Will auto-detach in next tow tick since canTow() == false when airborne
        }

        updateTransformsAndSeats();

        // Jet engine audio & contrails / exhaust smoke
        if (!destroyed && fuel > 0.0 && (throttle > 0.08 || forwardSpeed > 0.08)) {
            if (tickCount % 3 == 0) {
                float vol = (float) Math.min(3.5, 0.6 + throttle * 2.2);
                float pitchSnd = (float) (0.55 + Math.min(1.1, throttle) * 0.65);
                Location engLoc = pos.toLocation(world);
                world.playSound(engLoc, Sound.ENTITY_BREEZE_IDLE_AIR, SoundCategory.MASTER, vol, pitchSnd);
                if (space && throttle > 1.0) {
                    world.playSound(engLoc, Sound.ITEM_ELYTRA_FLYING, SoundCategory.MASTER, 1.4f, 0.65f);
                }
            }
            if (airborne && throttle > 0.75 && tickCount % 2 == 0) {
                Vector3f exhaustWorld = computeAirframeRotation().transform(new Vector3f(0f, type.exhaustY - PIVOT_Y, type.exhaustZ));
                Location jetTail = new Location(world, pos.getX() + exhaustWorld.x, pos.getY() + PIVOT_Y + exhaustWorld.y, pos.getZ() + exhaustWorld.z);
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, jetTail, 1, 0.15, 0.15, 0.15, 0.01);
                if (space) {
                    world.spawnParticle(Particle.FLAME, jetTail, 3, 0.22, 0.22, 0.22, 0.04);
                }
            }
        }
        if (hp < maxHp * 0.45 && !destroyed && tickCount % 3 == 0) {
            Vector back = getForward3D().multiply(-3.5);
            world.spawnParticle(Particle.LARGE_SMOKE, pos.getX() + back.getX(), pos.getY() + 1.4 + back.getY(), pos.getZ() + back.getZ(), 2, 0.4, 0.3, 0.4, 0.02);
        }

        if (pilot != null) {
            String towHud = towingTarget != null ? "Буксир: " + towingTarget.getShortName()
                    : (towedBy != null ? "На буксире у " + towedBy.getShortName() : null);
            double agl = Math.max(0.0, pos.getY() - groundY);
            TankEffects.sendAircraftHud(
                    type, pilot, forwardSpeed, throttle, agl, airborne,
                    hp, maxHp, fuel, maxFuel,
                    cannonAmmo, maxCannonAmmo,
                    rockets, maxRockets, rocketCooldownTicks,
                    flares, maxFlares, towHud
            );
        }
    }

    private void fireAutocannonRound(Player pilot) {
        if (cannonAmmo <= 0) {
            if (tickCount % 5 == 0) {
                pilot.playSound(pilot.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.9f);
                pilot.sendActionBar(Component.text("ЛЕНТА ПУШКИ ПУСТА (0/" + maxCannonAmmo + ")!", NamedTextColor.RED));
            }
            gunCooldownTicks = 6;
            return;
        }
        cannonAmmo--;
        gunCooldownTicks = profile.cannonCooldownTicks;

        Quaternionf q = computeAirframeRotation();
        Vector dir = getForward3D();
        Vector3f gunLocal = q.transform(new Vector3f(type.gunX, type.gunY - PIVOT_Y, type.gunZ));
        Location muzzle = new Location(
                world,
                pos.getX() + gunLocal.x + dir.getX() * 0.8,
                pos.getY() + PIVOT_Y + gunLocal.y + dir.getY() * 0.8,
                pos.getZ() + gunLocal.z + dir.getZ() * 0.8
        );

        Vector shotDir = dir.clone().add(new Vector(
                (Math.random() - 0.5) * profile.cannonSpread,
                (Math.random() - 0.5) * profile.cannonSpread,
                (Math.random() - 0.5) * profile.cannonSpread
        )).normalize();

        Set<UUID> ignored = getAllEntityIds();
        ignored.add(pilot.getUniqueId());
        projectiles.spawnBullet(muzzle, shotDir, profile.cannonSpeed, profile.cannonDamage, profile.cannonTankDamage, ignored, pilot);

        world.spawnParticle(Particle.FLAME, muzzle, 2, 0.08, 0.08, 0.08, 0.02);
        if (type == AircraftType.A10C) {
            world.playSound(muzzle, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, SoundCategory.MASTER, 1.8f, 0.52f);
            world.playSound(muzzle, Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.MASTER, 1.5f, 0.45f);
        } else {
            world.playSound(muzzle, Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.MASTER, 1.6f, 0.65f);
            world.playSound(muzzle, Sound.ITEM_CROSSBOW_SHOOT, SoundCategory.MASTER, 1.4f, 0.55f);
        }
    }

    private Quaternionf computeAirframeRotation() {
        return new Quaternionf()
                .rotateY((float) (-yaw))
                .rotateX((float) (-pitch))
                .rotateZ((float) roll);
    }

    private static Quaternionf alignQuat(Quaternionf prev, Quaternionf next) {
        if (!Float.isNaN(prev.x) && prev.dot(next) < 0.0f) {
            next.x = -next.x;
            next.y = -next.y;
            next.z = -next.z;
            next.w = -next.w;
        }
        prev.set(next);
        return next;
    }

    private static boolean quatDiffers(Quaternionf prev, Quaternionf cur) {
        if (Float.isNaN(prev.x)) return true;
        return Math.abs(prev.dot(cur)) < 0.999999f;
    }

    private void updateTransformsAndSeats() {
        Location displayOrigin = new Location(world, pos.getX(), pos.getY() + PIVOT_Y, pos.getZ());
        boolean moved = lastDisplayOrigin == null || displayOrigin.distanceSquared(lastDisplayOrigin) > 1e-6;
        if (moved) {
            lastDisplayOrigin = displayOrigin.clone();
            fuselageDisplay.teleport(displayOrigin);
            leftWingDisplay.teleport(displayOrigin);
            rightWingDisplay.teleport(displayOrigin);
            tailDisplay.teleport(displayOrigin);
            canopyDisplay.teleport(displayOrigin);
            gearDisplay.teleport(displayOrigin);
            afterburnerDisplay.teleport(displayOrigin);
        }

        Quaternionf q = alignQuat(prevAirframeQ, computeAirframeRotation());
        Vector3f fullScale = new Vector3f(AIRCRAFT_MODEL_SCALE, AIRCRAFT_MODEL_SCALE, AIRCRAFT_MODEL_SCALE);
        Vector3f hiddenScale = new Vector3f(0.001f, 0.001f, 0.001f);

        boolean qChanged = forceTransformSync || quatDiffers(lastSentQ, q);
        if (qChanged) {
            lastSentQ.set(q);
            Transformation airTx = new Transformation(new Vector3f(), q, fullScale, new Quaternionf());
            for (ItemDisplay d : new ItemDisplay[]{fuselageDisplay, leftWingDisplay, rightWingDisplay, tailDisplay}) {
                d.setInterpolationDelay(0);
                d.setTransformation(airTx);
            }
            canopyDisplay.setInterpolationDelay(0);
            canopyDisplay.setTransformation(new Transformation(new Vector3f(), q, destroyed ? hiddenScale : fullScale, new Quaternionf()));
        }

        boolean showGear = gearDeployed && !destroyed;
        if (qChanged || showGear != lastSentGearVisible) {
            lastSentGearVisible = showGear;
            gearDisplay.setInterpolationDelay(0);
            gearDisplay.setTransformation(new Transformation(new Vector3f(), q, showGear ? fullScale : hiddenScale, new Quaternionf()));
        }

        boolean showFlame = !destroyed && fuel > 0.0 && throttle > 0.70;
        float flameZ = showFlame ? (float) (0.45 + (throttle - 0.70) * 1.95) : 0.0f;
        if (qChanged || Math.abs(flameZ - lastSentFlameScale) > 0.03f) {
            lastSentFlameScale = flameZ;
            afterburnerDisplay.setInterpolationDelay(0);
            if (showFlame) {
                Vector3f abOff = q.transform(new Vector3f(0f, type.exhaustY - PIVOT_Y, type.exhaustZ));
                afterburnerDisplay.setTransformation(new Transformation(
                        abOff, q,
                        new Vector3f(AIRCRAFT_MODEL_SCALE, AIRCRAFT_MODEL_SCALE, AIRCRAFT_MODEL_SCALE * flameZ),
                        new Quaternionf()
                ));
            } else {
                afterburnerDisplay.setTransformation(new Transformation(new Vector3f(), q, hiddenScale, new Quaternionf()));
            }
        }
        forceTransformSync = false;

        // Pilot seat position (elevated unobstructed panoramic cockpit view)
        Vector3f seatOff = q.transform(new Vector3f(type.pilotX, type.pilotY - PIVOT_Y, type.pilotZ));
        Location seatLoc = new Location(world, pos.getX() + seatOff.x, pos.getY() + PIVOT_Y + seatOff.y, pos.getZ() + seatOff.z);
        teleportPreservingPassengers(pilotSeat, seatLoc);

        // Front & rear click hitboxes
        Vector3f fwdHitOff = q.transform(new Vector3f(0f, -PIVOT_Y + 0.3f, 2.2f));
        frontInteraction.teleport(new Location(world, pos.getX() + fwdHitOff.x, pos.getY() + PIVOT_Y + fwdHitOff.y, pos.getZ() + fwdHitOff.z));
        Vector3f aftHitOff = q.transform(new Vector3f(0f, -PIVOT_Y + 0.3f, -2.0f));
        rearInteraction.teleport(new Location(world, pos.getX() + aftHitOff.x, pos.getY() + PIVOT_Y + aftHitOff.y, pos.getZ() + aftHitOff.z));

        // Walkable ground colliders (tucked cleanly out of pilot view when airborne)
        for (int i = 0; i < GROUND_COLLIDERS.length; i++) {
            if (airborne) {
                teleportPreservingPassengers(colliderMounts[i], new Location(world, pos.getX(), world.getMinHeight() + 2.0, pos.getZ()));
            } else {
                float[] spec = GROUND_COLLIDERS[i];
                Vector3f cOff = q.transform(new Vector3f(spec[0], spec[1] - PIVOT_Y, spec[2]));
                teleportPreservingPassengers(colliderMounts[i], new Location(
                        world, pos.getX() + cOff.x, pos.getY() + PIVOT_Y + cOff.y - 0.15, pos.getZ() + cOff.z
                ));
            }
        }
    }

    private static void teleportPreservingPassengers(ArmorStand mount, Location loc) {
        if (mount == null || !mount.isValid()) return;
        Location target = loc.clone();
        Location cur = mount.getLocation();
        target.setYaw(cur.getYaw());
        target.setPitch(cur.getPitch());
        if (mount.getPassengers().isEmpty()) {
            mount.teleport(target);
            return;
        }
        mount.teleport(target, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }

    public Vector getForward3D() {
        double cosP = Math.cos(pitch);
        return new Vector(-Math.sin(yaw) * cosP, Math.sin(pitch), Math.cos(yaw) * cosP).normalize();
    }

    public Vector getRight3D() {
        return new Vector(-Math.cos(yaw), 0.0, -Math.sin(yaw)).normalize();
    }

    private static double normalizeYaw(double a) {
        while (a > Math.PI) a -= 2.0 * Math.PI;
        while (a < -Math.PI) a += 2.0 * Math.PI;
        return a;
    }

    public void remove() {
        removed = true;
        if (towingTarget != null) {
            towingTarget.setTowPairInternal(null, null);
            towingTarget = null;
        }
        if (towedBy != null) {
            towedBy.setTowPairInternal(null, towedBy.getTowedBy());
            towedBy = null;
        }
        clearTowDisplays();

        if (nativeHandle != 0) {
            NativePhysics.destroyAircraft(nativeHandle);
            nativeHandle = 0;
        }
        Player p = pilotSeat != null ? getPilot() : null;
        if (p != null) p.removePotionEffect(PotionEffectType.INVISIBILITY);
        syncPilotCanopyVisibility(null);

        removeSpawnedEntities();
    }
}
