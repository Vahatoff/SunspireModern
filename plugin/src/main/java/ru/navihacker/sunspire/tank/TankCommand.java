package ru.navihacker.sunspire.tank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import ru.navihacker.sunspire.air.AircraftEntity;
import ru.navihacker.sunspire.menu.VehicleMenu;

import java.util.Arrays;
import java.util.List;

public final class TankCommand implements CommandExecutor, TabCompleter {

    private final TankManager manager;
    private final VehicleMenu menu;

    public TankCommand(TankManager manager, VehicleMenu menu) {
        this.manager = manager;
        this.menu = menu;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player
                    && (label.equalsIgnoreCase("sunspire") || label.equalsIgnoreCase("ssm"))) {
                menu.openMain(player);
                return true;
            }
            sendHelp(sender);
            return true;
        }
        if (args[0].equalsIgnoreCase("help")) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "menu", "gui", "ui", "hangar" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                menu.openMain(player);
                return true;
            }
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                TankType type = TankType.T90M;
                if (args.length >= 2) {
                    type = TankType.fromInput(args[1]);
                    if (type == null) {
                        player.sendMessage(Component.text(
                                "Неизвестная техника: " + args[1] + ". Доступны: t90m, leopard2a6m, m1a1, raamsagol, gepard, tunguska, paladin, koalitsiya",
                                NamedTextColor.RED
                        ));
                        return true;
                    }
                }
                Location loc = player.getLocation();
                loc.setPitch(0);
                TankConfig.TankProfile prof = manager.getConfig().getProfile(type);
                manager.spawnTank(loc, type, player);
                player.sendMessage(Component.text(
                        type.displayName + " развёрнута! ХП: " + Math.round(prof.maxHp)
                                + " | Топливо: " + Math.round(prof.startingFuel) + "/" + Math.round(prof.maxFuel) + " л"
                                + " | БК: 0/" + prof.maxAmmo + " | Дымы: 0/" + prof.maxSmokeAmmo,
                        NamedTextColor.GREEN
                ));
            }
            case "give", "item" -> {
                TankType type = TankType.T90M;
                if (args.length >= 2) {
                    type = TankType.fromInput(args[1]);
                    if (type == null) {
                        sender.sendMessage(Component.text(
                                "Неизвестная техника: " + args[1] + ". Доступны: t90m, leopard2a6m, m1a1, raamsagol, gepard, tunguska, paladin, koalitsiya",
                                NamedTextColor.RED
                        ));
                        return true;
                    }
                }
                Player target = sender instanceof Player p ? p : null;
                int count = 1;
                if (args.length >= 3) {
                    Player found = org.bukkit.Bukkit.getPlayerExact(args[2]);
                    if (found != null) {
                        target = found;
                        if (args.length >= 4) {
                            count = parseCount(args[3], 1, 16);
                        }
                    } else {
                        count = parseCount(args[2], 1, 16);
                    }
                }
                if (target == null) {
                    sender.sendMessage(Component.text("Укажите игрока: /tank give <тип> <игрок> [кол-во]", NamedTextColor.RED));
                    return true;
                }
                target.getInventory().addItem(TankEntity.makeTankItem(type, count));
                target.sendMessage(Component.text("Получена техника: " + type.displayName + " (x" + count + "). ПКМ по блоку — развернуть.", NamedTextColor.GOLD));
                if (!target.equals(sender)) {
                    sender.sendMessage(Component.text("Выдано " + type.shortName + " x" + count + " игроку " + target.getName(), NamedTextColor.GREEN));
                }
            }
            case "list", "info" -> {
                sender.sendMessage(Component.text("=== Sunspire Modern — Наземная техника ===", NamedTextColor.GOLD));
                for (TankType t : TankType.values()) {
                    TankConfig.TankProfile p = manager.getConfig().getProfile(t);
                    int fwdKmh = (int) Math.round(p.maxForwardSpeed * 72.0);
                    int revKmh = (int) Math.round(p.maxReverseSpeed * 72.0);
                    String roleTag = switch (t.role) {
                        case MBT -> "ОБТ";
                        case SPAAG -> "ЗСУ";
                        case SPG -> "САУ";
                    };
                    String dmgDesc = t.role == TankType.VehicleRole.SPAAG
                            ? String.format("возд %.1f / танк %.1f", p.airDamage, p.shellBlastDamage)
                            : String.format("пех/взр %.0f / танк %.0f, фугас %.1f", p.directDamage, p.shellBlastDamage, p.explosionPower);
                    sender.sendMessage(Component.text(
                            String.format("• [%s] %s (%s): ХП %.0f | %s (%.2fc, %s) | БК %d | %d/%d км/ч",
                                    roleTag, t.id, t.displayName, p.maxHp, t.cannonName,
                                    p.reloadTicks / 20.0, dmgDesc, p.maxAmmo, fwdKmh, revKmh),
                            NamedTextColor.AQUA
                    ));
                }
            }
            case "shell" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = 20;
                if (args.length >= 2) {
                    try {
                        count = Math.max(1, Math.min(64, Integer.parseInt(args[1])));
                    } catch (NumberFormatException ignored) {
                    }
                }
                player.getInventory().addItem(TankEntity.makeShellItem(count));
                player.sendMessage(Component.text("Выдано БП снарядов ОБТ: " + count + ". ПКМ по танку — зарядить (+1), Shift+ПКМ — до полного БК.", NamedTextColor.GOLD));
            }
            case "he", "arty", "artillery", "howitzer" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 18, 64) : 18;
                player.getInventory().addItem(TankEntity.makeArtilleryShellItem(count));
                player.sendMessage(Component.text("Выдано ОФ-снарядов САУ (152/155мм): " + count + ". ПКМ по САУ — зарядить (+1), Shift+ПКМ — до полного БК.", NamedTextColor.RED));
            }
            case "ammo", "belt" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 5, 64) : 5;
                player.getInventory().addItem(AircraftEntity.createCannonAmmoItem(count));
                player.sendMessage(Component.text("Выдано коробок ленты 30/35мм (" + (count * 100) + " сн. для ЗСУ/авиации). ПКМ — зарядить (+100), Shift+ПКМ — до полного БК.", NamedTextColor.YELLOW));
            }
            case "smoke", "tucha" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = 8;
                if (args.length >= 2) {
                    try {
                        count = Math.max(1, Math.min(64, Integer.parseInt(args[1])));
                    } catch (NumberFormatException ignored) {
                    }
                }
                player.getInventory().addItem(TankEntity.makeSmokeItem(count));
                player.sendMessage(Component.text("Выдано дымовых гранат: " + count + ". ПКМ по танку — зарядить (+1), Shift+ПКМ — до полного БК.", NamedTextColor.AQUA));
            }
            case "fuel" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 4, 64) : 4;
                player.getInventory().addItem(TankEntity.makeFuelItem(count));
                player.sendMessage(Component.text("Выдано канистр топлива: " + count + ". ПКМ по танку — заправить (+1), Shift+ПКМ — до полного бака.", NamedTextColor.GREEN));
            }
            case "tow", "cable" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int count = args.length >= 2 ? parseCount(args[1], 1, 16) : 1;
                player.getInventory().addItem(TankEntity.makeTowCableItem(count));
                player.sendMessage(Component.text("Выдан буксировочный трос x" + count + ". ПКМ по тягачу, затем ПКМ по второму танку (живому или подбитому).", NamedTextColor.YELLOW));
            }
            case "untow" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                if (manager.detachNearestTow(player.getLocation(), 18.0, player) == 0) {
                    player.sendMessage(Component.text("Рядом нет сцепленных танков.", NamedTextColor.RED));
                }
            }
            case "remove" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Команда только для игроков.", NamedTextColor.RED));
                    return true;
                }
                int removed = manager.removeNearest(player.getLocation(), 12.0);
                if (removed > 0) {
                    player.sendMessage(Component.text("Ближайший танк удалён.", NamedTextColor.YELLOW));
                } else {
                    player.sendMessage(Component.text("Рядом (в радиусе 12 блоков) нет танков.", NamedTextColor.RED));
                }
            }
            case "removeall" -> {
                int count = manager.removeAll();
                sender.sendMessage(Component.text("Удалено танков: " + count, NamedTextColor.YELLOW));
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
        sender.sendMessage(Component.text("=== Sunspire Modern ===", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("/tank menu (или /sunspire) — интерактивный ангар с категориями техники и БК", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("/tank spawn <тип> — заспавнить технику (ОБТ, ЗСУ, САУ)", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/tank give <тип> [игрок] [кол-во] — выдать технику предметом в инвентарь", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/tank list — характеристики всех 8 единиц наземной техники", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/tank shell / he / ammo / fuel / smoke / tow [кол-во] — БК ОБТ, ОФ САУ, лента ЗСУ, топливо, дым, трос", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/tank untow / remove / removeall — отцепить трос или удалить технику", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("Посадка: ПКМ по корпусу/башне | Зарядка/Заправка/Буксир: ПКМ предметом", NamedTextColor.AQUA));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("menu", "spawn", "give", "list", "shell", "he", "ammo", "fuel", "smoke", "tow", "untow", "remove", "removeall", "help");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("spawn")
                || args[0].equalsIgnoreCase("give")
                || args[0].equalsIgnoreCase("item"))) {
            return Arrays.stream(TankType.values()).map(t -> t.id).toList();
        }
        if (args.length == 3 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("item"))) {
            return org.bukkit.Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
