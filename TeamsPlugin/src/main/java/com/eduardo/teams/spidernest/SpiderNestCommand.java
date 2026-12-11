package com.eduardo.teams.spidernest;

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
 * Comando /aranha [iniciar|aqui|status|parar] (exclusivo para OP / teams.admin).
 */
public class SpiderNestCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "status", "parar");

    private final SpiderNestManager nestManager;

    public SpiderNestCommand(SpiderNestManager nestManager) {
        this.nestManager = nestManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /aranha.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("iniciar") || args[0].equalsIgnoreCase("start")) {
            if (nestManager.startEvent(null)) {
                sender.sendMessage(Component.text("🕷 Construindo o Ninho da Aranha Rainha em zona neutra...", NamedTextColor.LIGHT_PURPLE));
            } else {
                sender.sendMessage(Component.text("Nao foi possivel iniciar o Ninho da Aranha agora.", NamedTextColor.RED));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "aqui", "here" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /aranha aqui.", NamedTextColor.RED));
                    return true;
                }
                Location loc = nestManager.computeLocationInFrontOf(p);
                if (loc == null || !nestManager.startEvent(loc)) {
                    p.sendMessage(Component.text("O Ninho da Aranha so pode ser iniciado no Overworld.", NamedTextColor.RED));
                } else {
                    p.sendMessage(Component.text("🕷 Construindo o Ninho da Aranha Rainha na sua frente!", NamedTextColor.LIGHT_PURPLE));
                }
            }
            case "status" -> sender.sendMessage(Component.text("🕷 " + nestManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop" -> {
                if (!nestManager.isActive() && !nestManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhum Ninho da Aranha Rainha ativo.", NamedTextColor.YELLOW));
                    return true;
                }
                nestManager.stopEvent(true);
                sender.sendMessage(Component.text("🕷 Ninho da Aranha Rainha encerrado e terreno restaurado.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /aranha [iniciar|aqui|status|parar]", NamedTextColor.YELLOW));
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
