package com.eduardo.teams.convoy;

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
 * Comando administrativo /comboio (aliases: /payload, /carga).
 */
public class ConvoyCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "status", "parar");

    private final ConvoyManager convoyManager;

    public ConvoyCommand(ConvoyManager convoyManager) {
        this.convoyManager = convoyManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /comboio.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("iniciar") || args[0].equalsIgnoreCase("start")) {
            convoyManager.startRandomConvoyAsync(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "aqui" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /comboio aqui.", NamedTextColor.RED));
                    return true;
                }
                convoyManager.startConvoyHereAsync(player);
            }
            case "status" -> sender.sendMessage(Component.text("🚂 " + convoyManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop", "cancelar" -> {
                if (!convoyManager.isActive()) {
                    sender.sendMessage(Component.text("Não há nenhum Comboio ativo no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                convoyManager.stopConvoy(true);
                sender.sendMessage(Component.text("🚂 Comboio encerrado com sucesso.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /comboio [iniciar|aqui|status|parar]", NamedTextColor.YELLOW));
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
