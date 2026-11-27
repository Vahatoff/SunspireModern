package ru.navihacker.sunspire.tank;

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
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.navihacker.sunspire.api.TankDamageEvent;
import ru.navihacker.sunspire.api.TankDestroyEvent;
import ru.navihacker.sunspire.api.TankRefuelEvent;
import ru.navihacker.sunspire.compat.CompatManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Multi-MBT entity backed by Rust physics, multi-part ItemDisplay rendering,
 * walkable Shulker colliders, 2-person crew seats, ammo racks, and persistent wreck states.
 */
public final class TankEntity implements SunspireVehicle {

    private static final float MODEL_SCALE = 4.0f;
    private static final float PIVOT_Y = 1.00f;

    // Columns: {localX, localY_base, localZ_fwd, scale, isTurret}
    private static final float[][] COLLIDER_SPECS = {
            {0.0f, 0.05f, 2.08f, 0.92f, 0f},
            {0.92f, 0.06f, 1.05f, 1.32f, 0f},
            {-0.92f, 0.06f, 1.05f, 1.32f, 0f},
            {0.92f, 0.06f, -0.35f, 1.32f, 0f},
            {-0.92f, 0.06f, -0.35f, 1.32f, 0f},
            {0.92f, 0.06f, -1.75f, 1.32f, 0f},
            {-0.92f, 0.06f, -1.75f, 1.32f, 0f},
            {0.0f, 1.25f, 0.0f, 1.00f, 1f},
    };

    private static final NamespacedKey SHELL_KEY = new NamespacedKey("sunspire", "shell_mbt");
    private static final NamespacedKey ARTILLERY_SHELL_KEY = new NamespacedKey("sunspire", "artillery_shell");
    private static final NamespacedKey FUEL_KEY = new NamespacedKey("sunspire", "fuel_canister");
    private static final NamespacedKey SMOKE_KEY = new NamespacedKey("sunspire", "smoke_canister");
    private static final NamespacedKey TOW_KEY = new NamespacedKey("sunspire", "tow_cable");
    private static final NamespacedKey TANK_ITEM_KEY = new NamespacedKey("sunspire", "tank_item_type");
    private static final int TOW_CABLE_SEGMENTS = 5;

    private final UUID id;
    private final World world;
    private final TankType type;
    private final TankConfig config;
    private final TankConfig.TankProfile profile;
    private final ProjectileSystem projectiles;

    private double hp;
    private final double maxHp;
    private int ammo;
    private final int maxAmmo;
    private int smokeAmmo;
    private final int maxSmokeAmmo;
    private double fuel;
    private final double maxFuel;
    private boolean destroyed = false;

    private SunspireVehicle towingTarget;
    private SunspireVehicle towedBy;
    private final ItemDisplay[] towCableDisplays = new ItemDisplay[TowCableHelper.TOW_CABLE_SEGMENTS];
    private int idleWakeTicks = 40;
    private boolean groundedForSleep;
    private double prevStepY = Double.NaN;
    private double prevStepPitch = Double.NaN;
    private double prevStepRoll = Double.NaN;
    private double lastVelY = 0.0;
    private double lastGroundedFrac = 1.0;
    private final double[] contactGrid = new double[15];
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
    private boolean hadTowSpeedPenalty = false;
    private int fuelWarnCooldown = 0;

    private long nativeHandle;
    private final ByteBuffer ioByteBuffer;
    private final DoubleBuffer io;

    private final Vector pos;
    private double forwardSpeed = 0.0;
    private double hullYaw;
    private double hullPitch = 0.0;
    private double hullRoll = 0.0;
    private double relTurretYaw = 0.0;
    private double gunPitch = 0.0;
    private float recoilOffset = 0.0f;
    private double leftWheelAngle = 0.0;
    private double rightWheelAngle = 0.0;
    private int leftTrackPhase = 0;
    private int rightTrackPhase = 0;

    private int reloadTicksLeft = 0;
    private int smokeCooldownTicks = 0;
    private int tickCount = 0;
    private boolean prevGunnerSpace = false;
    private boolean pendingFire = false;
    private int gunBurstTicks = 0;
    private boolean barrelToggle = false;

    private final Quaternionf prevHullQ = new Quaternionf();
    private final Quaternionf prevTurretQ = new Quaternionf();
    private final Quaternionf prevGunQ = new Quaternionf();
    private final Quaternionf prevLeftWheelQ = new Quaternionf();
    private final Quaternionf prevRightWheelQ = new Quaternionf();

    private final Quaternionf lastSentHullQ = new Quaternionf(Float.NaN, 0, 0, 0);
    private final Quaternionf lastSentTurretQ = new Quaternionf(Float.NaN, 0, 0, 0);
    private final Quaternionf lastSentGunQ = new Quaternionf(Float.NaN, 0, 0, 0);
    private double lastSentLeftWheelAngle = Double.NaN;
    private double lastSentRightWheelAngle = Double.NaN;
    private float lastSentRecoil = Float.NaN;
    private final Vector lastSeatPos = new Vector(Double.NaN, Double.NaN, Double.NaN);
    private final Quaternionf lastSeatHullQ = new Quaternionf(Float.NaN, 0, 0, 0);
    private final Quaternionf lastSeatTurretQ = new Quaternionf(Float.NaN, 0, 0, 0);

    private ItemDisplay hullDisplay;
    private ItemDisplay turretDisplay;
    private ItemDisplay gunDisplay;
    private ItemDisplay leftTrackDisplay;
    private ItemDisplay rightTrackDisplay;
    private ItemDisplay[] leftWheels;
    private ItemDisplay[] rightWheels;
    private final ItemStack[] trackFrameItems = new ItemStack[4];

    private ArmorStand driverSeat;
    private ArmorStand gunnerSeat;
    private Interaction driverInteraction;
    private Interaction gunnerInteraction;
    private final ArmorStand[] colliderMounts = new ArmorStand[COLLIDER_SPECS.length];
    private final Shulker[] colliderBoxes = new Shulker[COLLIDER_SPECS.length];

    private Location lastDisplayOrigin;
    private boolean forceTransformSync = true;
    private boolean removed = false;
    private int invalidEntityTicks = 0;
    private boolean wasInvalidEntities = false;

    public TankEntity(Location spawnLoc, TankType type, TankConfig config, ProjectileSystem projectiles) {
        this(null, spawnLoc, type, config, projectiles, null);
    }

    public TankEntity(UUID existingId, Location spawnLoc, TankType type, TankConfig config, ProjectileSystem projectiles, VehicleStorage.VehicleSnapshot snapshot) {
        this.id = existingId != null ? existingId : UUID.randomUUID();
        this.world = spawnLoc.getWorld();
        this.type = type;
        this.config = config;
        this.profile = config.getProfile(type);
        this.projectiles = projectiles;

        this.maxHp = profile.maxHp;
        this.maxAmmo = profile.maxAmmo;
        this.maxSmokeAmmo = profile.maxSmokeAmmo;
        this.maxFuel = profile.maxFuel;

        if (snapshot != null) {
            this.hp = Math.max(0.0, Math.min(this.maxHp, snapshot.hp()));
            this.ammo = Math.max(0, Math.min(this.maxAmmo, snapshot.ammo()));
            this.smokeAmmo = Math.max(0, Math.min(this.maxSmokeAmmo, snapshot.smokeAmmo()));
            this.fuel = Math.max(0.0, Math.min(this.maxFuel, snapshot.fuel()));
            this.destroyed = snapshot.destroyed() || this.hp <= 0.0;
        } else {
            this.hp = this.maxHp;
            this.ammo = profile.startingAmmo;
            this.smokeAmmo = profile.startingSmokeAmmo;
            this.fuel = profile.startingFuel;
        }

        this.pos = spawnLoc.toVector();
        this.hullYaw = snapshot != null ? snapshot.yaw() : Math.toRadians(spawnLoc.getYaw());

        TankPhysics.SuspensionSample initialSusp = sampleFourCorners(getHullForward(), getHullRight());
        if (snapshot == null) {
            this.pos.setY(initialSusp.targetY);
        }
        this.hullPitch = initialSusp.targetPitchRad;
        this.hullRoll = initialSusp.targetRollRad;

        this.ioByteBuffer = ByteBuffer.allocateDirect(48 * 8).order(ByteOrder.nativeOrder());
        this.io = ioByteBuffer.asDoubleBuffer();

        this.nativeHandle = NativePhysics.createTank(
                pos.getX(), pos.getY(), pos.getZ(), hullYaw,
                profile.maxForwardSpeed, profile.maxReverseSpeed, profile.acceleration, profile.turnSpeedRad,
                profile.turretYawSpeedRad, profile.turretPitchSpeedRad,
                profile.minGunPitchRad, profile.maxGunPitchRad,
                profile.reloadTicks, profile.smokeCooldownTicks
        );

        for (int i = 0; i < 4; i++) {
            trackFrameItems[i] = makeModelItem("track_" + i);
        }

        spawnAllEntities(pos.toLocation(world));
        if (this.destroyed) {
            applyWreckVisuals();
        }
        updateTransformsAndSeats();
    }

    private void spawnAllEntities(Location baseLoc) {
        Location displayOrigin = baseLoc.clone();
        displayOrigin.setY(pos.getY() + PIVOT_Y);

        this.hullDisplay = spawnPart(displayOrigin, "hull");
        this.turretDisplay = spawnPart(displayOrigin, "turret");
        this.gunDisplay = spawnPart(displayOrigin, "gun");
        this.leftTrackDisplay = spawnPart(displayOrigin, "track_0");
        this.rightTrackDisplay = spawnPart(displayOrigin, "track_0");

        this.leftWheels = new ItemDisplay[type.wheelZ.length];
        this.rightWheels = new ItemDisplay[type.wheelZ.length];
        for (int i = 0; i < type.wheelZ.length; i++) {
            leftWheels[i] = spawnPart(displayOrigin, "wheel");
            rightWheels[i] = spawnPart(displayOrigin, "wheel");
        }

        this.driverSeat = spawnSeat(baseLoc, type.id + "_Driver");
        this.gunnerSeat = spawnSeat(baseLoc, type.id + "_Gunner");

        this.driverInteraction = spawnHitbox(baseLoc, 3.8f, 1.35f);
        this.gunnerInteraction = spawnHitbox(baseLoc.clone().add(0, 1.35, 0), 3.6f, 1.9f);

        for (int i = 0; i < COLLIDER_SPECS.length; i++) {
            ArmorStand mount = spawnSeat(baseLoc, type.id + "_ColMount_" + i);
            final float boxScale = COLLIDER_SPECS[i][3];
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
        this.lastSentHullQ.set(Float.NaN, 0, 0, 0);
        this.lastSentTurretQ.set(Float.NaN, 0, 0, 0);
        this.lastSentGunQ.set(Float.NaN, 0, 0, 0);
        this.lastSentLeftWheelAngle = Double.NaN;
        this.lastSentRightWheelAngle = Double.NaN;
        this.lastSentRecoil = Float.NaN;
        this.lastSeatPos.setX(Double.NaN).setY(Double.NaN).setZ(Double.NaN);
        this.lastSeatHullQ.set(Float.NaN, 0, 0, 0);
        this.lastSeatTurretQ.set(Float.NaN, 0, 0, 0);
    }

    private void respawnEntities() {
        if (removed) return;
        UUID prevDriverId = null;
        UUID prevGunnerId = null;
        Player d = driverSeat != null ? getDriver() : null;
        Player g = gunnerSeat != null ? getGunner() : null;
        if (d != null) prevDriverId = d.getUniqueId();
        if (g != null) prevGunnerId = g.getUniqueId();

        removeSpawnedEntities();
        spawnAllEntities(pos.toLocation(world));
        if (destroyed) {
            applyWreckVisuals();
        }
        updateTransformsAndSeats();

        if (!destroyed) {
            if (prevDriverId != null) {
                Player pd = Bukkit.getPlayer(prevDriverId);
                if (pd != null && pd.isOnline() && pd.getVehicle() == null) {
                    driverSeat.addPassenger(pd);
                    applyCrewInvisibility(pd);
                }
            }
            if (prevGunnerId != null) {
                Player pg = Bukkit.getPlayer(prevGunnerId);
                if (pg != null && pg.isOnline() && pg.getVehicle() == null) {
                    gunnerSeat.addPassenger(pg);
                    applyCrewInvisibility(pg);
                }
            }
        }
    }

    private void removeSpawnedEntities() {
        if (hullDisplay != null) hullDisplay.remove();
        if (turretDisplay != null) turretDisplay.remove();
        if (gunDisplay != null) gunDisplay.remove();
        if (leftTrackDisplay != null) leftTrackDisplay.remove();
        if (rightTrackDisplay != null) rightTrackDisplay.remove();
        if (leftWheels != null) {
            for (int i = 0; i < leftWheels.length; i++) {
                if (leftWheels[i] != null) leftWheels[i].remove();
                if (rightWheels != null && rightWheels[i] != null) rightWheels[i].remove();
            }
        }
        for (int i = 0; i < COLLIDER_SPECS.length; i++) {
            if (colliderMounts[i] != null) {
                colliderMounts[i].eject();
                colliderMounts[i].remove();
            }
            if (colliderBoxes[i] != null) colliderBoxes[i].remove();
        }
        if (driverSeat != null) {
            driverSeat.eject();
            driverSeat.remove();
        }
        if (gunnerSeat != null) {
            gunnerSeat.eject();
            gunnerSeat.remove();
        }
        if (driverInteraction != null) driverInteraction.remove();
        if (gunnerInteraction != null) gunnerInteraction.remove();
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
        if (hullDisplay == null || !hullDisplay.isValid()
                || turretDisplay == null || !turretDisplay.isValid()
                || gunDisplay == null || !gunDisplay.isValid()
                || leftTrackDisplay == null || !leftTrackDisplay.isValid()
                || rightTrackDisplay == null || !rightTrackDisplay.isValid()
                || driverSeat == null || !driverSeat.isValid()
                || gunnerSeat == null || !gunnerSeat.isValid()
                || driverInteraction == null || !driverInteraction.isValid()
                || gunnerInteraction == null || !gunnerInteraction.isValid()) {
            return false;
        }
        for (int i = 0; i < leftWheels.length; i++) {
            if (isEntityMissingOrInvalid(leftWheels[i]) || isEntityMissingOrInvalid(rightWheels[i])) {
                return false;
            }
        }
        for (int i = 0; i < COLLIDER_SPECS.length; i++) {
            if (isEntityMissingOrInvalid(colliderMounts[i]) || isEntityMissingOrInvalid(colliderBoxes[i])) {
                return false;
            }
        }
        return true;
    }

    private ItemStack makeModelItem(String partName) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", type.id + "/" + partName));
        item.setItemMeta(meta);
        return item;
    }

    private ItemDisplay spawnPart(Location loc, String partName) {
        return world.spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(makeModelItem(partName));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setDisplayWidth(11.0f);
            d.setDisplayHeight(7.0f);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setInterpolationDelay(0);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setPersistent(false);
            VehicleTags.tagPart(d, id);
        });
    }

    private ArmorStand spawnSeat(Location loc, String customName) {
        return world.spawn(loc, ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setMarker(true);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setCustomName(customName);
            stand.setCustomNameVisible(false);
            stand.setPersistent(false);
            VehicleTags.tagPart(stand, id);
        });
    }

    private Interaction spawnHitbox(Location loc, float width, float height) {
        return world.spawn(loc, Interaction.class, inter -> {
            inter.setInteractionWidth(width);
            inter.setInteractionHeight(height);
            inter.setResponsive(true);
            inter.setPersistent(false);
            VehicleTags.tagPart(inter, id);
        });
    }

    public UUID getId() {
        return id;
    }

    public TankType getType() {
        return type;
    }

    public boolean isRemoved() {
        return removed;
    }

    public boolean ownsEntity(UUID entityId) {
        if (entityId == null) return false;
        if ((driverSeat != null && driverSeat.getUniqueId().equals(entityId))
                || (gunnerSeat != null && gunnerSeat.getUniqueId().equals(entityId))
                || (driverInteraction != null && driverInteraction.getUniqueId().equals(entityId))
                || (gunnerInteraction != null && gunnerInteraction.getUniqueId().equals(entityId))
                || (hullDisplay != null && hullDisplay.getUniqueId().equals(entityId))
                || (turretDisplay != null && turretDisplay.getUniqueId().equals(entityId))
                || (gunDisplay != null && gunDisplay.getUniqueId().equals(entityId))
                || (leftTrackDisplay != null && leftTrackDisplay.getUniqueId().equals(entityId))
                || (rightTrackDisplay != null && rightTrackDisplay.getUniqueId().equals(entityId))) {
            return true;
        }
        if (leftWheels != null) {
            for (int i = 0; i < leftWheels.length; i++) {
                if ((leftWheels[i] != null && leftWheels[i].getUniqueId().equals(entityId))
                        || (rightWheels != null && rightWheels[i] != null && rightWheels[i].getUniqueId().equals(entityId))) {
                    return true;
                }
            }
        }
        for (int i = 0; i < COLLIDER_SPECS.length; i++) {
            if ((colliderMounts[i] != null && colliderMounts[i].getUniqueId().equals(entityId))
                    || (colliderBoxes[i] != null && colliderBoxes[i].getUniqueId().equals(entityId))) {
                return true;
            }
        }
        for (ItemDisplay d : towCableDisplays) {
            if (d != null && d.getUniqueId().equals(entityId)) {
                return true;
            }
        }
        return false;
    }

    public boolean isGunnerHitbox(UUID entityId) {
        return gunnerInteraction.getUniqueId().equals(entityId) || gunnerSeat.getUniqueId().equals(entityId);
    }

    public Player getDriver() {
        for (var e : driverSeat.getPassengers()) {
            if (e instanceof Player p) return p;
        }
        return null;
    }

    public Player getGunner() {
        for (var e : gunnerSeat.getPassengers()) {
            if (e instanceof Player p) return p;
        }
        return null;
    }

    private static void applyCrewInvisibility(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 60, 0, true, false, false));
    }

    public static ItemStack makeShellItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "shell_125mm"));
        meta.displayName(Component.text("Танковый снаряд 120/125мм", NamedTextColor.GOLD, TextDecoration.BOLD));
        meta.lore(java.util.List.of(
                Component.text("Универсальный боеприпас ОБТ Sunspire Modern", NamedTextColor.GRAY),
                Component.text("ПКМ по танку — зарядить (+1) | Shift+ПКМ — до полного БК", NamedTextColor.AQUA)
        ));
        meta.getPersistentDataContainer().set(SHELL_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack makeArtilleryShellItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "artillery_shell"));
        meta.displayName(Component.text("Гаубичный ОФ снаряд 152/155мм", NamedTextColor.RED, TextDecoration.BOLD));
        meta.lore(java.util.List.of(
                Component.text("Осколочно-фугасный боеприпас САУ Sunspire Modern", NamedTextColor.GRAY),
                Component.text("Подходит для: M109A6 Paladin, 2С35 «Коалиция-СВ»", NamedTextColor.DARK_AQUA),
                Component.text("ПКМ по САУ — зарядить (+1) | Shift+ПКМ — до полного БК", NamedTextColor.AQUA)
        ));
        meta.getPersistentDataContainer().set(ARTILLERY_SHELL_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack makeFuelItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "fuel_canister"));
        meta.displayName(Component.text("Топливная канистра (400 л)", NamedTextColor.GREEN, TextDecoration.BOLD));
        meta.lore(java.util.List.of(
                Component.text("Дизель / авиакеросин для техники Sunspire Modern", NamedTextColor.GRAY),
                Component.text("ПКМ по танку — заправить (+1) | Shift+ПКМ — до полного бака", NamedTextColor.AQUA)
        ));
        meta.getPersistentDataContainer().set(FUEL_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack makeSmokeItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "smoke_canister"));
        meta.displayName(Component.text("Дымовая граната «Туча» / НДГ", NamedTextColor.AQUA, TextDecoration.BOLD));
        meta.lore(java.util.List.of(
                Component.text("Кассета дымовой завесы для танков Sunspire Modern", NamedTextColor.GRAY),
                Component.text("ПКМ по танку — зарядить (+1) | Shift+ПКМ — до полного БК", NamedTextColor.AQUA)
        ));
        meta.getPersistentDataContainer().set(SMOKE_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack makeTowCableItem(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, Math.min(16, amount)));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "tow_cable"));
        meta.displayName(Component.text("Буксировочный трос", NamedTextColor.YELLOW, TextDecoration.BOLD));
        meta.lore(java.util.List.of(
                Component.text("Тянет любую технику — в строю или сгоревшую!", NamedTextColor.GRAY),
                Component.text("ПКМ по 1-му танку (тягач), затем ПКМ по 2-му (прицеп)", NamedTextColor.AQUA),
                Component.text("Повторный ПКМ по сцепленному танку — отцепить трос", NamedTextColor.GRAY)
        ));
        meta.getPersistentDataContainer().set(TOW_KEY, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    public static ItemStack makeTankItem(TankType type, int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, Math.min(16, amount)));
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", "tank_" + type.id));
        meta.displayName(Component.text(type.displayName, NamedTextColor.GOLD, TextDecoration.BOLD));
        meta.lore(java.util.List.of(
                Component.text("Бронетехника Sunspire Modern (" + type.cannonName + ")", NamedTextColor.GRAY),
                Component.text("ПКМ по земле — развернуть технику на позиции", NamedTextColor.AQUA)
        ));
        meta.getPersistentDataContainer().set(TANK_ITEM_KEY, PersistentDataType.STRING, type.id);
        stack.setItemMeta(meta);
        return stack;
    }

    public static CompatManager.ItemRole identifyPdcRole(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return CompatManager.ItemRole.NONE;
        var pdc = item.getItemMeta().getPersistentDataContainer();
        if (pdc.has(SHELL_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.SHELL;
        if (pdc.has(ARTILLERY_SHELL_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.ARTILLERY_SHELL;
        if (pdc.has(FUEL_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.FUEL;
        if (pdc.has(SMOKE_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.SMOKE;
        if (pdc.has(TOW_KEY, PersistentDataType.BYTE)) return CompatManager.ItemRole.TOW_CABLE;
        String tankId = pdc.get(TANK_ITEM_KEY, PersistentDataType.STRING);
        if (tankId != null) {
            TankType parsed = TankType.fromInput(tankId);
            if (parsed != null) return CompatManager.ItemRole.forTank(parsed);
        }
        return CompatManager.ItemRole.NONE;
    }

    public static boolean isShellItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        Material type = item.getType();
        if (type == Material.TNT || type == Material.FIRE_CHARGE) return true;
        return item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(SHELL_KEY, PersistentDataType.BYTE);
    }

    public static boolean isSmokeItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        if (item.getType() == Material.GUNPOWDER) return true;
        return item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(SMOKE_KEY, PersistentDataType.BYTE);
    }

    public boolean isDestroyed() {
        return destroyed;
    }

    public double getHp() {
        return hp;
    }

    public double getMaxHp() {
        return maxHp;
    }

    public int getAmmo() {
        return ammo;
    }

    public int getSmokeAmmo() {
        return smokeAmmo;
    }

    public double getMaxAmmo() {
        return maxAmmo;
    }

    public double getFuel() {
        return fuel;
    }

    public double getMaxFuel() {
        return maxFuel;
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
        return hullYaw;
    }

    @Override
    public boolean canTow() {
        return !removed && !destroyed;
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
            setTowSpeedScale(1.0);
            hadTowSpeedPenalty = false;
        }
    }

    @Override
    public void applyTowStep(double newX, double newZ, double newYaw, double signedRollDist) {
        wakeIdle();
        if (nativeHandle != 0) {
            NativePhysics.applyTowStep(nativeHandle, newX, newZ, newYaw, signedRollDist);
        }
        pos.setX(newX);
        pos.setZ(newZ);
        hullYaw = newYaw;
    }

    @Override
    public void setTowSpeedScale(double scale) {
        if (nativeHandle != 0) {
            NativePhysics.setSpeedScale(nativeHandle, scale);
            if (scale < 0.999) {
                hadTowSpeedPenalty = true;
            }
        }
    }

    public double addFuel(double liters, Player actor) {
        if (destroyed || removed || liters <= 0.0 || fuel >= maxFuel) return 0.0;
        double added = Math.min(maxFuel - fuel, liters);
        fuel += added;
        Bukkit.getPluginManager().callEvent(new TankRefuelEvent(this, actor, added));
        return added;
    }

    public double repair(double amount) {
        if (destroyed || removed || amount <= 0.0 || hp >= maxHp) return 0.0;
        wakeIdle();
        double gained = Math.min(maxHp - hp, amount);
        hp += gained;
        return gained;
    }

    public boolean tryRefuel(Player player, ItemStack hand, boolean fillAll) {
        return TankManager.refuelVehicle(this, player, hand, config.fuelPerCanister, null, fillAll, NamedTextColor.GREEN);
    }

    public boolean ownsAny(Set<UUID> ids) {
        if (ids == null || ids.isEmpty()) return false;
        for (UUID uid : ids) {
            if (ownsEntity(uid)) return true;
        }
        return false;
    }

    public boolean containsArmorPoint(Vector pt) {
        Vector rel = pt.clone().subtract(pos);
        Quaternionf invHull = new Quaternionf(computeHullRotation()).invert();
        Vector3f local = invHull.transform(new Vector3f((float) rel.getX(), (float) rel.getY(), (float) rel.getZ()));
        boolean inHull = Math.abs(local.x) <= 1.98f && local.y >= -0.15f && local.y <= 1.50f && local.z >= -3.65f && local.z <= 3.70f;
        boolean inTurret = Math.abs(local.x) <= 1.78f && local.y > 1.50f && local.y <= 2.58f
                && local.z >= (-2.55f + type.turretRingZ) && local.z <= (2.15f + type.turretRingZ);
        return inHull || inTurret;
    }

    public boolean tryLoadShell(Player player, ItemStack hand, boolean fillRack) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " уничтожен — заряжать нельзя!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return false;
        }
        if (type.role == TankType.VehicleRole.SPAAG) {
            player.sendActionBar(Component.text("Для ЗСУ " + type.shortName + " нужна лента автопушки (/tank ammo)!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        if (type.role == TankType.VehicleRole.SPG) {
            player.sendActionBar(Component.text("Для САУ " + type.shortName + " нужны гаубичные ОФ-снаряды (/tank he)!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        if (ammo >= maxAmmo) {
            player.sendActionBar(Component.text("Боекомплект полон (" + ammo + "/" + maxAmmo + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int space = maxAmmo - ammo;
        int want = fillRack ? Math.min(space, hand.getAmount()) : 1;
        ammo += want;
        if (player.getGameMode() != GameMode.CREATIVE) {
            int left = hand.getAmount() - want;
            if (left <= 0) {
                player.getInventory().setItemInMainHand(null);
            } else {
                hand.setAmount(left);
            }
        }
        world.playSound(pos.toLocation(world), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 1.2f, 1.15f);
        world.playSound(pos.toLocation(world), Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.MASTER, 1.1f, 0.85f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Заряжено +" + want + " сн. | БК: " + ammo + "/" + maxAmmo, NamedTextColor.GREEN));
        return true;
    }

    public boolean tryLoadArtilleryShell(Player player, ItemStack hand, boolean fillRack) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " уничтожен — заряжать нельзя!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return false;
        }
        if (type.role != TankType.VehicleRole.SPG) {
            player.sendActionBar(Component.text("Гаубичные снаряды подходят только для САУ (Paladin / Коалиция-СВ)!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        if (ammo >= maxAmmo) {
            player.sendActionBar(Component.text("Боекомплект САУ полон (" + ammo + "/" + maxAmmo + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int space = maxAmmo - ammo;
        int want = fillRack ? Math.min(space, hand.getAmount()) : 1;
        ammo += want;
        if (player.getGameMode() != GameMode.CREATIVE) {
            int left = hand.getAmount() - want;
            if (left <= 0) {
                player.getInventory().setItemInMainHand(null);
            } else {
                hand.setAmount(left);
            }
        }
        world.playSound(pos.toLocation(world), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 1.25f, 0.9f);
        world.playSound(pos.toLocation(world), Sound.ITEM_ARMOR_EQUIP_NETHERITE, SoundCategory.MASTER, 1.1f, 0.8f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Заряжено ОФ +" + want + " | БК: " + ammo + "/" + maxAmmo, NamedTextColor.GOLD));
        return true;
    }

    public boolean tryLoadAutocannonAmmo(Player player, ItemStack hand, boolean fillAll) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " уничтожен — заряжать нельзя!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return false;
        }
        if (type.role != TankType.VehicleRole.SPAAG) {
            player.sendActionBar(Component.text("Для " + type.shortName + " нужны снаряды (/tank shell), а не лента автопушки!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        if (ammo >= maxAmmo) {
            player.sendActionBar(Component.text("Лента автопушки полна (" + ammo + "/" + maxAmmo + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int perBox = 100;
        int boxesNeeded = Math.max(1, (int) Math.ceil((maxAmmo - ammo) / (double) perBox));
        int want = fillAll ? Math.min(boxesNeeded, hand.getAmount()) : 1;
        int before = ammo;
        ammo = Math.min(maxAmmo, ammo + want * perBox);
        int added = ammo - before;
        if (added <= 0) return false;

        if (player.getGameMode() != GameMode.CREATIVE) {
            int left = hand.getAmount() - want;
            if (left <= 0) {
                player.getInventory().setItemInMainHand(null);
            } else {
                hand.setAmount(left);
            }
        }
        world.playSound(pos.toLocation(world), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 1.2f, 1.2f);
        world.playSound(pos.toLocation(world), Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.MASTER, 1.1f, 0.9f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Заряжена лента +" + added + " сн. | БК: " + ammo + "/" + maxAmmo, NamedTextColor.GREEN));
        return true;
    }

    public boolean tryLoadSmoke(Player player, ItemStack hand, boolean fillRack) {
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " уничтожен — заряжать нельзя!", NamedTextColor.RED));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 0.7f);
            return false;
        }
        if (smokeAmmo >= maxSmokeAmmo) {
            player.sendActionBar(Component.text("Дымовые кассеты полны (" + smokeAmmo + "/" + maxSmokeAmmo + ")!", NamedTextColor.YELLOW));
            player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return false;
        }
        int space = maxSmokeAmmo - smokeAmmo;
        int want = fillRack ? Math.min(space, hand.getAmount()) : 1;
        smokeAmmo += want;
        if (player.getGameMode() != GameMode.CREATIVE) {
            int left = hand.getAmount() - want;
            if (left <= 0) {
                player.getInventory().setItemInMainHand(null);
            } else {
                hand.setAmount(left);
            }
        }
        world.playSound(pos.toLocation(world), Sound.BLOCK_PISTON_EXTEND, SoundCategory.MASTER, 1.1f, 1.25f);
        world.playSound(pos.toLocation(world), Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.MASTER, 1.0f, 1.1f);
        player.sendActionBar(Component.text("[" + type.shortName + "] Заряжено дымов +" + want + " | Запас: " + smokeAmmo + "/" + maxSmokeAmmo, NamedTextColor.AQUA));
        return true;
    }

    public void applyBulletDamage(double damage, Location impactLoc) {
        applyDamage(damage, impactLoc, true);
    }

    public void applyExplosionDamage(double damage, Location blastLoc) {
        applyDamage(damage, blastLoc, false);
    }

    private void applyDamage(double damage, Location blastLoc, boolean bulletHit) {
        if (removed || destroyed || damage <= 0.0) return;
        wakeIdle();

        double armorScale = bulletHit ? profile.bulletDamageMultiplier : profile.shellDamageMultiplier;
        TankDamageEvent dmgEvent = new TankDamageEvent(this, damage * armorScale, blastLoc);
        Bukkit.getPluginManager().callEvent(dmgEvent);
        if (dmgEvent.isCancelled() || dmgEvent.getDamage() <= 0.0) return;
        double finalDamage = dmgEvent.getDamage();

        hp = Math.max(0.0, hp - finalDamage);
        Location fxLoc = blastLoc != null ? blastLoc : pos.toLocation(world).add(0, 1.2, 0);
        world.spawnParticle(Particle.CRIT, fxLoc, 16, 0.7, 0.5, 0.7, 0.3);
        world.spawnParticle(Particle.LAVA, fxLoc, 8, 0.5, 0.3, 0.5, 0.1);
        world.playSound(fxLoc, Sound.ENTITY_IRON_GOLEM_HURT, SoundCategory.MASTER, 2.2f, 0.65f);
        world.playSound(fxLoc, Sound.BLOCK_ANVIL_LAND, SoundCategory.MASTER, 1.5f, 0.8f);

        Player d = getDriver();
        Player g = getGunner();
        Component dmgMsg = Component.text(
                String.format("⚠ [%s] ПОПАДАНИЕ (-%.0f ХП) | Броня: %.0f/%.0f", type.shortName, finalDamage, hp, maxHp),
                hp <= maxHp * 0.35 ? NamedTextColor.RED : NamedTextColor.GOLD
        );
        if (d != null) d.sendMessage(dmgMsg);
        if (g != null) g.sendMessage(dmgMsg);

        if (hp <= 0.0) {
            triggerDestruction();
        } else if (nativeHandle != 0) {
            double shock = Math.min(0.14, finalDamage * 0.0018);
            NativePhysics.applyShock(nativeHandle, shock, (Math.random() - 0.5) * 0.06, (Math.random() - 0.5) * 0.06);
        }
    }

    private void triggerDestruction() {
        if (destroyed) return;
        destroyed = true;
        wakeIdle();
        forwardSpeed = 0.0;
        recoilOffset = 0.0f;
        if (towingTarget != null) {
            towingTarget.setTowPairInternal(null, null);
            setTowPairInternal(null, this.towedBy);
        }
        Bukkit.getPluginManager().callEvent(new TankDestroyEvent(this));

        Player d = getDriver();
        Player g = getGunner();
        if (d != null) {
            driverSeat.removePassenger(d);
            d.removePotionEffect(PotionEffectType.INVISIBILITY);
            d.damage(6.0);
            d.teleport(getExitDeckLocation().add(0, 0.5, 0));
            d.setVelocity(new Vector(0.25, 0.45, 0.25));
            d.sendMessage(Component.text("💥 Ваш " + type.displayName + " уничтожен!", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        }
        if (g != null) {
            gunnerSeat.removePassenger(g);
            g.removePotionEffect(PotionEffectType.INVISIBILITY);
            g.damage(6.0);
            g.teleport(getExitDeckLocation().add(0, 0.8, 0));
            g.setVelocity(new Vector(-0.25, 0.55, -0.25));
            g.sendMessage(Component.text("💥 Ваш " + type.displayName + " уничтожен!", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        }

        applyWreckVisuals();

        if (nativeHandle != 0) {
            NativePhysics.applyShock(nativeHandle, 0.18, -0.08, 0.09);
        }
        forceTransformSync = true;
        updateTransformsAndSeats();

        Location blast = pos.toLocation(world).add(0, 1.5, 0);
        float cookOffPower = (float) Math.min(6.0, 2.8 + ammo * 0.15);
        ammo = 0;
        smokeAmmo = 0;
        projectiles.runWithSuppressedExplodeEvents(() ->
                world.createExplosion(blast, cookOffPower, false, false)
        );
        world.spawnParticle(Particle.EXPLOSION_EMITTER, blast, 4, 1.2, 0.8, 1.2, 0.0);
        world.spawnParticle(Particle.FLAME, blast, 45, 1.4, 1.0, 1.4, 0.12);
        world.playSound(blast, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 10.0f, 0.45f);
        world.playSound(blast, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.MASTER, 8.0f, 0.4f);
    }

    private void applyWreckVisuals() {
        hullDisplay.setItemStack(makeModelItem("hull_wreck"));
        turretDisplay.setItemStack(makeModelItem("turret_wreck"));
        gunDisplay.setItemStack(makeModelItem("gun_wreck"));
        leftTrackDisplay.setItemStack(makeModelItem("track_wreck"));
        rightTrackDisplay.setItemStack(makeModelItem("track_wreck"));
        ItemStack wheelWreck = makeModelItem("wheel_wreck");
        for (int i = 0; i < leftWheels.length; i++) {
            leftWheels[i].setItemStack(wheelWreck);
            rightWheels[i].setItemStack(wheelWreck);
        }
        forceTransformSync = true;
    }

    public boolean trySwapDriverToGunner(Player player) {
        if (destroyed || getGunner() != null || !player.equals(getDriver())) return false;
        driverSeat.removePassenger(player);
        gunnerSeat.addPassenger(player);
        applyCrewInvisibility(player);
        player.sendMessage(Component.text("Пересели на место наводчика (" + type.cannonName + "). ЛКМ/ПКМ/Пробел — огонь | F — дымы", NamedTextColor.GOLD));
        return true;
    }

    public void boardPlayer(Player player, boolean preferGunner) {
        if (removed) return;
        if (destroyed) {
            player.sendActionBar(Component.text(type.shortName + " уничтожен — залезть внутрь нельзя!", NamedTextColor.RED));
            return;
        }
        if (player.getVehicle() != null) return;
        wakeIdle();

        Player curDriver = getDriver();
        Player curGunner = getGunner();

        if (preferGunner) {
            if (curGunner == null) {
                gunnerSeat.addPassenger(player);
                applyCrewInvisibility(player);
                player.sendMessage(Component.text("Вы заняли место наводчика (" + type.displayName + "). ЛКМ/ПКМ/Пробел — выстрел, F — дым.", NamedTextColor.GOLD));
                return;
            }
            if (curDriver == null) {
                driverSeat.addPassenger(player);
                applyCrewInvisibility(player);
                player.sendMessage(Component.text("Вы заняли место мехвода (" + type.displayName + "). WASD — движение, Пробел — тормоз.", NamedTextColor.GREEN));
                return;
            }
        } else {
            if (curDriver == null) {
                driverSeat.addPassenger(player);
                applyCrewInvisibility(player);
                player.sendMessage(Component.text("Вы заняли место мехвода (" + type.displayName + "). WASD — движение, Пробел — тормоз, F — пересесть к орудию.", NamedTextColor.GREEN));
                return;
            }
            if (curGunner == null) {
                gunnerSeat.addPassenger(player);
                applyCrewInvisibility(player);
                player.sendMessage(Component.text("Место мехвода занято — вы пересели к наводчику (" + type.displayName + ").", NamedTextColor.GOLD));
                return;
            }
        }
        player.sendActionBar(Component.text("Экипаж " + type.shortName + " (2/2) уже укомплектован!", NamedTextColor.RED));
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
            lastSeatPos.setX(Double.NaN).setY(Double.NaN).setZ(Double.NaN);
            wakeIdle();
        }
        tickCount++;
        if (idleWakeTicks > 0) idleWakeTicks--;

        if (destroyed) {
            if (tickCount - wreckNearCheckTick >= 10) {
                wreckNearCheckTick = tickCount;
                cachedWreckPlayerNear = hasNearbyPlayer(64.0 * 64.0);
            }
            if (cachedWreckPlayerNear) {
                if (tickCount % 2 == 0) {
                    Location hullFire = pos.toLocation(world).add(0, 1.45, 0);
                    world.spawnParticle(Particle.FLAME, hullFire, 4, 0.75, 0.35, 1.15, 0.02);
                    world.spawnParticle(Particle.SMALL_FLAME, hullFire.clone().add(0, 0.5, 0), 5, 0.5, 0.3, 0.6, 0.01);
                    world.spawnParticle(Particle.LARGE_SMOKE, hullFire.clone().add(0, 0.7, 0), 4, 0.6, 0.5, 0.7, 0.03);
                }
                if (tickCount % 6 == 0) {
                    Location plume = pos.toLocation(world).add(0, 2.3, 0);
                    world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, plume, 2, 0.35, 0.3, 0.35, 0.04);
                    world.spawnParticle(Particle.LAVA, pos.toLocation(world).add(0, 1.6, 0), 1, 0.6, 0.3, 0.8, 0.0);
                }
                if (tickCount % 30 == 0) {
                    world.playSound(pos.toLocation(world), Sound.BLOCK_FIRE_AMBIENT, SoundCategory.MASTER, 1.0f, 0.8f);
                }
            }
        } else if (smokeCooldownTicks > 0) {
            smokeCooldownTicks--;
        }

        if (fuelWarnCooldown > 0) fuelWarnCooldown--;

        Player driver = destroyed ? null : getDriver();
        Player gunner = destroyed ? null : getGunner();

        boolean idleSleep = driver == null && gunner == null
                && towingTarget == null && towedBy == null
                && !pendingFire && gunBurstTicks <= 0 && reloadTicksLeft <= 0
                && smokeCooldownTicks <= 0 && fuelWarnCooldown <= 0 && idleWakeTicks <= 0
                && Math.abs(forwardSpeed) < 0.002 && Math.abs(recoilOffset) < 0.002f
                && groundedForSleep;
        if (idleSleep && (tickCount % 20) != 0) {
            return;
        }

        if (!destroyed && tickCount % 40 == 0) {
            if (driver != null) applyCrewInvisibility(driver);
            if (gunner != null) applyCrewInvisibility(gunner);
        }

        boolean w = false, s = false, a = false, d = false, brake = destroyed;
        if (driver != null) {
            var input = driver.getCurrentInput();
            if (fuel > 0.0) {
                w = input.isForward();
                s = input.isBackward();
                a = input.isLeft();
                d = input.isRight();
                brake = input.isJump();

                double towMult = towingTarget != null ? 1.45 : 1.0;
                double moveDist = Math.abs(forwardSpeed);
                double burn = (profile.fuelIdlePerTick + moveDist * profile.fuelBurnPerBlock) * towMult;
                if (w || s || a || d) {
                    burn += profile.fuelIdlePerTick * 1.5;
                }
                fuel = Math.max(0.0, fuel - burn);
                if (fuel <= 0.0) {
                    driver.playSound(driver.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 0.55f);
                    driver.sendMessage(Component.text("⛽ [" + type.shortName + "] Двигатель заглох — закончилось топливо! Заправьте канистрой (ПКМ).", NamedTextColor.RED));
                }
            } else {
                brake = input.isJump();
                if ((input.isForward() || input.isBackward() || input.isLeft() || input.isRight()) && fuelWarnCooldown <= 0) {
                    driver.playSound(driver.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.7f, 0.65f);
                    fuelWarnCooldown = 25;
                }
            }
        }

        double targetWorldYaw = hullYaw + relTurretYaw;
        double targetGunPitch = gunPitch;
        if (gunner != null) {
            targetWorldYaw = Math.toRadians(gunner.getLocation().getYaw());
            targetGunPitch = -Math.toRadians(gunner.getLocation().getPitch());
            boolean space = gunner.getCurrentInput().isJump();
            if (space && !prevGunnerSpace) {
                fireCannon(gunner);
            }
            if (type.role == TankType.VehicleRole.SPAAG && space && ammo > 0) {
                gunBurstTicks = Math.max(gunBurstTicks, 2);
            }
            prevGunnerSpace = space;
        } else {
            gunBurstTicks = 0;
        }
        if (type.role == TankType.VehicleRole.SPAAG && gunBurstTicks > 0 && !destroyed) {
            gunBurstTicks--;
            if (ammo > 0 && reloadTicksLeft <= 0) {
                pendingFire = true;
            }
        }

        Vector forward = getHullForward();
        Vector right = getHullRight();
        TankPhysics.sampleContactGrid(world, pos, forward, right, hullPitch, hullRoll, lastVelY, contactGrid);
        boolean airborneNow = lastGroundedFrac <= 0.05;
        Vector nextPos = pos.clone().add(forward.clone().multiply(forwardSpeed));
        boolean wallBlocked = TankPhysics.resolveWallCollision(
                world, nextPos, forward, right, forwardSpeed, !destroyed && config.breakFragileBlocks, airborneNow
        );
        boolean sideBlockedLeft = TankPhysics.isSideBlocked(world, pos, forward, right, -1.0, !destroyed && config.breakFragileBlocks);
        boolean sideBlockedRight = TankPhysics.isSideBlocked(world, pos, forward, right, 1.0, !destroyed && config.breakFragileBlocks);

        io.put(0, w ? 1.0 : 0.0);
        io.put(1, s ? 1.0 : 0.0);
        io.put(2, a ? 1.0 : 0.0);
        io.put(3, d ? 1.0 : 0.0);
        io.put(4, brake ? 1.0 : 0.0);
        io.put(5, targetWorldYaw);
        io.put(6, targetGunPitch);
        io.put(7, gunner != null ? 1.0 : 0.0);
        for (int i = 0; i < 15; i++) {
            io.put(8 + i, contactGrid[i]);
        }
        io.put(23, wallBlocked ? 1.0 : 0.0);
        io.put(24, (!destroyed && pendingFire) ? 1.0 : 0.0);
        io.put(25, destroyed ? 1.0 : 0.0);
        io.put(26, sideBlockedLeft ? 1.0 : 0.0);
        io.put(27, sideBlockedRight ? 1.0 : 0.0);
        pendingFire = false;

        NativePhysics.stepTank(nativeHandle, ioByteBuffer);

        pos.setX(io.get(28));
        pos.setY(io.get(29));
        pos.setZ(io.get(30));
        forwardSpeed = io.get(31);
        hullYaw = io.get(32);
        hullPitch = io.get(33);
        hullRoll = io.get(34);
        relTurretYaw = io.get(35);
        gunPitch = io.get(36);
        recoilOffset = (float) io.get(37);
        leftWheelAngle = io.get(38);
        rightWheelAngle = io.get(39);
        double leftScroll = io.get(40);
        double rightScroll = io.get(41);
        int prevReload = reloadTicksLeft;
        reloadTicksLeft = (int) Math.round(io.get(42));
        boolean didFire = io.get(44) > 0.5;
        lastGroundedFrac = io.get(45);
        double landingImpact = io.get(46);
        lastVelY = io.get(47);

        groundedForSleep = !Double.isNaN(prevStepY)
                && Math.abs(pos.getY() - prevStepY) < 0.0015
                && Math.abs(lastVelY) < 0.006
                && lastGroundedFrac > 0.05
                && !Double.isNaN(prevStepPitch)
                && Math.abs(hullPitch - prevStepPitch) < 0.002
                && Math.abs(hullRoll - prevStepRoll) < 0.002;
        prevStepY = pos.getY();
        prevStepPitch = hullPitch;
        prevStepRoll = hullRoll;

        if (landingImpact > 0.28) {
            Location impactLoc = pos.toLocation(world);
            float vol = (float) Math.min(2.6, 0.7 + landingImpact * 1.4);
            world.playSound(impactLoc, Sound.ENTITY_IRON_GOLEM_DAMAGE, SoundCategory.MASTER, vol, 0.55f);
            world.playSound(impactLoc, Sound.BLOCK_STONE_BREAK, SoundCategory.MASTER, vol * 0.85f, 0.7f);
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, impactLoc.clone().add(0, 0.25, 0), 14, 1.5, 0.2, 1.5, 0.04);
            world.spawnParticle(Particle.CRIT, impactLoc.clone().add(0, 0.4, 0), 10, 1.4, 0.25, 1.4, 0.12);
        }

        if (type.role != TankType.VehicleRole.SPAAG && prevReload > 0 && reloadTicksLeft == 0 && gunner != null) {
            gunner.playSound(gunner.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 0.9f, 1.3f);
        }

        if (didFire) {
            spawnMuzzleBlastAndShell(driver, gunner);
        }

        if (!destroyed) {
            int newLeftPhase = ((int) Math.floor(leftScroll) % 4 + 4) % 4;
            int newRightPhase = ((int) Math.floor(rightScroll) % 4 + 4) % 4;
            if (newLeftPhase != leftTrackPhase) {
                leftTrackPhase = newLeftPhase;
                leftTrackDisplay.setItemStack(trackFrameItems[leftTrackPhase]);
            }
            if (newRightPhase != rightTrackPhase) {
                rightTrackPhase = newRightPhase;
                rightTrackDisplay.setItemStack(trackFrameItems[rightTrackPhase]);
            }

            Set<UUID> immune = new HashSet<>();
            immune.add(driverSeat.getUniqueId());
            immune.add(gunnerSeat.getUniqueId());
            for (int i = 0; i < COLLIDER_SPECS.length; i++) {
                immune.add(colliderMounts[i].getUniqueId());
                immune.add(colliderBoxes[i].getUniqueId());
            }
            if (driver != null) immune.add(driver.getUniqueId());
            if (gunner != null) immune.add(gunner.getUniqueId());
            projectiles.runWithWeaponDamage(() ->
                    TankPhysics.handleRamming(world, pos, getHullForward(), forwardSpeed, config.ramDamage, immune, driver)
            );
        }

        updateTransformsAndSeats();

        if (destroyed) {
            return;
        }

        if (fuel > 0.0) {
            TankEffects.playEngineAndTrackEffects(world, pos, getHullForward(), getHullRight(), forwardSpeed, tickCount);
        }
        if (hp < maxHp * 0.45 && tickCount % 4 == 0) {
            Vector rear = getHullForward().multiply(-2.4);
            world.spawnParticle(Particle.LARGE_SMOKE, pos.getX() + rear.getX(), pos.getY() + 1.5, pos.getZ() + rear.getZ(), 2, 0.35, 0.2, 0.35, 0.02);
        }
        String towHud = null;
        if (towingTarget != null) {
            towHud = "Буксир: " + towingTarget.getShortName();
        } else if (towedBy != null) {
            towHud = "На буксире у " + towedBy.getShortName();
        }
        if (driver != null) {
            TankEffects.sendDriverHud(type, driver, forwardSpeed, gunner, hp, maxHp, fuel, maxFuel, towHud, ammo, maxAmmo, smokeAmmo, maxSmokeAmmo);
        }
        if (gunner != null) {
            TankEffects.sendGunnerHud(
                    type,
                    gunner,
                    Math.toDegrees(relTurretYaw),
                    Math.toDegrees(gunPitch),
                    reloadTicksLeft,
                    profile.reloadTicks,
                    smokeCooldownTicks,
                    hp,
                    maxHp,
                    ammo,
                    maxAmmo,
                    smokeAmmo,
                    maxSmokeAmmo
            );
        }
    }

    private TankPhysics.SuspensionSample sampleFourCorners(Vector forward, Vector right) {
        return TankPhysics.sampleFourCorners(world, pos, forward, right, 2.55, 1.45);
    }

    public void fireCannon(Player gunner) {
        if (destroyed) return;
        if (ammo <= 0) {
            gunner.playSound(gunner.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.9f, 0.8f);
            String msg = switch (type.role) {
                case SPAAG -> "БОЕКОМПЛЕКТ ПУСТ (0/" + maxAmmo + ") — зарядите ленту автопушки ПКМ!";
                case SPG -> "БОЕКОМПЛЕКТ ПУСТ (0/" + maxAmmo + ") — зарядите гаубичные ОФ-снаряды ПКМ!";
                case MBT -> "БОЕКОМПЛЕКТ ПУСТ (0/" + maxAmmo + ") — зарядите снаряды ПКМ!";
            };
            gunner.sendActionBar(Component.text(msg, NamedTextColor.RED, TextDecoration.BOLD));
            return;
        }
        if (type.role == TankType.VehicleRole.SPAAG) {
            gunBurstTicks = 6;
            if (reloadTicksLeft <= 0) {
                pendingFire = true;
            }
            return;
        }
        if (reloadTicksLeft > 0) {
            gunner.playSound(gunner.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.2f);
            return;
        }
        pendingFire = true;
    }

    private void spawnMuzzleBlastAndShell(Player driver, Player gunner) {
        ammo = Math.max(0, ammo - 1);
        Quaternionf hullRot = computeHullRotation();
        Quaternionf turretRot = computeTurretRotation();
        Quaternionf gunRot = computeGunRotation();
        Vector3f localDir = gunRot.transform(new Vector3f(0, 0, 1));
        Vector barrelDir = new Vector(localDir.x, localDir.y, localDir.z).normalize();

        Vector3f ringOffset = hullRot.transform(new Vector3f(0f, 0f, type.turretRingZ));
        Vector3f trunnionOffset = ringOffset.add(turretRot.transform(new Vector3f(0f, type.gunPivotY, type.gunPivotZ)));
        double originY = pos.getY() + PIVOT_Y;
        Vector trunnionPos = new Vector(pos.getX() + trunnionOffset.x, originY + trunnionOffset.y, pos.getZ() + trunnionOffset.z);

        Set<UUID> ignored = new HashSet<>();
        ignored.add(driverSeat.getUniqueId());
        ignored.add(gunnerSeat.getUniqueId());
        for (int i = 0; i < COLLIDER_SPECS.length; i++) {
            ignored.add(colliderMounts[i].getUniqueId());
            ignored.add(colliderBoxes[i].getUniqueId());
        }
        if (driver != null) ignored.add(driver.getUniqueId());
        if (gunner != null) ignored.add(gunner.getUniqueId());

        if (type.role == TankType.VehicleRole.SPAAG) {
            float side = (barrelToggle ? 1.0f : -1.0f) * type.twinBarrelOffsetX;
            barrelToggle = !barrelToggle;
            Vector3f latVec = gunRot.transform(new Vector3f(side, 0f, 0f));
            Vector muzzleVec = trunnionPos.add(barrelDir.clone().multiply(type.barrelLength))
                    .add(new Vector(latVec.x, latVec.y, latVec.z));
            Location muzzleLoc = muzzleVec.toLocation(world);

            Vector spreadDir = barrelDir.clone().add(new Vector(
                    (Math.random() - 0.5) * 0.016,
                    (Math.random() - 0.5) * 0.016,
                    (Math.random() - 0.5) * 0.016
            )).normalize();

            world.spawnParticle(Particle.FLAME, muzzleLoc, 4, 0.06, 0.06, 0.06, 0.02);
            world.spawnParticle(Particle.SMOKE, muzzleLoc, 3, 0.08, 0.08, 0.08, 0.02);
            world.playSound(muzzleLoc, Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.MASTER, 2.2f, 0.65f);
            world.playSound(muzzleLoc, Sound.BLOCK_ANVIL_PLACE, SoundCategory.MASTER, 1.0f, 1.55f);

            projectiles.spawnBullet(muzzleLoc, spreadDir, profile.muzzleVelocity, profile.airDamage, profile.shellBlastDamage, ignored, gunner);
            return;
        }

        Location chamberLoc = trunnionPos.clone()
                .add(barrelDir.clone().multiply(Math.min(2.5, type.barrelLength * 0.5)))
                .toLocation(world);
        Vector muzzleVec = trunnionPos.add(barrelDir.clone().multiply(type.barrelLength));
        Location muzzleLoc = muzzleVec.toLocation(world);
        TankEffects.playMuzzleBlast(muzzleLoc, barrelDir, driver, gunner);
        projectiles.spawnShell(chamberLoc, muzzleLoc, barrelDir, ignored, profile, gunner);
    }

    public void deploySmoke(Player gunner) {
        if (destroyed) return;
        if (smokeAmmo <= 0) {
            gunner.playSound(gunner.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.9f, 0.8f);
            gunner.sendActionBar(Component.text("ДЫМОВЫЕ ГРАНАТЫ ЗАКОНЧИЛИСЬ (0/" + maxSmokeAmmo + ") — зарядите ПКМ!", NamedTextColor.RED, TextDecoration.BOLD));
            return;
        }
        if (smokeCooldownTicks > 0) {
            gunner.playSound(gunner.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.0f);
            return;
        }
        smokeAmmo = Math.max(0, smokeAmmo - 1);
        smokeCooldownTicks = profile.smokeCooldownTicks;

        Quaternionf hullRot = computeHullRotation();
        Quaternionf turretRot = computeTurretRotation();
        Vector3f ringOffset = hullRot.transform(new Vector3f(0f, 0f, type.turretRingZ));
        Vector3f f = turretRot.transform(new Vector3f(0, 0, 1));
        Vector3f r = turretRot.transform(new Vector3f(-1, 0, 0));
        Vector tFwd = new Vector(f.x, f.y, f.z).normalize();
        Vector tRight = new Vector(r.x, r.y, r.z).normalize();

        Location origin = pos.toLocation(world).add(ringOffset.x, 2.5 + ringOffset.y, ringOffset.z);
        world.playSound(origin, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.MASTER, 2.5f, 0.65f);
        world.playSound(origin, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 1.2f, 1.55f);
        world.spawnParticle(Particle.CLOUD, origin, 24, 1.2, 0.6, 1.2, 0.06);
        world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, origin, 16, 1.0, 0.5, 1.0, 0.04);
        projectiles.spawnSmokeSalvo(origin, tFwd, tRight);
    }

    private static Quaternionf alignQuat(Quaternionf prev, Quaternionf next) {
        if (prev.dot(next) < 0.0f) {
            next.set(-next.x, -next.y, -next.z, -next.w);
        }
        prev.set(next);
        return next;
    }

    private Quaternionf computeHullRotation() {
        return new Quaternionf()
                .rotateY((float) (-hullYaw))
                .rotateX((float) (-hullPitch))
                .rotateZ((float) hullRoll);
    }

    private Quaternionf computeTurretRotation() {
        return new Quaternionf(computeHullRotation())
                .rotateY((float) (-relTurretYaw));
    }

    private Quaternionf computeGunRotation() {
        return new Quaternionf(computeTurretRotation())
                .rotateX((float) (-gunPitch));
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
        }

        Quaternionf hullRot = alignQuat(prevHullQ, computeHullRotation());
        Quaternionf turretRot = alignQuat(prevTurretQ, computeTurretRotation());
        Quaternionf gunRot = alignQuat(prevGunQ, computeGunRotation());
        Vector3f scale = new Vector3f(MODEL_SCALE, MODEL_SCALE, MODEL_SCALE);

        boolean hullChanged = forceTransformSync || quatDiffers(lastSentHullQ, hullRot);
        boolean turretChanged = forceTransformSync || quatDiffers(lastSentTurretQ, turretRot) || hullChanged;
        boolean gunChanged = forceTransformSync || quatDiffers(lastSentGunQ, gunRot)
                || Float.isNaN(lastSentRecoil) || Math.abs(recoilOffset - lastSentRecoil) > 1e-4f || hullChanged;
        boolean wheelsChanged = forceTransformSync || hullChanged
                || Double.isNaN(lastSentLeftWheelAngle) || Math.abs(leftWheelAngle - lastSentLeftWheelAngle) > 1e-4
                || Math.abs(rightWheelAngle - lastSentRightWheelAngle) > 1e-4;
        forceTransformSync = false;

        if (moved) {
            hullDisplay.teleport(displayOrigin);
            turretDisplay.teleport(displayOrigin);
            gunDisplay.teleport(displayOrigin);
            leftTrackDisplay.teleport(displayOrigin);
            rightTrackDisplay.teleport(displayOrigin);
            for (int i = 0; i < leftWheels.length; i++) {
                leftWheels[i].teleport(displayOrigin);
                rightWheels[i].teleport(displayOrigin);
            }
        }

        if (hullChanged) {
            lastSentHullQ.set(hullRot);
            hullDisplay.setInterpolationDelay(0);
            hullDisplay.setTransformation(new Transformation(new Vector3f(0, 0, 0), hullRot, scale, new Quaternionf()));

            Vector3f leftTrackOff = hullRot.transform(new Vector3f(type.wheelX, 0f, 0f));
            leftTrackDisplay.setInterpolationDelay(0);
            leftTrackDisplay.setTransformation(new Transformation(leftTrackOff, hullRot, scale, new Quaternionf()));

            Vector3f rightTrackOff = hullRot.transform(new Vector3f(-type.wheelX, 0f, 0f));
            rightTrackDisplay.setInterpolationDelay(0);
            rightTrackDisplay.setTransformation(new Transformation(rightTrackOff, hullRot, scale, new Quaternionf()));
        }

        Vector3f ringTrans = hullRot.transform(new Vector3f(0f, 0f, type.turretRingZ));
        if (turretChanged) {
            lastSentTurretQ.set(turretRot);
            turretDisplay.setInterpolationDelay(0);
            turretDisplay.setTransformation(new Transformation(new Vector3f(ringTrans), turretRot, scale, new Quaternionf()));
        }

        if (gunChanged) {
            lastSentGunQ.set(gunRot);
            lastSentRecoil = recoilOffset;
            Vector3f mantletOffset = turretRot.transform(new Vector3f(0f, type.gunPivotY, type.gunPivotZ));
            Vector3f recoilTrans = gunRot.transform(new Vector3f(0, 0, -recoilOffset));
            Vector3f gunTrans = new Vector3f(ringTrans).add(mantletOffset).add(recoilTrans);
            gunDisplay.setInterpolationDelay(0);
            gunDisplay.setTransformation(new Transformation(gunTrans, gunRot, scale, new Quaternionf()));
        }

        if (wheelsChanged) {
            lastSentLeftWheelAngle = leftWheelAngle;
            lastSentRightWheelAngle = rightWheelAngle;
            Quaternionf leftWheelRot = alignQuat(prevLeftWheelQ, new Quaternionf(hullRot).rotateX((float) leftWheelAngle));
            Quaternionf rightWheelRot = alignQuat(prevRightWheelQ, new Quaternionf(hullRot).rotateX((float) rightWheelAngle));

            for (int i = 0; i < type.wheelZ.length; i++) {
                float wheelYOff = type.wheelY[i] - PIVOT_Y;
                float zOff = type.wheelZ[i];

                Vector3f lwOff = hullRot.transform(new Vector3f(type.wheelX, wheelYOff, zOff));
                leftWheels[i].setInterpolationDelay(0);
                leftWheels[i].setTransformation(new Transformation(lwOff, leftWheelRot, scale, new Quaternionf()));

                Vector3f rwOff = hullRot.transform(new Vector3f(-type.wheelX, wheelYOff, zOff));
                rightWheels[i].setInterpolationDelay(0);
                rightWheels[i].setTransformation(new Transformation(rwOff, rightWheelRot, scale, new Quaternionf()));
            }
        }

        boolean seatPosMoved = Double.isNaN(lastSeatPos.getX()) || pos.distanceSquared(lastSeatPos) > 1e-6;
        boolean seatHullChanged = seatPosMoved || quatDiffers(lastSeatHullQ, hullRot);
        boolean seatTurretChanged = seatPosMoved || hullChanged || quatDiffers(lastSeatTurretQ, turretRot);

        if (seatHullChanged) {
            lastSeatPos.setX(pos.getX());
            lastSeatPos.setY(pos.getY());
            lastSeatPos.setZ(pos.getZ());
            lastSeatHullQ.set(hullRot);

            Vector3f driverOffset = hullRot.transform(new Vector3f(-type.driverX, type.driverY, type.driverZ));
            driverSeat.teleport(
                    new Location(world, pos.getX() + driverOffset.x, pos.getY() + driverOffset.y, pos.getZ() + driverOffset.z),
                    TeleportFlag.EntityState.RETAIN_PASSENGERS
            );

            Vector3f frontHitOffset = hullRot.transform(new Vector3f(0.0f, 0.0f, 1.5f));
            driverInteraction.teleport(new Location(world, pos.getX() + frontHitOffset.x, pos.getY(), pos.getZ() + frontHitOffset.z));

            for (int i = 0; i < COLLIDER_SPECS.length; i++) {
                if (COLLIDER_SPECS[i][4] > 0.5f) continue;
                Vector3f off = hullRot.transform(new Vector3f(COLLIDER_SPECS[i][0], COLLIDER_SPECS[i][1], COLLIDER_SPECS[i][2]));
                colliderMounts[i].teleport(
                        new Location(world, pos.getX() + off.x, pos.getY() + off.y, pos.getZ() + off.z),
                        TeleportFlag.EntityState.RETAIN_PASSENGERS
                );
            }
        }

        if (seatTurretChanged) {
            lastSeatTurretQ.set(turretRot);
            gunnerInteraction.teleport(new Location(world, pos.getX() + ringTrans.x, pos.getY() + 1.35 + ringTrans.y, pos.getZ() + ringTrans.z));

            Vector3f gunnerOffset = new Vector3f(ringTrans).add(turretRot.transform(new Vector3f(type.gunnerX, type.gunnerY, type.gunnerZ)));
            gunnerSeat.teleport(
                    new Location(world, pos.getX() + gunnerOffset.x, pos.getY() + gunnerOffset.y, pos.getZ() + gunnerOffset.z),
                    TeleportFlag.EntityState.RETAIN_PASSENGERS
            );

            for (int i = 0; i < COLLIDER_SPECS.length; i++) {
                if (COLLIDER_SPECS[i][4] < 0.5f) continue;
                Vector3f off = new Vector3f(ringTrans).add(turretRot.transform(new Vector3f(COLLIDER_SPECS[i][0], COLLIDER_SPECS[i][1], COLLIDER_SPECS[i][2])));
                colliderMounts[i].teleport(
                        new Location(world, pos.getX() + off.x, pos.getY() + off.y, pos.getZ() + off.z),
                        TeleportFlag.EntityState.RETAIN_PASSENGERS
                );
            }
        }
    }

    public Location getExitDeckLocation() {
        return new Location(world, pos.getX(), pos.getY() + 2.38, pos.getZ());
    }

    private Vector getHullForward() {
        return new Vector(-Math.sin(hullYaw), 0.0, Math.cos(hullYaw)).normalize();
    }

    private Vector getHullRight() {
        return new Vector(-Math.cos(hullYaw), 0.0, -Math.sin(hullYaw)).normalize();
    }

    public Location getCenterLocation() {
        return pos.toLocation(world);
    }

    public Vector getRearTowHookWorld() {
        Vector3f off = computeHullRotation().transform(new Vector3f(0.0f, 0.72f, -3.45f));
        return new Vector(pos.getX() + off.x, pos.getY() + off.y, pos.getZ() + off.z);
    }

    public Vector getFrontTowHookWorld() {
        Vector3f off = computeHullRotation().transform(new Vector3f(0.0f, 0.72f, 3.45f));
        return new Vector(pos.getX() + off.x, pos.getY() + off.y, pos.getZ() + off.z);
    }

    @Override
    public void clearTowDisplays() {
        TowCableHelper.clearDisplays(towCableDisplays);
    }

    /**
     * Updates trailer position/orientation along the tow link BEFORE trailer's physics tick runs,
     * and renders the 3D segmented steel tow cable between the two hitches.
     *
     * @return false if the tow link snapped / should be detached.
     */
    public boolean stepTowingAsTractor() {
        return TowCableHelper.stepTowing(this, config, towCableDisplays, tickCount);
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
            NativePhysics.destroyTank(nativeHandle);
            nativeHandle = 0;
        }
        Player d = driverSeat != null ? getDriver() : null;
        if (d != null) d.removePotionEffect(PotionEffectType.INVISIBILITY);
        Player g = gunnerSeat != null ? getGunner() : null;
        if (g != null) g.removePotionEffect(PotionEffectType.INVISIBILITY);

        removeSpawnedEntities();
    }
}
