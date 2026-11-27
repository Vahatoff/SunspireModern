package ru.navihacker.sunspire.air;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import ru.navihacker.sunspire.menu.VehicleMenu;
import ru.navihacker.sunspire.tank.TankEntity;
import ru.navihacker.sunspire.tank.TankManager;

import java.util.Arrays;
import java.util.List;

public final class PlaneCommand implements CommandExecutor, TabCompleter {

    private final AircraftManager airManager;
    private final TankManager tankManager;
    private final VehicleMenu menu;

    public PlaneCommand(AircraftManager airManager, TankManager tankManager, VehicleMenu menu) {
        this.airManager = airManager;
        this.tankManager = tankManager;
        this.menu = menu;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "menu", "gui", "ui", "hangar" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                menu.openCategory(player, VehicleMenu.Category.AIR);
                return true;
            }
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                AircraftType type = AircraftType.SU25;
                if (args.length >= 2) {
                    type = AircraftType.fromInput(args[1]);
                    if (type == null) {
                        player.sendMessage(Component.text(
                                "Неизвестный самолёт: " + args[1] + ". Доступны: su57, su25, f35a, a10c",
                                NamedTextColor.RED
                        ));
                        return true;
                    }
                }
                Location loc = player.getLocation();
                loc.setPitch(0);
                AircraftConfig.AircraftProfile prof = airManager.getAirConfig().getProfile(type);
                airManager.spawnAircraft(loc, type);
                player.sendMessage(Component.text(
                        type.displayName + " развёрнут! ХП: " + Math.round(prof.maxHp)
                                + " | Пушка: " + prof.startingCannonAmmo + "/" + prof.maxCannonAmmo
                                + " | НУР: " + prof.startingRockets + "/" + prof.maxRockets
                                + " | Топливо: " + Math.round(prof.startingFuel) + "/" + Math.round(prof.maxFuel) + " л",
                        NamedTextColor.AQUA
                ));
            }
            case "give", "item" -> {
                AircraftType type = AircraftType.SU57;
                if (args.length >= 2) {
                    type = AircraftType.fromInput(args[1]);
                    if (type == null) {
                        sender.sendMessage(Component.text(
                                "Неизвестный самолёт: " + args[1] + ". Доступны: su57, su25, f35a, a10c",
                                NamedTextColor.RED
                        ));
                        return true;
                    }
                }
                Player target = sender instanceof Player p ? p : null;
                int count = 1;
                if (args.length >= 3) {
                    Player found = Bukkit.getPlayerExact(args[2]);
                    if (found != null) {
                        target = found;
                        if (args.length >= 4) count = parseCount(args[3], 1, 16);
                    } else {
                        count = parseCount(args[2], 1, 16);
                    }
                }
                if (target == null) {
                    sender.sendMessage(Component.text("Укажите игрока: /plane give <тип> <игрок> [кол-во]", NamedTextColor.RED));
                    return true;
                }
                target.getInventory().addItem(AircraftEntity.createPlaneItem(type, count));
                target.sendMessage(Component.text("Получен самолёт: " + type.displayName + " (x" + count + "). ПКМ по земле — развернуть.", NamedTextColor.AQUA));
            }
            case "list", "info" -> {
                sender.sendMessage(Component.text("=== Sunspire Modern — Авиация ===", NamedTextColor.AQUA));
                for (AircraftType t : AircraftType.values()) {
                    AircraftConfig.AircraftProfile p = airManager.getAirConfig().getProfile(t);
                    int kmh = (int) Math.round(p.maxSpeed * 720.0);
                    sender.sendMessage(Component.text(
                            String.format("• %s (%s): ХП %.0f | %s (%d, броня %.1f) | %s (%d, урон %.0f) | ЛТЦ %d | %d км/ч",
                                    t.id, t.displayName, p.maxHp,
                                    t.cannonName, p.maxCannonAmmo, p.cannonTankDamage,
                                    t.rocketName, p.maxRockets, p.rocketTankBlastDamage,
                                    p.maxFlares, kmh),
                            NamedTextColor.GOLD
                    ));
                }
            }
            case "rocket", "nur", "rockets" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 8, 64) : 8;
                player.getInventory().addItem(AircraftEntity.createRocketItem(count));
                player.sendMessage(Component.text("Выдано ракет НУР: " + count + " (по +4 НУР на предмет). ПКМ по самолёту — подвесить!", NamedTextColor.GOLD));
            }
            case "ammo", "gun", "bullets" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 4, 64) : 4;
                player.getInventory().addItem(AircraftEntity.createCannonAmmoItem(count));
                player.sendMessage(Component.text("Выдано коробок 30мм/25мм ленты: " + count + " (+100 сн./кор.). ПКМ по самолёту!", NamedTextColor.YELLOW));
            }
            case "flare", "flares", "ltc" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 4, 64) : 4;
                player.getInventory().addItem(AircraftEntity.createFlareItem(count));
                player.sendMessage(Component.text("Выдано кассет ЛТЦ: " + count + " (+4 залпа/шт.). ПКМ по самолёту!", NamedTextColor.AQUA));
            }
            case "fuel" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 4, 64) : 4;
                player.getInventory().addItem(TankEntity.makeFuelItem(count));
                player.sendMessage(Component.text("Выдано канистр топлива: " + count + ". ПКМ по самолёту — заправить!", NamedTextColor.GREEN));
            }
            case "tow", "cable" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 1, 16) : 1;
                player.getInventory().addItem(TankEntity.makeTowCableItem(count));
                player.sendMessage(Component.text("Выдан буксировочный трос x" + count + ". Можно цеплять самолёт к танку или самолёт к самолёту!", NamedTextColor.YELLOW));
            }
            case "untow" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                if (tankManager.detachNearestTow(player.getLocation(), 20.0, player) == 0) {
                    player.sendMessage(Component.text("Рядом нет сцепленной техники.", NamedTextColor.RED));
                }
            }
            case "remove" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int removed = airManager.removeNearest(player.getLocation(), 16.0);
                if (removed > 0) {
                    player.sendMessage(Component.text("Ближайший самолёт удалён.", NamedTextColor.YELLOW));
                } else {
                    player.sendMessage(Component.text("Рядом (в радиусе 16 блоков) нет самолётов.", NamedTextColor.RED));
                }
            }
            case "removeall" -> {
                int count = airManager.removeAll();
                sender.sendMessage(Component.text("Удалено самолётов: " + count, NamedTextColor.YELLOW));
            }
            default -> sendHelp(sender);
        }
        return true;
    }

    private static int parseCount(String raw, int fallback, int max) {
        try {
            return Math.max(1, Math.min(max, Integer.parseInt(raw)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(Component.text("=== Sunspire Modern — Авиация ===", NamedTextColor.AQUA));
        sender.sendMessage(Component.text("/plane menu — открыть ангар авиации (самолёты + БК)", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("/plane spawn <su57|su25|f35a|a10c> — заспавнить самолёт", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/plane give <тип> [игрок] [кол-во] — выдать самолёт предметом", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/plane list — ТТХ всех 4 самолётов (Су-57, Су-25, F-35A, A-10C)", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/plane rocket / ammo / flare / fuel / tow [кол-во] — НУР, лента 30мм, ЛТЦ, топливо, трос", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/plane untow / remove / removeall — отцепить трос или удалить самолёты", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("В полёте: Мышь — курс/тангаж | W/S — газ | Пробел — форсаж | ЛКМ — пушка | ПКМ — НУР | F — ЛТЦ", NamedTextColor.YELLOW));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("menu", "spawn", "give", "list", "rocket", "ammo", "flare", "fuel", "tow", "untow", "remove", "removeall", "help");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("spawn") || args[0].equalsIgnoreCase("give"))) {
            return Arrays.stream(AircraftType.values()).map(t -> t.id).toList();
        }
        return List.of();
    }
}
