package com.eduardo.teams.skyhunt;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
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
 * Comando /alvos [iniciar|aqui|status|parar] (exclusivo para OP / teams.admin).
 */
public class SkyHuntCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "status", "parar");

    private final SkyHuntManager skyManager;

    public SkyHuntCommand(SkyHuntManager skyManager) {
        this.skyManager = skyManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /alvos.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("iniciar") || args[0].equalsIgnoreCase("start")) {
            if (skyManager.startEvent(null)) {
                sender.sendMessage(Component.text("🎯 Construindo o Observatório de Caça Aérea em zona neutra...", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("Nao foi possivel iniciar a Caca aos Alvos Aereos agora.", NamedTextColor.RED));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "aqui", "here" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /alvos aqui.", NamedTextColor.RED));
                    return true;
                }
                Location loc = skyManager.computeLocationInFrontOf(p);
                if (loc == null || !skyManager.startEvent(loc)) {
                    p.sendMessage(Component.text("O evento so pode ser iniciado no Overworld.", NamedTextColor.RED));
                } else {
                    p.sendMessage(Component.text("🎯 Construindo o Observatório de Caça Aérea na sua frente!", NamedTextColor.GREEN));
                }
            }
            case "status" -> sender.sendMessage(Component.text("🎯 " + skyManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop" -> {
                if (!skyManager.isActive() && !skyManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhum evento Caca aos Alvos Aereos ativo.", NamedTextColor.YELLOW));
                    return true;
                }
                skyManager.stopEvent(true);
                sender.sendMessage(Component.text("🎯 Caça aos Alvos Aéreos encerrada e Arena restaurada.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /alvos [iniciar|aqui|status|parar]", NamedTextColor.YELLOW));
        }
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) return List.of();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        return List.of();
    }
}
