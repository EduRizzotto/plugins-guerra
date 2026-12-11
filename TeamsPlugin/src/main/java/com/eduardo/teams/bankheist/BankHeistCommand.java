package com.eduardo.teams.bankheist;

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
 * Comando /banco [iniciar|aqui|status|parar] (exclusivo para OP / teams.admin).
 */
public class BankHeistCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("iniciar", "aqui", "status", "parar");

    private final BankHeistManager bankManager;

    public BankHeistCommand(BankHeistManager bankManager) {
        this.bankManager = bankManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /banco.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("iniciar") || args[0].equalsIgnoreCase("start")) {
            if (bankManager.startEvent(null)) {
                sender.sendMessage(Component.text("🏦 Construindo o Banco Central em uma zona neutra...", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("Nao foi possivel iniciar o Roubo ao Banco agora.", NamedTextColor.RED));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "aqui", "here" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /banco aqui.", NamedTextColor.RED));
                    return true;
                }
                Location loc = bankManager.computeLocationInFrontOf(p);
                if (loc == null || !bankManager.startEvent(loc)) {
                    p.sendMessage(Component.text("O evento Roubo ao Banco so pode ser iniciado no Overworld.", NamedTextColor.RED));
                } else {
                    p.sendMessage(Component.text("🏦 Construindo o Banco Central na sua frente!", NamedTextColor.GREEN));
                }
            }
            case "status" -> sender.sendMessage(Component.text("🏦 " + bankManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "parar", "stop" -> {
                if (!bankManager.isActive() && !bankManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhum evento Roubo ao Banco ativo.", NamedTextColor.YELLOW));
                    return true;
                }
                bankManager.stopEvent(true);
                sender.sendMessage(Component.text("🏦 Banco Central encerrado e terreno restaurado.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Uso: /banco [iniciar|aqui|status|parar]", NamedTextColor.YELLOW));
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
