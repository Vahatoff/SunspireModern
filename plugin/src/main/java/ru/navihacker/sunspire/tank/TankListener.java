package ru.navihacker.sunspire.tank;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Explosive;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftManager;
import ru.navihacker.sunspire.compat.CompatManager;

public final class TankListener implements Listener {

    private final TankManager manager;
    private final Plugin plugin;
    private final VehicleStorage storage;

    public TankListener(TankManager manager) {
        this(manager, null, null);
    }

    public TankListener(TankManager manager, Plugin plugin, VehicleStorage storage) {
        this.manager = manager;
        this.plugin = plugin;
        this.storage = storage;
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();

        TankEntity gunnerTank = manager.findByGunner(player);
        if (gunnerTank != null) {
            event.setCancelled(true);
            gunnerTank.fireCannon(player);
            return;
        }

        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity pilotPlane = airMgr != null ? airMgr.findByPilot(player) : null;
        if (pilotPlane != null) {
            event.setCancelled(true);
            pilotPlane.fireRocketSalvo(player);
            return;
        }

        TankEntity tank = manager.findByEntity(event.getRightClicked().getUniqueId());
        if (tank != null) {
            event.setCancelled(true);
            ItemStack hand = player.getInventory().getItemInMainHand();
            CompatManager.ItemRole role = manager.getCompat().identifyItem(hand);
            switch (role) {
                case SHELL -> tank.tryLoadShell(player, hand, player.isSneaking());
                case ARTILLERY_SHELL -> tank.tryLoadArtilleryShell(player, hand, player.isSneaking());
                case AIRCRAFT_AMMO -> tank.tryLoadAutocannonAmmo(player, hand, player.isSneaking());
                case FUEL -> tank.tryRefuel(player, hand, player.isSneaking());
                case SMOKE -> tank.tryLoadSmoke(player, hand, player.isSneaking());
                case TOW_CABLE -> manager.handleTowClick(player, tank);
                default -> {
                    TankManager.FuelProvider extFuel = manager.matchExternalFuel(hand);
                    if (extFuel != null) {
                        TankManager.refuelVehicle(tank, player, hand, extFuel.litersPerItem(),
                                extFuel.remainderItem(), player.isSneaking(), NamedTextColor.GREEN);
                    } else {
                        boolean preferGunner = tank.isGunnerHitbox(event.getRightClicked().getUniqueId());
                        tank.boardPlayer(player, preferGunner);
                    }
                }
            }
            return;
        }

        AircraftEntity ac = airMgr != null ? airMgr.findByEntity(event.getRightClicked().getUniqueId()) : null;
        if (ac != null) {
            event.setCancelled(true);
            ItemStack hand = player.getInventory().getItemInMainHand();
            CompatManager.ItemRole role = manager.getCompat().identifyItem(hand);
            switch (role) {
                case ROCKET -> ac.tryLoadRockets(player, hand, player.isSneaking());
                case AIRCRAFT_AMMO -> ac.tryLoadCannonAmmo(player, hand, player.isSneaking());
                case FLARE -> ac.tryLoadFlares(player, hand, player.isSneaking());
                case FUEL -> ac.tryRefuel(player, hand, player.isSneaking());
                case TOW_CABLE -> manager.handleTowClick(player, ac);
                default -> {
                    TankManager.FuelProvider extFuel = manager.matchExternalFuel(hand);
                    if (extFuel != null) {
                        TankManager.refuelVehicle(ac, player, hand, extFuel.litersPerItem(),
                                extFuel.remainderItem(), player.isSneaking(), NamedTextColor.GOLD);
                    } else {
                        ac.boardPlayer(player);
                    }
                }
            }
        }
    }

    @EventHandler
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (manager.findVehicleByEntity(event.getRightClicked().getUniqueId()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPreAttackEntity(PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        if (manager.findVehicleByEntity(event.getAttacked().getUniqueId()) != null) {
            event.setCancelled(true);
        }
        TankEntity gunnerTank = manager.findByGunner(player);
        if (gunnerTank != null) {
            event.setCancelled(true);
            gunnerTank.fireCannon(player);
            return;
        }
        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity pilotPlane = airMgr != null ? airMgr.findByPilot(player) : null;
        if (pilotPlane != null) {
            event.setCancelled(true);
            pilotPlane.triggerGunBurst();
        }
    }

    @EventHandler
    public void onDamageInteraction(EntityDamageByEntityEvent event) {
        if (VehicleTags.isProtectedVehicleEntity(event.getEntity())) {
            event.setCancelled(true);
        }
        Entity damager = event.getDamager();
        if (damager instanceof Player player) {
            if (manager.findVehicleByEntity(event.getEntity().getUniqueId()) != null) {
                event.setCancelled(true);
            }
            boolean isWeaponOrExplosion = manager.getProjectiles().isDealingWeaponDamage()
                    || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
            if (isWeaponOrExplosion) {
                return;
            }
            TankEntity gunnerTank = manager.findByGunner(player);
            if (gunnerTank != null) {
                event.setCancelled(true);
                gunnerTank.fireCannon(player);
                return;
            }
            AircraftManager airMgr = manager.getAircraftManager();
            AircraftEntity pilotPlane = airMgr != null ? airMgr.findByPilot(player) : null;
            if (pilotPlane != null) {
                event.setCancelled(true);
                pilotPlane.triggerGunBurst();
            }
            return;
        }

        TankEntity hitTank = manager.findByEntity(event.getEntity().getUniqueId());
        if (hitTank != null) {
            event.setCancelled(true);
            if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                    || manager.getProjectiles().isDealingWeaponDamage()) {
                return;
            }
            if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
                if (manager.findByGunner(p) == hitTank) return;
            }
            double scale = (damager instanceof Projectile)
                    ? manager.getConfig().projectileDamageScale
                    : manager.getConfig().meleeDamageScale;
            double dmg = Math.max(1.0, event.getDamage()) * scale;
            if (damager instanceof Projectile) {
                hitTank.applyBulletDamage(dmg, damager.getLocation());
                damager.remove();
            } else {
                hitTank.applyExplosionDamage(dmg, damager.getLocation());
            }
            return;
        }

        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity hitAc = airMgr != null ? airMgr.findByEntity(event.getEntity().getUniqueId()) : null;
        if (hitAc != null) {
            event.setCancelled(true);
            if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                    || manager.getProjectiles().isDealingWeaponDamage()) {
                return;
            }
            if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
                if (airMgr.findByPilot(p) == hitAc) return;
            }
            double scale = (damager instanceof Projectile)
                    ? manager.getConfig().projectileDamageScale
                    : manager.getConfig().meleeDamageScale;
            hitAc.applyDamage(Math.max(1.0, event.getDamage()) * scale, damager.getLocation());
            if (damager instanceof Projectile) {
                damager.remove();
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        Entity hitEntity = event.getHitEntity();
        if (hitEntity == null) return;
        Projectile proj = event.getEntity();

        TankEntity tank = manager.findByEntity(hitEntity.getUniqueId());
        if (tank != null && !tank.isDestroyed()) {
            if (proj.getShooter() instanceof Player p && manager.findByGunner(p) == tank) return;
            event.setCancelled(true);
            tank.applyBulletDamage(computeProjectileDamage(proj), proj.getLocation());
            proj.remove();
            return;
        }

        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity ac = airMgr != null ? airMgr.findByEntity(hitEntity.getUniqueId()) : null;
        if (ac != null && !ac.isDestroyed()) {
            if (proj.getShooter() instanceof Player p && airMgr.findByPilot(p) == ac) return;
            event.setCancelled(true);
            ac.applyDamage(computeProjectileDamage(proj), proj.getLocation());
            proj.remove();
        }
    }

    private double computeProjectileDamage(Projectile proj) {
        double baseDmg = 6.0;
        if (proj instanceof AbstractArrow arrow) {
            baseDmg = Math.max(4.0, arrow.getDamage() * Math.max(0.8, proj.getVelocity().length()));
        } else if (proj instanceof Fireball fb) {
            baseDmg = Math.max(12.0, fb.getYield() * manager.getConfig().explosionDamageScale * 0.6);
        }
        return baseDmg * manager.getConfig().projectileDamageScale;
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        Player player = event.getPlayer();

        TankEntity tank = manager.findByGunner(player);
        if (tank != null) {
            if (action == Action.LEFT_CLICK_AIR
                    || action == Action.LEFT_CLICK_BLOCK
                    || action == Action.RIGHT_CLICK_AIR
                    || action == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                tank.fireCannon(player);
            }
            return;
        }

        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity pilotPlane = airMgr != null ? airMgr.findByPilot(player) : null;
        if (pilotPlane != null) {
            if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
                event.setCancelled(true);
                pilotPlane.triggerGunBurst();
            } else if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                pilotPlane.fireRocketSalvo(player);
            }
            return;
        }

        if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
            ItemStack hand = player.getInventory().getItemInMainHand();
            CompatManager.ItemRole role = manager.getCompat().identifyItem(hand);
            if (role.tankType != null) {
                event.setCancelled(true);
                Location placeLoc = event.getClickedBlock().getRelative(event.getBlockFace()).getLocation().add(0.5, 0.0, 0.5);
                placeLoc.setYaw(player.getLocation().getYaw());
                placeLoc.setPitch(0.0f);

                TankEntity spawned = manager.spawnTank(placeLoc, role.tankType, player);
                consumeOne(player, hand);
                Location fx = spawned.getCenterLocation();
                fx.getWorld().playSound(fx, Sound.BLOCK_ANVIL_PLACE, SoundCategory.MASTER, 1.4f, 0.7f);
                fx.getWorld().playSound(fx, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 1.3f, 0.8f);
                fx.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, fx.clone().add(0, 0.6, 0), 16, 1.4, 0.3, 1.4, 0.02);
                player.sendMessage(Component.text(
                        role.tankType.displayName + " развёрнут! (ПКМ по корпусу — сесть / зарядить / заправить)",
                        NamedTextColor.GREEN
                ));
            } else if (role.aircraftType != null && airMgr != null) {
                event.setCancelled(true);
                Location placeLoc = event.getClickedBlock().getRelative(event.getBlockFace()).getLocation().add(0.5, 0.0, 0.5);
                placeLoc.setYaw(player.getLocation().getYaw());
                placeLoc.setPitch(0.0f);

                AircraftEntity spawned = airMgr.spawnAircraft(placeLoc, role.aircraftType);
                consumeOne(player, hand);
                Location fx = spawned.getCenterLocation();
                fx.getWorld().playSound(fx, Sound.BLOCK_ANVIL_PLACE, SoundCategory.MASTER, 1.4f, 0.85f);
                fx.getWorld().playSound(fx, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 1.3f, 0.9f);
                fx.getWorld().spawnParticle(Particle.CLOUD, fx.clone().add(0, 0.8, 0), 18, 2.2, 0.4, 2.2, 0.02);
                player.sendMessage(Component.text(
                        role.aircraftType.displayName + " развёрнут на полосе! (ПКМ — кабина / подвесить НУР / зарядить пушку / топливо)",
                        NamedTextColor.AQUA
                ));
            }
        }
    }

    private static void consumeOne(Player player, ItemStack hand) {
        if (player.getGameMode() == GameMode.CREATIVE) return;
        int left = hand.getAmount() - 1;
        if (left <= 0) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(left);
        }
    }

    @EventHandler
    public void onGunnerArmSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Player player = event.getPlayer();
        TankEntity tank = manager.findByGunner(player);
        if (tank != null) {
            event.setCancelled(true);
            tank.fireCannon(player);
            return;
        }
        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity pilotPlane = airMgr != null ? airMgr.findByPilot(player) : null;
        if (pilotPlane != null) {
            event.setCancelled(true);
            pilotPlane.triggerGunBurst();
        }
    }

    @EventHandler
    public void onSwapHandAction(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        TankEntity tank = manager.findByGunner(player);
        if (tank != null) {
            event.setCancelled(true);
            tank.deploySmoke(player);
            return;
        }
        TankEntity driverTank = manager.findByDriver(player);
        if (driverTank != null) {
            event.setCancelled(true);
            driverTank.trySwapDriverToGunner(player);
            return;
        }
        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity pilotPlane = airMgr != null ? airMgr.findByPilot(player) : null;
        if (pilotPlane != null) {
            event.setCancelled(true);
            pilotPlane.deployFlares(player);
        }
    }

    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        TankEntity tank = manager.findByEntity(event.getDismounted().getUniqueId());
        if (tank != null) {
            if (storage != null) storage.markDirty();
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
            Location top = tank.getExitDeckLocation();
            org.bukkit.Bukkit.getScheduler().runTask(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(TankListener.class), () -> {
                if (player.isOnline() && player.getVehicle() == null) {
                    top.setYaw(player.getLocation().getYaw());
                    top.setPitch(player.getLocation().getPitch());
                    player.teleport(top);
                }
            });
            return;
        }

        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity ac = airMgr != null ? airMgr.findByEntity(event.getDismounted().getUniqueId()) : null;
        if (ac != null) {
            if (storage != null) storage.markDirty();
            ac.handleDismount(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.getVehicle() != null) {
            if (manager.findVehicleByEntity(player.getVehicle().getUniqueId()) != null) {
                player.removePotionEffect(PotionEffectType.INVISIBILITY);
            }
            player.leaveVehicle();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (manager.getProjectiles().isSuppressingExplodeEvents()) return;
        float yield = 4.0f;
        if (event.getEntity() instanceof Explosive explosive) {
            yield = explosive.getYield();
        } else if (event.getEntity() instanceof Creeper creeper) {
            yield = creeper.isPowered() ? 6.0f : 3.0f;
        }
        Location loc = event.getLocation();
        double maxDmg = Math.max(10.0, yield * manager.getConfig().explosionDamageScale);
        double radius = Math.max(4.5, yield + 2.5);
        manager.damageTanksFromBlast(loc, maxDmg, radius, null);
        if (manager.getAircraftManager() != null) {
            manager.getAircraftManager().damageAircraftFromBlast(loc, maxDmg, radius + 1.5, null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (manager.getProjectiles().isSuppressingExplodeEvents()) return;
        Location loc = event.getBlock().getLocation().add(0.5, 0.5, 0.5);
        double maxDmg = 4.5 * manager.getConfig().explosionDamageScale;
        manager.damageTanksFromBlast(loc, maxDmg, 6.0, null);
        if (manager.getAircraftManager() != null) {
            manager.getAircraftManager().damageAircraftFromBlast(loc, maxDmg, 7.0, null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCrewDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        EntityDamageEvent.DamageCause cause = event.getCause();
        if (cause == EntityDamageEvent.DamageCause.KILL
                || cause == EntityDamageEvent.DamageCause.VOID
                || cause == EntityDamageEvent.DamageCause.SUICIDE) {
            return;
        }
        TankEntity tank = manager.findByDriver(player);
        if (tank == null) tank = manager.findByGunner(player);
        if (tank != null && !tank.isRemoved() && !tank.isDestroyed()) {
            event.setCancelled(true);
            return;
        }
        AircraftManager airMgr = manager.getAircraftManager();
        AircraftEntity ac = airMgr != null ? airMgr.findByPilot(player) : null;
        if (ac != null && !ac.isRemoved() && !ac.isDestroyed()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onMonitorBlastDamage(EntityDamageEvent event) {
        if (manager.getProjectiles().isDealingWeaponDamage()) {
            manager.getProjectiles().recordBlastDamageEvent(event.getEntity().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onVehiclePartDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player) return;
        Entity entity = event.getEntity();
        if (VehicleTags.isProtectedVehicleEntity(entity) || manager.findVehicleByEntity(entity.getUniqueId()) != null) {
            event.setCancelled(true);
            event.setDamage(0.0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVehiclePartDeath(EntityDeathEvent event) {
        Entity entity = event.getEntity();
        if (VehicleTags.isProtectedVehicleEntity(entity) || manager.findVehicleByEntity(entity.getUniqueId()) != null) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (storage == null || (plugin != null && !plugin.isEnabled())) return;
        storage.restoreChunk(event.getChunk(), event.getEntities());
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        if (storage == null || (plugin != null && !plugin.isEnabled())) return;
        storage.hibernateChunk(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ());
    }
}
