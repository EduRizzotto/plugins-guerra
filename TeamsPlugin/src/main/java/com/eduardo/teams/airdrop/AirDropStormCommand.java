package com.eduardo.teams.airdrop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * Comando /airdrops [iniciar [qtd] [intervalo_seg] | <qtd> [intervalo_seg] | status | parar]
 * Dispara o evento Chuva de AirDrops (varias Caixas de Suprimentos caindo em sequencia).
 */
public class AirDropStormCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "status", "parar");

    private final AirDropManager airDropManager;

    public AirDropStormCommand(AirDropManager airDropManager) {
        this.airDropManager = airDropManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /airdrops.", NamedTextColor.RED));
            return true;
        }

        World world = sender instanceof Player p ? p.getWorld() : Bukkit.getWorlds().getFirst();

        if (args.length == 0) {
            startStorm(sender, world, AirDropManager.DEFAULT_STORM_COUNT, AirDropManager.DEFAULT_STORM_INTERVAL_SECONDS);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "iniciar", "start" -> {
                int count = parseIntOrDefault(args, 1, AirDropManager.DEFAULT_STORM_COUNT);
                int interval = parseIntOrDefault(args, 2, AirDropManager.DEFAULT_STORM_INTERVAL_SECONDS);
                if (count < 0 || interval < 0) {
                    sender.sendMessage(Component.text("Use numeros validos! Ex.: /airdrops iniciar 5 30", NamedTextColor.RED));
                    return true;
                }
                startStorm(sender, world, count, interval);
            }
            case "status" -> sender.sendMessage(Component.text("📦 " + airDropManager.getStormStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop" -> {
                if (!airDropManager.isStormActive()) {
                    sender.sendMessage(Component.text("Nenhuma Chuva de AirDrops esta ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                airDropManager.stopAirDropStorm(true);
                sender.sendMessage(Component.text("📦 Chuva de AirDrops interrompida.", NamedTextColor.GREEN));
            }
            default -> {
                // Atalho: /airdrops <quantidade> [intervalo_seg]
                Integer customCount = tryParseInt(args[0]);
                if (customCount != null) {
                    int interval = parseIntOrDefault(args, 1, AirDropManager.DEFAULT_STORM_INTERVAL_SECONDS);
                    if (interval < 0) {
                        sender.sendMessage(Component.text("Intervalo invalido! Ex.: /airdrops 6 25", NamedTextColor.RED));
                        return true;
                    }
                    startStorm(sender, world, customCount, interval);
                    return true;
                }
                sender.sendMessage(Component.text("Uso: /airdrops [iniciar [qtd] [seg] | <qtd> [seg] | status | parar]", NamedTextColor.YELLOW));
            }
        }

        return true;
    }

    private void startStorm(CommandSender sender, World world, int count, int interval) {
        int clampedCount = Math.max(AirDropManager.MIN_STORM_COUNT, Math.min(AirDropManager.MAX_STORM_COUNT, count));
        int clampedInterval = Math.max(AirDropManager.MIN_STORM_INTERVAL_SECONDS, Math.min(AirDropManager.MAX_STORM_INTERVAL_SECONDS, interval));
        if (airDropManager.startAirDropStorm(world, clampedCount, clampedInterval)) {
            sender.sendMessage(Component.text(
                    "📦 Chuva de AirDrops iniciada: " + clampedCount + " caixas (1 a cada " + clampedInterval + "s)!",
                    NamedTextColor.GREEN
            ));
        } else {
            sender.sendMessage(Component.text("Nao foi possivel iniciar a Chuva de AirDrops.", NamedTextColor.RED));
        }
    }

    private Integer tryParseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private int parseIntOrDefault(String[] args, int index, int def) {
        if (args.length <= index) {
            return def;
        }
        Integer parsed = tryParseInt(args[index]);
        return parsed != null ? parsed : -1;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("iniciar")) {
            return List.of("3", "5", "8", "10");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("iniciar")) {
            return List.of("15", "20", "30", "45");
        }
        return List.of();
    }
}
