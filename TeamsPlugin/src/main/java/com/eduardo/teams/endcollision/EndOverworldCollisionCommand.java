package com.eduardo.teams.endcollision;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Comando /colisaoend (restrito a ADM/OP):
 * - /colisaoend on     -> Ativa a colisao global do The End com o Overworld (ilhas de End Stone, Chorus e End Cities em ruinas!)
 * - /colisaoend off    -> Pausa a corrupcao de novos chunks
 * - /colisaoend status -> Mostra quantos chunks e End Cities destruidas ja surgiram
 * - /colisaoend cidade -> Gera manualmente uma End City em ruinas + Barco do End com Shulkers e Elytra na frente do ADM
 */
public class EndOverworldCollisionCommand implements CommandExecutor, TabCompleter {

    private final EndOverworldCollisionManager manager;

    public EndOverworldCollisionCommand(EndOverworldCollisionManager manager) {
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("🌌 Apenas administradores podem usar o comando /colisaoend!", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            sendStatus(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "on", "ativar", "iniciar", "start" -> manager.enableCollision(sender);
            case "off", "desativar", "parar", "stop" -> manager.disableCollision(sender);
            case "status", "info" -> sendStatus(sender);
            case "cidade", "endcity", "city" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /colisaoend cidade.", NamedTextColor.RED));
                    return true;
                }
                if (manager.spawnRuinedCityNearPlayer(p)) {
                    p.sendMessage(Component.text("🏰 End City em ruínas + Barco do End (com Shulkers e Elytra) gerada à sua frente!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
                } else {
                    p.sendMessage(Component.text("🌌 Não foi possível gerar aqui (verifique se está no Overworld e longe de bases/safezones).", NamedTextColor.RED));
                }
            }
            default -> sender.sendMessage(Component.text("🌌 Uso: /colisaoend <on|off|status|cidade>", NamedTextColor.LIGHT_PURPLE));
        }
        return true;
    }

    private void sendStatus(CommandSender sender) {
        sender.sendMessage(Component.text("=== 🌌 Colisão Global: The End + Overworld ===", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" • Estado: ", NamedTextColor.GRAY)
                .append(manager.isEnabled()
                        ? Component.text("ATIVA", NamedTextColor.GREEN, TextDecoration.BOLD)
                        : Component.text("DESATIVADA", NamedTextColor.RED, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Chunks fundidos: ", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(manager.getTotalChunksCorrupted()), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" (na fila: " + manager.getPendingQueueSize() + ")", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • End Cities em ruínas (+ Barcos/Elytras) geradas: ", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(manager.getTotalCitiesSpawned()), NamedTextColor.AQUA, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Comandos: ", NamedTextColor.GRAY)
                .append(Component.text("/colisaoend on | off | cidade", NamedTextColor.LIGHT_PURPLE)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> opts = List.of("on", "off", "status", "cidade");
            List<String> matches = new ArrayList<>();
            for (String o : opts) {
                if (o.startsWith(prefix)) matches.add(o);
            }
            return matches;
        }
        return Collections.emptyList();
    }
}
