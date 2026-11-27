package ru.navihacker.sunspire.api;

import dev.sunspire.api.SunspireEcosystem;
import dev.sunspire.api.item.SunspireItemDef;
import dev.sunspire.api.military.SunspireMilitaryService;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import ru.navihacker.sunspire.SunspireModernPlugin;
import ru.navihacker.sunspire.air.AircraftConfig;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftType;
import ru.navihacker.sunspire.compat.CompatManager;
import ru.navihacker.sunspire.tank.TankConfig;
import ru.navihacker.sunspire.tank.TankEntity;
import ru.navihacker.sunspire.tank.TankType;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * Optional bridge connecting SunspireModern to SunspireAPI without making SunspireAPI a hard dependency.
 */
public final class SunspireApiBridge implements SunspireMilitaryService {

    private final SunspireModernPlugin plugin;
    private final SunspireEcosystem ecosystem;

    private SunspireApiBridge(SunspireModernPlugin plugin, SunspireEcosystem ecosystem) {
        this.plugin = plugin;
        this.ecosystem = ecosystem;
    }

    public static void attach(SunspireModernPlugin plugin) {
        SunspireEcosystem eco = SunspireEcosystem.get().orElse(null);
        if (eco == null) return;
        new SunspireApiBridge(plugin, eco).wire();
    }

    public static void detach() {
        SunspireEcosystem.get().ifPresent(eco -> eco.unregisterModule(SunspireEcosystem.MOD_MODERN));
    }

    private void wire() {
        ecosystem.items().registerResolver(
                "SunspireModern",
                this::createAnyItem,
                SunspireApiBridge::identifyPdcOnly,
                stack -> identifyPdcOnly(stack) != null
        );

        registerAllItems();
        registerPackSource();
        ecosystem.registerModule(plugin, SunspireEcosystem.MOD_MODERN, this);
    }

    private void registerAllItems() {
        // Ordnance & tactical equipment
        Map<String, ItemMetaEntry> ordnance = new LinkedHashMap<>();
        ordnance.put("shell_125mm", new ItemMetaEntry(
                "<gold>Танковый снаряд 120/125мм", "Военные боеприпасы", "#ff6655",
                "Универсальный бронебойно-фугасный боеприпас для ОБТ Sunspire Modern.",
                "Пресс боеприпасов (Военпром) или /tank shell",
                TankEntity::makeShellItem,
                CompatManager.ItemRole.SHELL
        ));
        ordnance.put("artillery_shell", new ItemMetaEntry(
                "<red>Гаубичный ОФ снаряд 152/155мм", "Военные боеприпасы", "#ff6655",
                "Дальнобойный осколочно-фугасный снаряд для САУ Paladin и Коалиция-СВ.",
                "Пресс боеприпасов (Военпром) или /tank he",
                TankEntity::makeArtilleryShellItem,
                CompatManager.ItemRole.ARTILLERY_SHELL
        ));
        ordnance.put("fuel_canister", new ItemMetaEntry(
                "<green>Топливная канистра (400 л)", "Военные боеприпасы", "#ff6655",
                "Дизельное топливо / авиакеросин для танков, САУ, ЗСУ и истребителей.",
                "Дозатор поверх пустой канистры (fuel) или Пресс боеприпасов",
                TankEntity::makeFuelItem,
                CompatManager.ItemRole.FUEL
        ));
        ordnance.put("smoke_canister", new ItemMetaEntry(
                "<aqua>Дымовая граната «Туча» / НДГ", "Военные боеприпасы", "#ff6655",
                "Аэрозольная термодымовая завеса для прикрытия бронетехники.",
                "Пресс боеприпасов (Военпром) или /tank smoke",
                TankEntity::makeSmokeItem,
                CompatManager.ItemRole.SMOKE
        ));
        ordnance.put("tow_cable", new ItemMetaEntry(
                "<yellow>Буксировочный трос", "Военные боеприпасы", "#ff6655",
                "Стальной усиленный трос для эвакуации целой и сгоревшей техники.",
                "Верстак / Пресс боеприпасов или /tank tow",
                TankEntity::makeTowCableItem,
                CompatManager.ItemRole.TOW_CABLE
        ));
        ordnance.put("rocket_nur", new ItemMetaEntry(
                "<gold>НУР Ракета (Воздух-Земля)", "Военные боеприпасы", "#ff6655",
                "Неуправляемая авиационная ракета (С-8 / Hydra / С-13 / AGM) для штурмовиков и истребителей.",
                "Пресс боеприпасов (Военпром) или /plane rocket",
                AircraftEntity::createRocketItem,
                CompatManager.ItemRole.ROCKET
        ));
        ordnance.put("aircraft_ammo", new ItemMetaEntry(
                "<yellow>Лента 30мм/25мм пушки", "Военные боеприпасы", "#ff6655",
                "Боекомплект авиационных и зенитных автопушек ЗСУ/самолётов (+100 снарядов).",
                "Пресс боеприпасов (Военпром) или /tank ammo",
                AircraftEntity::createCannonAmmoItem,
                CompatManager.ItemRole.AIRCRAFT_AMMO
        ));
        ordnance.put("flare_cartridge", new ItemMetaEntry(
                "<aqua>Кассета ЛТЦ (Тепловые ловушки)", "Военные боеприпасы", "#ff6655",
                "Отстреливаемые тепловые ловушки для защиты самолётов (+4 залпа).",
                "Пресс боеприпасов (Военпром) или /plane flare",
                AircraftEntity::createFlareItem,
                CompatManager.ItemRole.FLARE
        ));

        for (var e : ordnance.entrySet()) {
            CompatManager.ItemRole expectedRole = e.getValue().role();
            ecosystem.items().register(new SunspireItemDef(
                    e.getKey(),
                    "SunspireModern",
                    e.getValue().displayNameMm(),
                    e.getValue().group(),
                    e.getValue().colorMm(),
                    e.getValue().description(),
                    e.getValue().howToObtain(),
                    e.getValue().factory(),
                    stack -> identifyRolePdcOnly(stack) == expectedRole
            ));
        }

        // Ground armor, SPAAG & SPG
        for (TankType type : TankType.values()) {
            String id = "tank_" + type.id;
            CompatManager.ItemRole expectedRole = CompatManager.ItemRole.forTank(type);
            String roleLabel = switch (type.role) {
                case MBT -> "Основной боевой танк";
                case SPAAG -> "Зенитная самоходная установка (ЗСУ)";
                case SPG -> "Самоходная артиллерийская установка (САУ)";
            };
            ecosystem.items().register(new SunspireItemDef(
                    id,
                    "SunspireModern",
                    "<gold>" + type.displayName,
                    "Военная техника",
                    "#ffaa00",
                    roleLabel + ". Вооружение: " + type.cannonName + ".",
                    "Сборочный цех бронетехники (Военпром) или /tank give " + type.id,
                    amt -> TankEntity.makeTankItem(type, amt),
                    stack -> identifyRolePdcOnly(stack) == expectedRole
            ));
        }

        // Combat jets
        for (AircraftType ac : AircraftType.values()) {
            String id = "plane_" + ac.id;
            CompatManager.ItemRole expectedRole = CompatManager.ItemRole.forAircraft(ac);
            ecosystem.items().register(new SunspireItemDef(
                    id,
                    "SunspireModern",
                    "<aqua>Самолёт " + ac.displayName,
                    "Военная техника",
                    "#ffaa00",
                    "Боевой самолёт. Пушка: " + ac.cannonName + "; подвесы: " + ac.rocketName + ".",
                    "Авиационный ангар-верстак (Военпром) или /plane give " + ac.id,
                    amt -> AircraftEntity.createPlaneItem(ac, amt),
                    stack -> identifyRolePdcOnly(stack) == expectedRole
            ));
        }
    }

    private void registerPackSource() {
        if (plugin.getResource("sunspire_modern_resourcepack.zip") != null) {
            ecosystem.packs().registerZipResource(plugin, "sunspire_modern_resourcepack.zip", 30);
            return;
        }
        File inData = new File(plugin.getDataFolder(), "sunspire_modern_resourcepack.zip");
        if (inData.isFile()) {
            ecosystem.packs().registerZipFile(plugin, inData, 30);
            return;
        }
        File nextToData = new File(plugin.getDataFolder().getParentFile(), "sunspire_modern_resourcepack.zip");
        if (nextToData.isFile()) {
            ecosystem.packs().registerZipFile(plugin, nextToData, 30);
        }
    }

    private ItemStack createAnyItem(String rawId, int amount) {
        ItemStack ord = createOrdnanceItem(rawId, amount);
        if (ord != null) return ord;
        return createVehicleItem(rawId, amount);
    }

    private static CompatManager.ItemRole identifyRolePdcOnly(ItemStack stack) {
        CompatManager.ItemRole tankRole = TankEntity.identifyPdcRole(stack);
        if (tankRole != CompatManager.ItemRole.NONE) return tankRole;
        return AircraftEntity.detectItemRole(stack);
    }

    private static String identifyPdcOnly(ItemStack stack) {
        CompatManager.ItemRole role = identifyRolePdcOnly(stack);
        if (role == CompatManager.ItemRole.NONE) return null;
        if (role.tankType != null) return "tank_" + role.tankType.id;
        if (role.aircraftType != null) return "plane_" + role.aircraftType.id;
        return switch (role) {
            case SHELL -> "shell_125mm";
            case ARTILLERY_SHELL -> "artillery_shell";
            case FUEL -> "fuel_canister";
            case SMOKE -> "smoke_canister";
            case TOW_CABLE -> "tow_cable";
            case ROCKET -> "rocket_nur";
            case AIRCRAFT_AMMO -> "aircraft_ammo";
            case FLARE -> "flare_cartridge";
            default -> null;
        };
    }

    @Override
    public List<VehicleSpec> getVehicleSpecs() {
        List<VehicleSpec> specs = new ArrayList<>();
        TankConfig tankCfg = plugin.getTankManager().getConfig();
        for (TankType type : TankType.values()) {
            TankConfig.TankProfile p = tankCfg.getProfile(type);
            Category cat = switch (type.role) {
                case MBT -> Category.MBT;
                case SPAAG -> Category.SPAAG;
                case SPG -> Category.SPG;
            };
            specs.add(new VehicleSpec(type.id, type.shortName, cat, p.maxHp, p.maxFuel, p.maxAmmo, 2));
        }
        AircraftConfig airCfg = plugin.getAircraftManager().getAirConfig();
        for (AircraftType ac : AircraftType.values()) {
            AircraftConfig.AircraftProfile p = airCfg.getProfile(ac);
            specs.add(new VehicleSpec(ac.id, ac.shortName, Category.AIRCRAFT, p.maxHp, p.maxFuel, p.maxRockets, 1));
        }
        return List.copyOf(specs);
    }

    @Override
    public ItemStack createVehicleItem(String vehicleId, int amount) {
        if (vehicleId == null || vehicleId.isBlank()) return null;
        String clean = vehicleId.trim().toLowerCase(Locale.ROOT);
        String strippedTank = clean.startsWith("tank_") ? clean.substring(5) : clean;
        TankType tank = TankType.fromInput(strippedTank);
        if (tank != null) {
            return TankEntity.makeTankItem(tank, amount);
        }
        String strippedPlane = clean.startsWith("plane_") ? clean.substring(6) : clean;
        AircraftType air = AircraftType.fromInput(strippedPlane);
        if (air != null) {
            return AircraftEntity.createPlaneItem(air, amount);
        }
        return null;
    }

    @Override
    public ItemStack createOrdnanceItem(String ordnanceId, int amount) {
        if (ordnanceId == null || ordnanceId.isBlank()) return null;
        return switch (ordnanceId.trim().toLowerCase(Locale.ROOT)) {
            case "shell_125mm", "shell", "shell_mbt" -> TankEntity.makeShellItem(amount);
            case "artillery_shell", "he_shell", "artillery" -> TankEntity.makeArtilleryShellItem(amount);
            case "fuel_canister", "fuel" -> TankEntity.makeFuelItem(amount);
            case "smoke_canister", "smoke" -> TankEntity.makeSmokeItem(amount);
            case "tow_cable", "tow" -> TankEntity.makeTowCableItem(amount);
            case "rocket_nur", "rocket" -> AircraftEntity.createRocketItem(amount);
            case "aircraft_ammo", "cannon_ammo" -> AircraftEntity.createCannonAmmoItem(amount);
            case "flare_cartridge", "flare" -> AircraftEntity.createFlareItem(amount);
            default -> null;
        };
    }

    @Override
    public boolean spawnVehicle(String vehicleId, Location location, Player owner) {
        if (vehicleId == null || location == null || location.getWorld() == null) return false;
        String clean = vehicleId.trim().toLowerCase(Locale.ROOT);
        TankType tank = TankType.fromInput(clean.startsWith("tank_") ? clean.substring(5) : clean);
        if (tank != null) {
            plugin.getTankManager().spawnTank(location, tank, owner);
            return true;
        }
        AircraftType air = AircraftType.fromInput(clean.startsWith("plane_") ? clean.substring(6) : clean);
        if (air != null && plugin.getAircraftManager() != null) {
            plugin.getAircraftManager().spawnAircraft(location, air);
            return true;
        }
        return false;
    }

    @Override
    public void registerFuelProvider(String id, Predicate<ItemStack> matcher, double fuelAmount, ItemStack remainderItem) {
        plugin.getTankManager().registerExternalFuel(id, matcher, fuelAmount, remainderItem);
    }

    private record ItemMetaEntry(
            String displayNameMm,
            String group,
            String colorMm,
            String description,
            String howToObtain,
            IntFunction<ItemStack> factory,
            CompatManager.ItemRole role
    ) {
    }
}
