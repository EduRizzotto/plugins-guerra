package com.eduardo.teams.bloodmoon;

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
 * Comando /luadesangue [iniciar|aqui|status|parar] (exclusivo para OP / teams.admin).
 */
public class BloodMoonCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "status", "parar");

    private final BloodMoonManager bloodMoonManager;

    public BloodMoonCommand(BloodMoonManager bloodMoonManager) {
        this.bloodMoonManager = bloodMoonManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /luadesangue.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            if (bloodMoonManager.startEvent(null)) {
                sender.sendMessage(Component.text("🩸 Gerando os 2 Altares da Lua de Sangue...", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("Nao foi possivel iniciar a Lua de Sangue agora.", NamedTextColor.RED));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "iniciar", "start" -> {
                if (bloodMoonManager.startEvent(null)) {
                    sender.sendMessage(Component.text("🩸 Gerando os 2 Altares da Lua de Sangue...", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar a Lua de Sangue agora.", NamedTextColor.RED));
                }
            }
            case "aqui", "here" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /luadesangue aqui.", NamedTextColor.RED));
                    return true;
                }
                Location altar1 = bloodMoonManager.computeLocationInFrontOf(player);
                if (altar1 == null) {
                    player.sendMessage(Component.text("A Lua de Sangue so pode ser iniciada no Overworld.", NamedTextColor.RED));
                    return true;
                }
                if (bloodMoonManager.startEvent(altar1)) {
                    player.sendMessage(Component.text("🩸 Altar #1 na sua frente e Altar #2 sendo gerado em outra zona neutra!", NamedTextColor.GREEN));
                } else {
                    player.sendMessage(Component.text("Nao foi possivel iniciar a Lua de Sangue agora.", NamedTextColor.RED));
                }
            }
            case "status" -> sender.sendMessage(Component.text("🩸 " + bloodMoonManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop" -> {
                if (!bloodMoonManager.isActive() && !bloodMoonManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhuma Lua de Sangue esta ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                bloodMoonManager.stopEvent(true);
                sender.sendMessage(Component.text("🩸 Lua de Sangue encerrada e altares restaurados.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /luadesangue [iniciar|aqui|status|parar]", NamedTextColor.YELLOW));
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
