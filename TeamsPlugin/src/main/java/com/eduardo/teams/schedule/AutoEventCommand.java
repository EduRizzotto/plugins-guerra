package com.eduardo.teams.schedule;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * Comando /eventos [status|proximo|pausar|retomar] (OP / teams.admin) para gerenciar o agendador automatico.
 */
public class AutoEventCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("status", "proximo", "pausar", "retomar");

    private final AutoEventScheduler scheduler;

    public AutoEventCommand(AutoEventScheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /eventos.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(Component.text("📅 " + scheduler.getStatusSummary(), NamedTextColor.YELLOW));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "proximo", "next" -> {
                String started = scheduler.forceTriggerNextNow();
                if (started != null) {
                    sender.sendMessage(Component.text("📅 Evento automático iniciado agora: " + started, NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar agora (ja existe outro evento em andamento).", NamedTextColor.RED));
                }
            }
            case "pausar", "pause" -> {
                scheduler.setPaused(true);
                sender.sendMessage(Component.text("⏸ Agendador automático de eventos PAUSADO.", NamedTextColor.YELLOW));
            }
            case "retomar", "resume" -> {
                scheduler.setPaused(false);
                sender.sendMessage(Component.text("▶ Agendador automático de eventos RETOMADO.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /eventos [status|proximo|pausar|retomar]", NamedTextColor.YELLOW));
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
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        return List.of();
    }
}
