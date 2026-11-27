package ru.navihacker.sunspire.menu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.RayTraceResult;
import ru.navihacker.sunspire.air.AircraftConfig;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.air.AircraftManager;
import ru.navihacker.sunspire.air.AircraftType;
import ru.navihacker.sunspire.tank.TankConfig;
import ru.navihacker.sunspire.tank.TankEntity;
import ru.navihacker.sunspire.tank.TankManager;
import ru.navihacker.sunspire.tank.TankType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Custom resource-pack backed interactive hangar menu for deploying and issuing
 * Sunspire Modern ground vehicles, combat aircraft, and ordnance.
 */
public final class VehicleMenu implements Listener {

    public enum Category {
        MAIN("АНГАР SUNSPIRE MODERN", TextColor.color(0xF5B041)),
        MBT("ОСНОВНЫЕ БОЕВЫЕ ТАНКИ (ОБТ)", TextColor.color(0x6FCF97)),
        SPAAG("ЗЕНИТНЫЕ КОМПЛЕКСЫ (ЗСУ)", TextColor.color(0x56CCF2)),
        SPG("САМОХОДНАЯ АРТИЛЛЕРИЯ (САУ)", TextColor.color(0xEB5757)),
        AIR("БОЕВАЯ АВИАЦИЯ", TextColor.color(0xBB6BD9)),
        AMMO("БОЕПРИПАСЫ И СНАБЖЕНИЕ", TextColor.color(0xF2C94C));

        public final String title;
        public final TextColor color;

        Category(String title, TextColor color) {
            this.title = title;
            this.color = color;
        }
    }

    private sealed interface SlotAction {
        record OpenCategory(Category category) implements SlotAction {}
        record ToggleMode() implements SlotAction {}
        record CloseMenu() implements SlotAction {}
        record GroundVehicle(TankType type) implements SlotAction {}
        record AirVehicle(AircraftType type) implements SlotAction {}
        record Supply(SupplyKind kind, int normalAmount, int shiftAmount) implements SlotAction {}
    }

    private enum SupplyKind {
        MBT_SHELL,
        ARTY_SHELL,
        AUTOCANNON_BELT,
        ROCKETS,
        SMOKE_GRENADE,
        FLARES,
        FUEL_CANISTER,
        TOW_CABLE
    }

    public static final class MenuHolder implements InventoryHolder {
        private final Category category;
        private final Map<Integer, SlotAction> actions = new HashMap<>();
        private Inventory inventory;

        private MenuHolder(Category category) {
            this.category = category;
        }

        void bind(Inventory inventory) {
            this.inventory = inventory;
        }

        void putAction(int slot, SlotAction action) {
            actions.put(slot, action);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final TextColor STEEL_TEXT = TextColor.color(0xA6B5AC);
    private static final TextColor GOLD_TEXT = TextColor.color(0xF2C94C);
    private static final TextColor OLIVE_TEXT = TextColor.color(0x95B87A);
    private static final TextColor CYAN_TEXT = TextColor.color(0x6DD5FA);
    private static final TextColor CORAL_TEXT = TextColor.color(0xF27474);

    private final TankManager tankManager;
    private final Map<UUID, Boolean> spawnModeByPlayer = new HashMap<>();

    public VehicleMenu(TankManager tankManager) {
        this.tankManager = tankManager;
    }

    public void openMain(Player player) {
        openCategory(player, Category.MAIN);
    }

    public void openCategory(Player player, Category category) {
        boolean spawnMode = isSpawnMode(player);
        MenuHolder holder = new MenuHolder(category);
        Component title = Component.text("◈ " + category.title, category.color, TextDecoration.BOLD);
        Inventory inv = Bukkit.createInventory(holder, 54, title);
        holder.bind(inv);

        paintFrame(inv, category != Category.MAIN);

        switch (category) {
            case MAIN -> populateMain(inv, holder, spawnMode);
            case MBT -> populateGroundCategory(inv, holder, spawnMode, Category.MBT);
            case SPAAG -> populateGroundCategory(inv, holder, spawnMode, Category.SPAAG);
            case SPG -> populateGroundCategory(inv, holder, spawnMode, Category.SPG);
            case AIR -> populateAirCategory(inv, holder, spawnMode);
            case AMMO -> populateAmmoCategory(inv, holder);
        }

        placeFooterControls(inv, holder, category, spawnMode);

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 0.7f, 1.15f);
    }

    private boolean isSpawnMode(Player player) {
        return spawnModeByPlayer.getOrDefault(player.getUniqueId(), true);
    }

    private void paintFrame(Inventory inv, boolean withTopTabs) {
        ItemStack darkTile = panelTile(Material.BLACK_STAINED_GLASS_PANE, "gui_panel_dark");
        ItemStack trimTile = panelTile(Material.GRAY_STAINED_GLASS_PANE, "gui_panel_trim");
        ItemStack accentTile = panelTile(Material.LIME_STAINED_GLASS_PANE, "gui_panel_accent");

        for (int i = 0; i < 54; i++) {
            inv.setItem(i, darkTile);
        }
        // Top & bottom borders
        for (int c = 0; c < 9; c++) {
            inv.setItem(c, trimTile);
            inv.setItem(45 + c, trimTile);
        }
        // Side borders
        for (int r = 1; r <= 4; r++) {
            inv.setItem(r * 9, trimTile);
            inv.setItem(r * 9 + 8, trimTile);
        }
        if (!withTopTabs) {
            inv.setItem(3, accentTile);
            inv.setItem(5, accentTile);
            inv.setItem(31, accentTile);
        }
        inv.setItem(48, accentTile);
        inv.setItem(50, accentTile);
    }

    private void populateMain(Inventory inv, MenuHolder holder, boolean spawnMode) {
        // Row 0 header info
        inv.setItem(4, buildOverviewBook(spawnMode));

        // Ground armor categories (Row 2)
        setButton(inv, holder, 20, Category.MBT, false);
        setButton(inv, holder, 22, Category.SPAAG, false);
        setButton(inv, holder, 24, Category.SPG, false);

        // Air & Ordnance categories (Row 3)
        setButton(inv, holder, 30, Category.AIR, false);
        setButton(inv, holder, 32, Category.AMMO, false);
    }

    private void populateGroundCategory(Inventory inv, MenuHolder holder, boolean spawnMode, Category category) {
        placeTopTabs(inv, holder, category);

        TankType.VehicleRole targetRole = switch (category) {
            case MBT -> TankType.VehicleRole.MBT;
            case SPAAG -> TankType.VehicleRole.SPAAG;
            case SPG -> TankType.VehicleRole.SPG;
            default -> throw new IllegalArgumentException("Unexpected ground category: " + category);
        };

        List<TankType> matching = new ArrayList<>();
        for (TankType t : TankType.values()) {
            if (t.role == targetRole) {
                matching.add(t);
            }
        }

        int[] slots = matching.size() == 4
                ? new int[]{19, 21, 23, 25}
                : new int[]{20, 24};

        if (matching.size() == 2) {
            inv.setItem(22, panelTile(Material.LIME_STAINED_GLASS_PANE, "gui_panel_accent"));
        }

        for (int i = 0; i < matching.size() && i < slots.length; i++) {
            TankType type = matching.get(i);
            inv.setItem(slots[i], buildGroundCard(type, spawnMode));
            holder.putAction(slots[i], new SlotAction.GroundVehicle(type));
        }

        // Direct category ammo shortcut right beneath the vehicles (Row 3 center)
        switch (category) {
            case MBT -> placeSupplyButton(inv, holder, 31, SupplyKind.MBT_SHELL, 20, 64,
                    TankEntity.makeShellItem(20), "Быстрый БК: 125/120мм снаряды (ОБТ)",
                    "Заряжаются ТОЛЬКО в основные танки (ОБТ).");
            case SPAAG -> placeSupplyButton(inv, holder, 31, SupplyKind.AUTOCANNON_BELT, 5, 16,
                    AircraftEntity.createCannonAmmoItem(5), "Быстрый БК: Лента 30/35мм (ПВО)",
                    "Пополняет автопушки ЗСУ (+100 сн. за коробку).");
            case SPG -> placeSupplyButton(inv, holder, 31, SupplyKind.ARTY_SHELL, 18, 64,
                    TankEntity.makeArtilleryShellItem(18), "Быстрый БК: ОФ-снаряды САУ (152/155мм)",
                    "Тяжёлые гаубичные снаряды. Заряжаются ТОЛЬКО в САУ.");
            default -> {
            }
        }
    }

    private void populateAirCategory(Inventory inv, MenuHolder holder, boolean spawnMode) {
        placeTopTabs(inv, holder, Category.AIR);

        AircraftType[] jets = AircraftType.values();
        int[] slots = {19, 21, 23, 25};
        for (int i = 0; i < jets.length && i < slots.length; i++) {
            AircraftType type = jets[i];
            inv.setItem(slots[i], buildAircraftCard(type, spawnMode));
            holder.putAction(slots[i], new SlotAction.AirVehicle(type));
        }

        // Quick ordnance row beneath jets
        placeSupplyButton(inv, holder, 29, SupplyKind.ROCKETS, 8, 32,
                AircraftEntity.createRocketItem(8), "Быстрый БК: Блок НУР (Воздух-Земля)",
                "Загружает 4 ракеты за предмет (Shift+ПКМ по борту).");
        placeSupplyButton(inv, holder, 31, SupplyKind.AUTOCANNON_BELT, 5, 16,
                AircraftEntity.createCannonAmmoItem(5), "Быстрый БК: Авиапушка (+100/кор.)",
                "Совместимо со всеми самолётами и ЗСУ.");
        placeSupplyButton(inv, holder, 33, SupplyKind.FLARES, 8, 32,
                AircraftEntity.createFlareItem(8), "Быстрый БК: Тепловые ловушки (ЛТЦ)",
                "Защита от ПВО и воздушных угроз (клавиша V / кнопка).");
    }

    private void populateAmmoCategory(Inventory inv, MenuHolder holder) {
        placeTopTabs(inv, holder, Category.AMMO);

        // Row 2: Combat ammunition
        placeSupplyButton(inv, holder, 19, SupplyKind.MBT_SHELL, 20, 64,
                TankEntity.makeShellItem(20), "БП Снаряд ОБТ (125/120мм)",
                "Только для ОБТ: Т-90М, Leopard 2A6M, M1A1, Раам Сеголь.");
        placeSupplyButton(inv, holder, 21, SupplyKind.ARTY_SHELL, 18, 64,
                TankEntity.makeArtilleryShellItem(18), "ОФ-снаряд САУ (152/155мм)",
                "Только для САУ: M109 Paladin и 2С35 «Коалиция-СВ».");
        placeSupplyButton(inv, holder, 23, SupplyKind.AUTOCANNON_BELT, 5, 16,
                AircraftEntity.createCannonAmmoItem(5), "Коробка ленты 30/35мм",
                "Для ЗСУ (Gepard, Тунгуска) и бортовых пушек авиации.");
        placeSupplyButton(inv, holder, 25, SupplyKind.ROCKETS, 8, 32,
                AircraftEntity.createRocketItem(8), "Ракеты НУР (Воздух-Земля)",
                "С-8КОМ, С-24Б, Hydra, Zuni для ударных самолётов.");

        // Row 3: Countermeasures, fuel, towing
        placeSupplyButton(inv, holder, 28, SupplyKind.SMOKE_GRENADE, 8, 32,
                TankEntity.makeSmokeItem(8), "Дымовые гранаты («Туча»)",
                "Завеса 902В для наземной техники (ПКМ / ЛКМ в кресле).");
        placeSupplyButton(inv, holder, 30, SupplyKind.FUEL_CANISTER, 4, 16,
                TankEntity.makeFuelItem(4), "Канистра дизеля / авиатоплива",
                "Заправка танков, ЗСУ, САУ и самолётов.");
        placeSupplyButton(inv, holder, 32, SupplyKind.FLARES, 8, 32,
                AircraftEntity.createFlareItem(8), "Тепловые ловушки (ЛТЦ)",
                "Отстрел ИК-помех и противоракетная защита самолётов.");
        placeSupplyButton(inv, holder, 34, SupplyKind.TOW_CABLE, 1, 8,
                TankEntity.makeTowCableItem(1), "Буксировочный трос",
                "ПКМ по тягачу -> ПКМ по живой или подбитой технике.");
    }

    private void placeTopTabs(Inventory inv, MenuHolder holder, Category active) {
        ItemStack back = customGuiItem(
                Material.ARROW, "gui_back",
                Component.text("◀ В главное меню", GOLD_TEXT, TextDecoration.BOLD),
                List.of(line("Вернуться к выбору категорий ангара", NamedTextColor.GRAY)),
                false
        );
        inv.setItem(0, back);
        holder.putAction(0, new SlotAction.OpenCategory(Category.MAIN));

        setButton(inv, holder, 2, Category.MBT, active == Category.MBT);
        setButton(inv, holder, 3, Category.SPAAG, active == Category.SPAAG);
        setButton(inv, holder, 4, Category.SPG, active == Category.SPG);
        setButton(inv, holder, 5, Category.AIR, active == Category.AIR);
        setButton(inv, holder, 6, Category.AMMO, active == Category.AMMO);
    }

    private void placeFooterControls(Inventory inv, MenuHolder holder, Category current, boolean spawnMode) {
        if (current != Category.AMMO) {
            ItemStack modeBtn = customGuiItem(
                    spawnMode ? Material.LIME_DYE : Material.CHEST,
                    spawnMode ? "gui_mode_spawn" : "gui_mode_item",
                    Component.text(
                            spawnMode ? "Режим ЛКМ: РАЗВЕРНУТЬ ТЕХНИКУ" : "Режим ЛКМ: ВЫДАТЬ ПРЕДМЕТОМ",
                            spawnMode ? NamedTextColor.GREEN : GOLD_TEXT,
                            TextDecoration.BOLD
                    ),
                    List.of(
                            line("Текущее действие левого клика по карточке:", NamedTextColor.GRAY),
                            line(spawnMode ? "• ЛКМ сейчас сразу ставит технику перед вами"
                                    : "• ЛКМ сейчас выдаёт предмет техники в инвентарь", NamedTextColor.WHITE),
                            Component.empty(),
                            line("Кликните сюда, чтобы переключить режим", CYAN_TEXT)
                    ),
                    false
            );
            inv.setItem(49, modeBtn);
            holder.putAction(49, new SlotAction.ToggleMode());
        } else {
            inv.setItem(49, buildOverviewBook(spawnMode));
        }

        if (current != Category.MAIN) {
            inv.setItem(45, buildOverviewBook(spawnMode));
        } else {
            inv.setItem(8, closeButton());
            holder.putAction(8, new SlotAction.CloseMenu());
        }

        inv.setItem(53, closeButton());
        holder.putAction(53, new SlotAction.CloseMenu());
    }

    private void setButton(Inventory inv, MenuHolder holder, int slot, Category target, boolean active) {
        ItemStack icon = switch (target) {
            case MBT -> customGuiItem(
                    Material.IRON_BLOCK, "gui_cat_mbt",
                    Component.text("ОБТ — Основные боевые танки", target.color, TextDecoration.BOLD),
                    List.of(
                            line("Т-90М «Прорыв», Leopard 2A6M,", NamedTextColor.GRAY),
                            line("M1A1 Abrams, Merkava Mk.3 «Раам Сеголь»", NamedTextColor.GRAY),
                            Component.empty(),
                            line("• Надёжная лобовая и бортовая броня", OLIVE_TEXT),
                            line("• 125/120мм пушка + дымы «Туча»", GOLD_TEXT),
                            Component.empty(),
                            line(active ? "✔ Открыта эта категория" : "▶ Нажмите, чтобы открыть",
                                    active ? NamedTextColor.GREEN : CYAN_TEXT)
                    ),
                    active
            );
            case SPAAG -> customGuiItem(
                    Material.SPYGLASS, "gui_cat_spaag",
                    Component.text("ЗСУ — Зенитная артиллерия (ПВО)", target.color, TextDecoration.BOLD),
                    List.of(
                            line("Flakpanzer Gepard (2x35мм), 2К22 «Тунгуска» (2x30мм)", NamedTextColor.GRAY),
                            Component.empty(),
                            line("• Усиленный зенитный урон по самолётам (24–32 ед.)", CYAN_TEXT),
                            line("• Уязвимы для танковых снарядов и пуль", CORAL_TEXT),
                            Component.empty(),
                            line(active ? "✔ Открыта эта категория" : "▶ Нажмите, чтобы открыть",
                                    active ? NamedTextColor.GREEN : CYAN_TEXT)
                    ),
                    active
            );
            case SPG -> customGuiItem(
                    Material.TNT, "gui_cat_spg",
                    Component.text("САУ — Самоходная артиллерия", target.color, TextDecoration.BOLD),
                    List.of(
                            line("M109A6 Paladin (155мм), 2С35 «Коалиция-СВ» (152мм)", NamedTextColor.GRAY),
                            Component.empty(),
                            line("• Перезарядка 15 сек | Отдельный ОФ-снаряд", GOLD_TEXT),
                            line("• Мощный взрыв по площади, слабая броня", CORAL_TEXT),
                            Component.empty(),
                            line(active ? "✔ Открыта эта категория" : "▶ Нажмите, чтобы открыть",
                                    active ? NamedTextColor.GREEN : CYAN_TEXT)
                    ),
                    active
            );
            case AIR -> customGuiItem(
                    Material.ELYTRA, "gui_cat_air",
                    Component.text("Авиация — Боевые самолёты", target.color, TextDecoration.BOLD),
                    List.of(
                            line("Су-57 «Felon», Су-25 «Грач», F-35A, A-10C", NamedTextColor.GRAY),
                            Component.empty(),
                            line("• Авиапушки (воздух-воздух / штурмовка)", CYAN_TEXT),
                            line("• Блоки ракет НУР класса «воздух-земля»", GOLD_TEXT),
                            Component.empty(),
                            line(active ? "✔ Открыта эта категория" : "▶ Нажмите, чтобы открыть",
                                    active ? NamedTextColor.GREEN : CYAN_TEXT)
                    ),
                    active
            );
            case AMMO -> customGuiItem(
                    Material.AMETHYST_SHARD, "gui_cat_ammo",
                    Component.text("Боеприпасы и снабжение", target.color, TextDecoration.BOLD),
                    List.of(
                            line("Выдача всех типов боекомплекта и расхода:", NamedTextColor.GRAY),
                            line("• Снаряды ОБТ, ОФ-снаряды САУ, ленты ЗСУ/авиации", NamedTextColor.WHITE),
                            line("• НУР ракеты, дымы «Туча», ЛТЦ, топливо и тросы", NamedTextColor.WHITE),
                            Component.empty(),
                            line(active ? "✔ Открыта эта категория" : "▶ Нажмите, чтобы открыть",
                                    active ? NamedTextColor.GREEN : CYAN_TEXT)
                    ),
                    active
            );
            case MAIN -> throw new IllegalArgumentException("MAIN has no category button");
        };
        inv.setItem(slot, icon);
        holder.putAction(slot, new SlotAction.OpenCategory(target));
    }

    private ItemStack buildGroundCard(TankType type, boolean spawnMode) {
        TankConfig.TankProfile p = tankManager.getConfig().getProfile(type);
        ItemStack card = TankEntity.makeTankItem(type, 1);
        ItemMeta meta = card.getItemMeta();

        int fwdKmh = (int) Math.round(p.maxForwardSpeed * 72.0);
        int revKmh = (int) Math.round(p.maxReverseSpeed * 72.0);
        double reloadSec = p.reloadTicks / 20.0;

        String roleBadge = switch (type.role) {
            case MBT -> "ОБТ • Основной танк";
            case SPAAG -> "ЗСУ • Зенитная самоходка";
            case SPG -> "САУ • Самоходная гаубица";
        };
        String ammoLabel = switch (type.role) {
            case MBT -> "125/120мм снаряды ОБТ (/tank shell)";
            case SPAAG -> "Ленты 30/35мм (/tank ammo)";
            case SPG -> "ОФ-снаряды 152/155мм (/tank he)";
        };

        meta.displayName(Component.text(type.displayName, Category.MAIN.color, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        lore.add(line(roleBadge, STEEL_TEXT));
        lore.add(Component.empty());
        lore.add(statLine("Прочность (ХП):", Math.round(p.maxHp) + " HP", NamedTextColor.GREEN));
        lore.add(statLine("Скорость:", fwdKmh + " км/ч (зад. " + revKmh + ")", AQUA_OR_GOLD(type.role)));
        lore.add(statLine("Вооружение:", type.cannonName, GOLD_TEXT));
        lore.add(statLine("Боекомплект:", p.maxAmmo + " — " + ammoLabel, OLIVE_TEXT));
        lore.add(statLine("Перезарядка:", String.format("%.2f сек", reloadSec), NamedTextColor.WHITE));

        if (type.role == TankType.VehicleRole.SPAAG) {
            lore.add(statLine("Урон по самолётам:", Math.round(p.airDamage) + " HP / выстрел", CYAN_TEXT));
            lore.add(statLine("Входящий урон:", "×" + trimDouble(p.bulletDamageMultiplier) + " пули | ×" + trimDouble(p.shellDamageMultiplier) + " снаряды", CORAL_TEXT));
        } else {
            lore.add(statLine("Прямой урон / Взрыв:", Math.round(p.directDamage) + " HP / сила " + trimDouble(p.explosionPower), CORAL_TEXT));
            if (type.role == TankType.VehicleRole.SPG) {
                lore.add(statLine("По броне (сплэш):", Math.round(p.shellBlastDamage) + " HP", GOLD_TEXT));
                lore.add(statLine("Входящий урон:", "×" + trimDouble(p.bulletDamageMultiplier) + " пули | ×" + trimDouble(p.shellDamageMultiplier) + " снаряды", CORAL_TEXT));
            }
        }
        lore.add(statLine("Топливо / Дымы:", Math.round(p.maxFuel) + " л | " + p.maxSmokeAmmo + " гранат", NamedTextColor.GRAY));

        lore.add(Component.empty());
        lore.add(line(spawnMode ? "▶ ЛКМ: Заспавнить перед собой" : "▶ ЛКМ: Выдать предметом в инвентарь", NamedTextColor.GREEN));
        lore.add(line("▶ ПКМ: Всегда выдать предметом", GOLD_TEXT));
        lore.add(line("▶ Shift + ЛКМ: Мгновенный спавн", CYAN_TEXT));
        lore.add(line("▶ Shift + ПКМ: Выдать полный БК + топливо", OLIVE_TEXT));

        meta.lore(lore);
        meta.addItemFlags(ItemFlag.values());
        card.setItemMeta(meta);
        return card;
    }

    private ItemStack buildAircraftCard(AircraftType type, boolean spawnMode) {
        AircraftConfig.AircraftProfile p = tankManager.getAircraftManager().getAirConfig().getProfile(type);
        ItemStack card = AircraftEntity.createPlaneItem(type, 1);
        ItemMeta meta = card.getItemMeta();

        int maxKmh = (int) Math.round(p.maxSpeed * 72.0);
        int takeoffKmh = (int) Math.round(p.takeoffSpeed * 72.0);

        meta.displayName(Component.text(type.displayName, Category.AIR.color, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        lore.add(line("Боевой самолёт • Sunspire Aviation", STEEL_TEXT));
        lore.add(Component.empty());
        lore.add(statLine("Прочность (ХП):", Math.round(p.maxHp) + " HP", NamedTextColor.GREEN));
        lore.add(statLine("Макс. скорость / Взлёт:", maxKmh + " / " + takeoffKmh + " км/ч", CYAN_TEXT));
        lore.add(statLine("Авиапушка:", type.cannonName + " (" + p.maxCannonAmmo + " сн.)", GOLD_TEXT));
        lore.add(statLine("Ракеты НУР:", type.rocketName + " (" + p.maxRockets + " шт., залп ×" + p.rocketSalvoSize + ")", CORAL_TEXT));
        lore.add(statLine("Сила НУР / по танкам:", trimDouble(p.rocketExplosionPower) + " / " + Math.round(p.rocketTankBlastDamage) + " HP", GOLD_TEXT));
        lore.add(statLine("Урон пушки по танкам:", trimDouble(p.cannonTankDamage) + " HP", OLIVE_TEXT));
        lore.add(statLine("Топливо / ЛТЦ:", Math.round(p.maxFuel) + " л | " + p.maxFlares + " ловушек", NamedTextColor.GRAY));

        lore.add(Component.empty());
        lore.add(line(spawnMode ? "▶ ЛКМ: Развернуть самолёт перед собой" : "▶ ЛКМ: Выдать модель самолётом", NamedTextColor.GREEN));
        lore.add(line("▶ ПКМ: Всегда выдать предметом", GOLD_TEXT));
        lore.add(line("▶ Shift + ЛКМ: Мгновенный спавн на ВПП", CYAN_TEXT));
        lore.add(line("▶ Shift + ПКМ: Выдать НУР + ленту + ЛТЦ + топливо", OLIVE_TEXT));

        meta.lore(lore);
        meta.addItemFlags(ItemFlag.values());
        card.setItemMeta(meta);
        return card;
    }

    private void placeSupplyButton(
            Inventory inv,
            MenuHolder holder,
            int slot,
            SupplyKind kind,
            int normalAmount,
            int shiftAmount,
            ItemStack sample,
            String title,
            String description
    ) {
        ItemMeta meta = sample.getItemMeta();
        meta.displayName(Component.text(title, GOLD_TEXT, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = List.of(
                line(description, NamedTextColor.GRAY),
                Component.empty(),
                line("▶ ЛКМ / ПКМ: Выдать ×" + normalAmount, NamedTextColor.GREEN),
                line("▶ Shift + Клик: Выдать ×" + shiftAmount, CYAN_TEXT)
        );
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.values());
        sample.setItemMeta(meta);
        inv.setItem(slot, sample);
        holder.putAction(slot, new SlotAction.Supply(kind, normalAmount, shiftAmount));
    }

    private ItemStack buildOverviewBook(boolean spawnMode) {
        return customGuiItem(
                Material.BOOK,
                "gui_info",
                Component.text("Ангар Sunspire Modern • Памятка", GOLD_TEXT, TextDecoration.BOLD),
                List.of(
                        line("Наземная техника: 4 ОБТ • 2 ЗСУ • 2 САУ", NamedTextColor.WHITE),
                        line("Авиация: 4 реактивных самолёта (НУР + пушки)", NamedTextColor.WHITE),
                        Component.empty(),
                        line("• Посадка: ПКМ по корпусу / башне", NamedTextColor.GRAY),
                        line("• Выстрел: ЛКМ | Дым/НУР/ЛТЦ: ПКМ/кнопки", NamedTextColor.GRAY),
                        line("• Зарядка БК: ПКМ (+1) или Shift+ПКМ (до фулла)", NamedTextColor.GRAY),
                        Component.empty(),
                        line("Текущий режим ЛКМ: " + (spawnMode ? "Спавн на землю" : "Предмет в инвентарь"),
                                spawnMode ? NamedTextColor.GREEN : GOLD_TEXT)
                ),
                false
        );
    }

    private ItemStack closeButton() {
        return customGuiItem(
                Material.BARRIER,
                "gui_close",
                Component.text("✖ Закрыть меню", CORAL_TEXT, TextDecoration.BOLD),
                List.of(line("Нажмите для выхода из ангара", NamedTextColor.GRAY)),
                false
        );
    }

    private ItemStack panelTile(Material fallback, String modelId) {
        ItemStack item = new ItemStack(fallback);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", modelId));
        meta.setHideTooltip(true);
        meta.displayName(Component.empty());
        meta.addItemFlags(ItemFlag.values());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack customGuiItem(
            Material fallback,
            String modelId,
            Component name,
            List<Component> lore,
            boolean activeGlint
    ) {
        ItemStack item = new ItemStack(fallback);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("sunspire", modelId));
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        if (activeGlint) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.values());
        item.setItemMeta(meta);
        return item;
    }

    private static Component line(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static Component statLine(String label, String value, TextColor valueColor) {
        return Component.text(label + " ", NamedTextColor.GRAY)
                .append(Component.text(value, valueColor))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static TextColor AQUA_OR_GOLD(TankType.VehicleRole role) {
        return role == TankType.VehicleRole.SPAAG ? CYAN_TEXT : GOLD_TEXT;
    }

    private static String trimDouble(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.01) {
            return Long.toString(Math.round(v));
        }
        return String.format("%.2f", v);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof MenuHolder holder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(event.getView().getTopInventory())) {
            return;
        }

        SlotAction action = holder.actions.get(event.getSlot());
        if (action == null) {
            return;
        }

        ClickType click = event.getClick();
        boolean isRight = click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT;
        boolean isShift = click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT;

        switch (action) {
            case SlotAction.OpenCategory open -> openCategory(player, open.category());
            case SlotAction.CloseMenu ignored -> {
                player.closeInventory();
                player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.MASTER, 0.7f, 1.1f);
            }
            case SlotAction.ToggleMode ignored -> {
                boolean next = !isSpawnMode(player);
                spawnModeByPlayer.put(player.getUniqueId(), next);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 0.8f, next ? 1.35f : 0.85f);
                openCategory(player, holder.category);
            }
            case SlotAction.GroundVehicle ground -> handleGroundClick(player, ground.type(), isRight, isShift);
            case SlotAction.AirVehicle air -> handleAirClick(player, air.type(), isRight, isShift);
            case SlotAction.Supply supply -> handleSupplyClick(player, supply, isShift);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    private void handleGroundClick(Player player, TankType type, boolean rightClick, boolean shiftClick) {
        if (shiftClick && rightClick) {
            giveGroundKit(player, type);
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, 0.85f, 1.2f);
            player.sendMessage(Component.text("Выдан боекомплект и топливо для " + type.displayName + ".", NamedTextColor.GREEN));
            return;
        }

        boolean shouldSpawn = shiftClick ? !rightClick : (!rightClick && isSpawnMode(player));
        if (shouldSpawn) {
            Location spawnLoc = resolveSpawnLocation(player);
            player.closeInventory();
            tankManager.spawnTank(spawnLoc, type, player);
            TankConfig.TankProfile prof = tankManager.getConfig().getProfile(type);
            player.playSound(spawnLoc, Sound.BLOCK_ANVIL_PLACE, SoundCategory.MASTER, 0.7f, 0.8f);
            player.sendMessage(Component.text(
                    type.displayName + " развёрнута! ХП: " + Math.round(prof.maxHp)
                            + " | БК: 0/" + prof.maxAmmo + " | Топливо: "
                            + Math.round(prof.startingFuel) + "/" + Math.round(prof.maxFuel) + " л",
                    NamedTextColor.GREEN
            ));
        } else {
            player.getInventory().addItem(TankEntity.makeTankItem(type, 1));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.MASTER, 0.85f, 1.15f);
            player.sendMessage(Component.text("Выдан предмет: " + type.displayName + ". ПКМ по блоку — развернуть.", NamedTextColor.GOLD));
        }
    }

    private void handleAirClick(Player player, AircraftType type, boolean rightClick, boolean shiftClick) {
        AircraftManager airManager = tankManager.getAircraftManager();
        if (airManager == null) {
            player.sendMessage(Component.text("Авиамодуль не инициализирован.", NamedTextColor.RED));
            return;
        }

        if (shiftClick && rightClick) {
            giveAirKit(player, type);
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, 0.85f, 1.2f);
            player.sendMessage(Component.text("Выдан авиационный БК (НУР + лента + ЛТЦ + топливо) для " + type.displayName + ".", NamedTextColor.GREEN));
            return;
        }

        boolean shouldSpawn = shiftClick ? !rightClick : (!rightClick && isSpawnMode(player));
        if (shouldSpawn) {
            Location spawnLoc = resolveSpawnLocation(player);
            player.closeInventory();
            airManager.spawnAircraft(spawnLoc, type);
            AircraftConfig.AircraftProfile prof = airManager.getAirConfig().getProfile(type);
            player.playSound(spawnLoc, Sound.BLOCK_ANVIL_PLACE, SoundCategory.MASTER, 0.75f, 0.7f);
            player.sendMessage(Component.text(
                    type.displayName + " выведен на стоянку! ХП: " + Math.round(prof.maxHp)
                            + " | Пушка: " + pAmmo(prof.startingCannonAmmo, prof.maxCannonAmmo)
                            + " | НУР: " + pAmmo(prof.startingRockets, prof.maxRockets),
                    NamedTextColor.GREEN
            ));
        } else {
            player.getInventory().addItem(AircraftEntity.createPlaneItem(type, 1));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.MASTER, 0.85f, 1.15f);
            player.sendMessage(Component.text("Выдан предмет самолёта: " + type.displayName + ". ПКМ по ВПП — развернуть.", NamedTextColor.GOLD));
        }
    }

    private void handleSupplyClick(Player player, SlotAction.Supply supply, boolean shiftClick) {
        int amount = shiftClick ? supply.shiftAmount() : supply.normalAmount();
        ItemStack stack = switch (supply.kind()) {
            case MBT_SHELL -> TankEntity.makeShellItem(amount);
            case ARTY_SHELL -> TankEntity.makeArtilleryShellItem(amount);
            case AUTOCANNON_BELT -> AircraftEntity.createCannonAmmoItem(amount);
            case ROCKETS -> AircraftEntity.createRocketItem(amount);
            case SMOKE_GRENADE -> TankEntity.makeSmokeItem(amount);
            case FLARES -> AircraftEntity.createFlareItem(amount);
            case FUEL_CANISTER -> TankEntity.makeFuelItem(amount);
            case TOW_CABLE -> TankEntity.makeTowCableItem(amount);
        };
        player.getInventory().addItem(stack);
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.MASTER, 0.85f, 1.25f);
        player.sendMessage(Component.text("Выдано снабжение ×" + amount + " в инвентарь.", NamedTextColor.GOLD));
    }

    private void giveGroundKit(Player player, TankType type) {
        switch (type.role) {
            case MBT -> player.getInventory().addItem(TankEntity.makeShellItem(20));
            case SPAAG -> player.getInventory().addItem(AircraftEntity.createCannonAmmoItem(5));
            case SPG -> player.getInventory().addItem(TankEntity.makeArtilleryShellItem(18));
        }
        player.getInventory().addItem(
                TankEntity.makeSmokeItem(6),
                TankEntity.makeFuelItem(3)
        );
    }

    private void giveAirKit(Player player, AircraftType type) {
        AircraftConfig.AircraftProfile prof = tankManager.getAircraftManager().getAirConfig().getProfile(type);
        int rocketPacks = Math.max(1, (int) Math.ceil(prof.maxRockets / 4.0));
        int ammoBoxes = Math.max(1, (int) Math.ceil(prof.maxCannonAmmo / 100.0));
        int flarePacks = Math.max(1, (int) Math.ceil(prof.maxFlares / 4.0));
        player.getInventory().addItem(
                AircraftEntity.createRocketItem(rocketPacks),
                AircraftEntity.createCannonAmmoItem(ammoBoxes),
                AircraftEntity.createFlareItem(flarePacks),
                TankEntity.makeFuelItem(4)
        );
    }

    private static Location resolveSpawnLocation(Player player) {
        Location eye = player.getEyeLocation();
        RayTraceResult hit = player.getWorld().rayTraceBlocks(eye, eye.getDirection(), 14.0, FluidCollisionMode.NEVER, true);
        if (hit != null && hit.getHitBlock() != null) {
            Location loc = hit.getHitBlock().getLocation().add(0.5, 1.0, 0.5);
            loc.setYaw(player.getLocation().getYaw());
            loc.setPitch(0.0f);
            return loc;
        }
        Location loc = player.getLocation().clone();
        loc.setPitch(0.0f);
        return loc;
    }

    private static String pAmmo(int cur, int max) {
        return cur + "/" + max;
    }
}
