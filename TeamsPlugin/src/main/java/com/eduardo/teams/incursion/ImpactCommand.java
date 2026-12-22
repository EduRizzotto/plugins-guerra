package com.eduardo.teams.incursion;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Comando /impacto (restrito a ADM/OP):
 * - /impacto        -> Fique no chao abaixo de uma Ilha do End flutuante para derruba-la e fundi-la com o chao + destrocos!
 * - /impacto status -> Mostra o progresso atual do impacto.
 */
public class ImpactCommand implements CommandExecutor, TabCompleter {

    private final IncursionManager incursionManager;

    public ImpactCommand(IncursionManager incursionManager) {
        this.incursionManager = incursionManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("☄ Apenas administradores podem usar o comando /impacto!", NamedTextColor.RED));
            return true;
        }

        if (args.length >= 1 && (args[0].equalsIgnoreCase("status") || args[0].equalsIgnoreCase("info"))) {
            if (incursionManager.isImpacting()) {
                sender.sendMessage(Component.text("☄ Impacto da Ilha do End em andamento: ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.text(incursionManager.getImpactPercent() + "% concluído", NamedTextColor.YELLOW, TextDecoration.BOLD)));
            } else {
                sender.sendMessage(Component.text("☄ Nenhum impacto em andamento. Fique no chão abaixo da Ilha do End e use /impacto.", NamedTextColor.GRAY));
            }
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("☄ Apenas jogadores (posicionados abaixo da ilha no Overworld) podem executar /impacto.", NamedTextColor.RED));
            return true;
        }

        incursionManager.startEndIslandImpact(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            if ("status".startsWith(prefix)) {
                return List.of("status");
            }
        }
        return Collections.emptyList();
    }
}
