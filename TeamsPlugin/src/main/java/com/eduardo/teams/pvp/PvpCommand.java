package com.eduardo.teams.pvp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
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
 * Comando administrativo /pvp <on|off|status> para ligar ou desligar o PvP global do servidor.
 */
public class PvpCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("on", "off", "status");

    private final PvpManager pvpManager;

    public PvpCommand(PvpManager pvpManager) {
        this.pvpManager = pvpManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /pvp.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            boolean enabled = pvpManager.isPvpEnabled();
            sender.sendMessage(
                    Component.text("⚔ PvP do servidor está atualmente ", NamedTextColor.YELLOW)
                            .append(Component.text(enabled ? "ATIVADO (ON)" : "DESATIVADO (OFF)",
                                    enabled ? NamedTextColor.GREEN : NamedTextColor.RED, TextDecoration.BOLD))
                            .append(Component.text(". Use /pvp on ou /pvp off.", NamedTextColor.GRAY))
            );
            return true;
        }

        String arg = args[0].toLowerCase(Locale.ROOT);
        switch (arg) {
            case "on", "ligar", "ativar", "enable" -> {
                if (pvpManager.isPvpEnabled()) {
                    sender.sendMessage(Component.text("⚔ O PvP do servidor já está ATIVADO!", NamedTextColor.YELLOW));
                    return true;
                }
                pvpManager.setPvpEnabled(true);
                Bukkit.broadcast(
                        Component.text("⚔ [PvP] ", NamedTextColor.RED, TextDecoration.BOLD)
                                .append(Component.text("O PvP do servidor foi ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                                .append(Component.text("ATIVADO", NamedTextColor.GREEN, TextDecoration.BOLD))
                                .append(Component.text("! Cuidado com seus inimigos!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                );
                for (Player online : Bukkit.getOnlinePlayers()) {
                    online.playSound(online.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.MASTER, 0.5f, 1.3f);
                }
            }
            case "off", "desligar", "desativar", "disable" -> {
                if (!pvpManager.isPvpEnabled()) {
                    sender.sendMessage(Component.text("🛡 O PvP do servidor já está DESATIVADO!", NamedTextColor.YELLOW));
                    return true;
                }
                pvpManager.setPvpEnabled(false);
                Bukkit.broadcast(
                        Component.text("🛡 [PvP] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                                .append(Component.text("O PvP do servidor foi ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                                .append(Component.text("DESATIVADO", NamedTextColor.RED, TextDecoration.BOLD))
                                .append(Component.text(" pela administração!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                );
                for (Player online : Bukkit.getOnlinePlayers()) {
                    online.playSound(online.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.MASTER, 0.7f, 1.1f);
                }
            }
            default -> sender.sendMessage(
                    Component.text("Uso correto: /pvp <on|off|status>", NamedTextColor.YELLOW)
            );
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
            return SUBCOMMANDS.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }
        return Collections.emptyList();
    }
}
