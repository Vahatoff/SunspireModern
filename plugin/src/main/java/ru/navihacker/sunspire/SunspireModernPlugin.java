package ru.navihacker.sunspire;

import org.bukkit.plugin.java.JavaPlugin;
import ru.navihacker.sunspire.air.AircraftConfig;
import ru.navihacker.sunspire.air.AircraftManager;
import ru.navihacker.sunspire.air.PlaneCommand;
import ru.navihacker.sunspire.compat.CompatManager;
import ru.navihacker.sunspire.tank.NativePhysics;
import ru.navihacker.sunspire.tank.TankCommand;
import ru.navihacker.sunspire.tank.TankConfig;
import ru.navihacker.sunspire.tank.TankListener;
import ru.navihacker.sunspire.tank.TankManager;
import ru.navihacker.sunspire.tank.VehicleStorage;

import java.io.File;

public final class SunspireModernPlugin extends JavaPlugin {

    private TankManager tankManager;
    private AircraftManager aircraftManager;
    private CompatManager compatManager;
    private VehicleStorage vehicleStorage;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        exportIntegrationTemplates();

        if (!NativePhysics.init(getLogger())) {
            getLogger().severe("Native Rust physics could not be loaded! Disabling plugin.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        TankConfig config = new TankConfig(getConfig());
        AircraftConfig airConfig = new AircraftConfig(getConfig());
        this.compatManager = new CompatManager();
        this.tankManager = new TankManager(config, compatManager);
        this.aircraftManager = new AircraftManager(airConfig, config, tankManager);
        tankManager.setAircraftManager(aircraftManager);
        compatManager.init(this, tankManager);

        this.vehicleStorage = new VehicleStorage(this, tankManager, aircraftManager);
        tankManager.setVehicleStorage(vehicleStorage);
        aircraftManager.setVehicleStorage(vehicleStorage);
        vehicleStorage.load();

        ru.navihacker.sunspire.menu.VehicleMenu vehicleMenu = new ru.navihacker.sunspire.menu.VehicleMenu(tankManager);

        TankCommand cmd = new TankCommand(tankManager, vehicleMenu);
        var pluginCmd = getCommand("tank");
        if (pluginCmd != null) {
            pluginCmd.setExecutor(cmd);
            pluginCmd.setTabCompleter(cmd);
        }

        PlaneCommand planeCmd = new PlaneCommand(aircraftManager, tankManager, vehicleMenu);
        var planePluginCmd = getCommand("plane");
        if (planePluginCmd != null) {
            planePluginCmd.setExecutor(planeCmd);
            planePluginCmd.setTabCompleter(planeCmd);
        }

        getServer().getPluginManager().registerEvents(new TankListener(tankManager, this, vehicleStorage), this);
        getServer().getPluginManager().registerEvents(vehicleMenu, this);
        getServer().getScheduler().runTaskTimer(this, () -> {
            aircraftManager.tick();
            tankManager.tick();
        }, 1L, 1L);
        getServer().getScheduler().runTask(this, () -> vehicleStorage.purgeAndRestoreLoadedChunks());
        getServer().getScheduler().runTaskTimer(this, () -> vehicleStorage.saveIfDirty(), 200L, 200L);

        attachSunspireApi();

        getLogger().info("Sunspire Modern enabled! 8 ground vehicles (/tank, /tank menu) + 4 Jets (/plane, /plane menu)");
    }

    private void attachSunspireApi() {
        var apiPlugin = getServer().getPluginManager().getPlugin("SunspireAPI");
        if (apiPlugin == null || !apiPlugin.isEnabled()) return;
        try {
            Class<?> bridgeCls = Class.forName("ru.navihacker.sunspire.api.SunspireApiBridge");
            bridgeCls.getMethod("attach", SunspireModernPlugin.class).invoke(null, this);
            getLogger().info("SunspireAPI detected & ecosystem module linked.");
        } catch (Throwable t) {
            getLogger().warning("Failed to attach SunspireAPI bridge: " + t.getMessage());
        }
    }

    @Override
    public void onDisable() {
        if (getServer().getPluginManager().isPluginEnabled("SunspireAPI")) {
            try {
                Class<?> bridgeCls = Class.forName("ru.navihacker.sunspire.api.SunspireApiBridge");
                bridgeCls.getMethod("detach").invoke(null);
            } catch (Throwable ignored) {
            }
        }
        if (vehicleStorage != null) {
            vehicleStorage.saveAll();
        }
        if (aircraftManager != null) {
            aircraftManager.removeAll();
        }
        if (tankManager != null) {
            tankManager.removeAll();
        }
    }

    public TankManager getTankManager() {
        return tankManager;
    }

    public AircraftManager getAircraftManager() {
        return aircraftManager;
    }

    public CompatManager getCompatManager() {
        return compatManager;
    }

    public VehicleStorage getVehicleStorage() {
        return vehicleStorage;
    }

    private void exportIntegrationTemplates() {
        String[] templates = {
                "integrations/README_COMPAT.txt",
                "integrations/itemsadder/sunspire_items.yml",
                "integrations/nexo/sunspire_items.yml",
                "integrations/mythicmobs/sunspire_items.yml",
                "integrations/mythicmobs/sunspire_skills.yml"
        };
        for (String rel : templates) {
            File target = new File(getDataFolder(), rel);
            if (!target.exists()) {
                saveResource(rel, false);
            }
        }
    }
}
