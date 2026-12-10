package com.eduardo.teams.meteor;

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

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Comando administrativo /meteoros (aliases: /meteoro, /chuvademeteoros).
 */
public class MeteorShowerCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "proximo", "status", "parar");

    private final MeteorShowerManager meteorManager;

    public MeteorShowerCommand(MeteorShowerManager meteorManager) {
        this.meteorManager = meteorManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /meteoros.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("iniciar") || args[0].equalsIgnoreCase("start")) {
            if (meteorManager.startEvent(null)) {
                sender.sendMessage(Component.text("☄ Chuva de Meteoros iniciada (4 meteoros em 8 minutos)!", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("Não foi possível iniciar a Chuva de Meteoros.", NamedTextColor.RED));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "aqui" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /meteoros aqui.", NamedTextColor.RED));
                    return true;
                }
                Location loc = meteorManager.computeLocationInFrontOf(player);
                if (meteorManager.startEvent(loc)) {
                    String where = (loc != null) ? MeteorShowerManager.formatCoords(loc) : "posição aleatória no Overworld";
                    player.sendMessage(Component.text("☄ Chuva de Meteoros iniciada! 1º meteoro caindo em " + where + "!", NamedTextColor.GREEN));
                }
            }
            case "proximo", "next" -> {
                if (!meteorManager.isActive()) {
                    sender.sendMessage(Component.text("Nenhuma Chuva de Meteoros ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                if (meteorManager.forceNextMeteor()) {
                    sender.sendMessage(Component.text("☄ Próximo meteoro lançado imediatamente!", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Todos os 4 meteoros deste evento já foram lançados.", NamedTextColor.YELLOW));
                }
            }
            case "status" -> sender.sendMessage(Component.text("☄ " + meteorManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop", "cancelar" -> {
                if (!meteorManager.isActive()) {
                    sender.sendMessage(Component.text("Nenhuma Chuva de Meteoros ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                meteorManager.stopEvent(true);
                sender.sendMessage(Component.text("☄ Chuva de Meteoros encerrada e crateras restauradas!", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /meteoros [iniciar|aqui|proximo|status|parar]", NamedTextColor.YELLOW));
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
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        return Collections.emptyList();
    }
}
