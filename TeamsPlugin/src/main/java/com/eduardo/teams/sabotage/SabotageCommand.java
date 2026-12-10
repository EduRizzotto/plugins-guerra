package com.eduardo.teams.sabotage;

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
 * Comando /sabotagem [iniciar|aqui|status|parar] (exclusivo para OP / teams.admin).
 */
public class SabotageCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "status", "parar");

    private final SabotageManager sabotageManager;

    public SabotageCommand(SabotageManager sabotageManager) {
        this.sabotageManager = sabotageManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /sabotagem.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            if (sabotageManager.startEvent(null)) {
                sender.sendMessage(Component.text("💣 Gerando zonas neutras da Bomba e do Altar de Sabotagem...", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("Nao foi possivel iniciar a Sabotagem (ja esta iniciando ou sem Overworld).", NamedTextColor.RED));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "iniciar", "start" -> {
                if (sabotageManager.startEvent(null)) {
                    sender.sendMessage(Component.text("💣 Gerando zonas neutras da Bomba e do Altar de Sabotagem...", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar a Sabotagem (ja esta iniciando ou sem Overworld).", NamedTextColor.RED));
                }
            }
            case "aqui", "here" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /sabotagem aqui.", NamedTextColor.RED));
                    return true;
                }
                Location bombLoc = sabotageManager.computeLocationInFrontOf(player);
                if (bombLoc == null) {
                    player.sendMessage(Component.text("O evento Sabotagem so pode ser iniciado no Overworld.", NamedTextColor.RED));
                    return true;
                }
                if (sabotageManager.startEvent(bombLoc)) {
                    player.sendMessage(Component.text("💣 Bomba spawnada na sua frente e Altar sendo gerado em zona neutra aleatória!", NamedTextColor.GREEN));
                } else {
                    player.sendMessage(Component.text("Nao foi possivel iniciar a Sabotagem agora.", NamedTextColor.RED));
                }
            }
            case "status" -> sender.sendMessage(Component.text("💣 " + sabotageManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop" -> {
                if (!sabotageManager.isActive() && !sabotageManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhum evento Sabotagem esta ativo no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                sabotageManager.stopEvent(true);
                sender.sendMessage(Component.text("💣 Evento Sabotagem encerrado e blocos restaurados.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /sabotagem [iniciar|aqui|status|parar]", NamedTextColor.YELLOW));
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
