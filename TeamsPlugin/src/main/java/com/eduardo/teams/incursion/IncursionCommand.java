package com.eduardo.teams.incursion;

import com.eduardo.teams.incursion.IncursionManager.IncursionType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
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
 * Comando /incursao (restrito a ADM/OP):
 * - /incursao [iniciar] [multiverso|end] -> Inicia Incursao em local seguro aleatorio
 * - /incursao aqui [multiverso|end]      -> Inicia centralizada na posicao do ADM
 * - /incursao end [aqui]                 -> Inicia Incursao da Ilha do End Invertida + Dragao
 * - /incursao multiverso [aqui]          -> Inicia Incursao do Planeta Invertido + 3 Pilares + Nucleo
 * - /incursao tp                         -> Teleporta o ADM direto para a Arena no ceu
 * - /incursao status                     -> Mostra progresso, tipo e tempo restante
 * - /incursao parar                      -> Encerra e dissolve a estrutura no ceu
 */
public class IncursionCommand implements CommandExecutor, TabCompleter {

    private final IncursionManager incursionManager;

    public IncursionCommand(IncursionManager incursionManager) {
        this.incursionManager = incursionManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("🌌 Apenas administradores podem usar o comando /incursao!", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            if (incursionManager.isActive()) {
                sendStatus(sender);
            } else {
                incursionManager.startEvent(null, sender);
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "iniciar", "start", "agora" -> {
                IncursionType type = args.length >= 2 ? parseType(args[1]) : null;
                if (type != null) {
                    incursionManager.startEvent(type, null, sender);
                } else {
                    incursionManager.startEvent(null, sender);
                }
            }
            case "aqui", "here" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Use /incursao iniciar no console.", NamedTextColor.RED));
                    return true;
                }
                IncursionType type = args.length >= 2 ? parseType(args[1]) : null;
                if (type != null) {
                    incursionManager.startEvent(type, p.getLocation(), sender);
                } else {
                    incursionManager.startEvent(p.getLocation(), sender);
                }
            }
            case "end", "dragao", "dragon" -> {
                boolean here = args.length >= 2 && (args[1].equalsIgnoreCase("aqui") || args[1].equalsIgnoreCase("here"));
                if (here && sender instanceof Player p) {
                    incursionManager.startEvent(IncursionType.END, p.getLocation(), sender);
                } else {
                    incursionManager.startEvent(IncursionType.END, null, sender);
                }
            }
            case "multiverso", "terra", "planeta" -> {
                boolean here = args.length >= 2 && (args[1].equalsIgnoreCase("aqui") || args[1].equalsIgnoreCase("here"));
                if (here && sender instanceof Player p) {
                    incursionManager.startEvent(IncursionType.MULTIVERSO, p.getLocation(), sender);
                } else {
                    incursionManager.startEvent(IncursionType.MULTIVERSO, null, sender);
                }
            }
            case "tp", "arena" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /incursao tp.", NamedTextColor.RED));
                    return true;
                }
                if (!incursionManager.isActive() || incursionManager.getArenaCenter() == null) {
                    sender.sendMessage(Component.text("🌌 Nenhuma Incursão ativa no momento.", NamedTextColor.RED));
                    return true;
                }
                Location dest = incursionManager.getArenaCenter().clone().add(0, 1.5, 14);
                p.teleport(dest);
                p.sendMessage(Component.text("🌌 Teleportado para a Arena da Incursão!", NamedTextColor.LIGHT_PURPLE));
            }
            case "status", "info" -> sendStatus(sender);
            case "musica", "music" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem testar a música da Incursão.", NamedTextColor.RED));
                    return true;
                }
                String result = incursionManager.testEndMusic(p);
                p.sendMessage(Component.text(result, NamedTextColor.LIGHT_PURPLE));
            }
            case "parar", "stop", "cancelar" -> {
                if (!incursionManager.isActive()) {
                    sender.sendMessage(Component.text("🌌 Nenhuma Incursão ativa no momento.", NamedTextColor.RED));
                    return true;
                }
                incursionManager.stopEvent(true);
            }
            default -> sender.sendMessage(Component.text("🌌 Uso: /incursao [end|multiverso|aqui|iniciar|tp|musica|status|parar]", NamedTextColor.LIGHT_PURPLE));
        }
        return true;
    }

    private IncursionType parseType(String raw) {
        if (raw == null) return null;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "end", "dragao", "dragon" -> IncursionType.END;
            case "multiverso", "terra", "planeta" -> IncursionType.MULTIVERSO;
            default -> null;
        };
    }

    private void sendStatus(CommandSender sender) {
        if (!incursionManager.isActive()) {
            if (incursionManager.isCleaningUp()) {
                sender.sendMessage(Component.text("🌌 A Incursão anterior ainda está se dissolvendo no céu...", NamedTextColor.YELLOW));
            } else {
                sender.sendMessage(Component.text("🌌 Nenhuma Incursão ativa. Use /incursao end aqui ou /incursao multiverso aqui.", NamedTextColor.YELLOW));
            }
            return;
        }
        int rem = incursionManager.getRemainingSeconds();
        Location portal = incursionManager.getGroundPortalCenter();
        String typeLabel = incursionManager.getCurrentType() == IncursionType.END
                ? "Ilha do End Invertida + Dragão"
                : "Planeta Invertido (Multiverso)";
        sender.sendMessage(Component.text("=== 🌌 Status da Incursão ===", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" • Tipo: ", NamedTextColor.GRAY)
                .append(Component.text(typeLabel, NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Estrutura (500 blocos): ", NamedTextColor.GRAY)
                .append(Component.text(incursionManager.getBuildPercent() + "% materializada", NamedTextColor.GREEN, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Tempo restante: ", NamedTextColor.GRAY)
                .append(Component.text(String.format("%02d:%02d", rem / 60, rem % 60), NamedTextColor.YELLOW, TextDecoration.BOLD)));
        if (portal != null) {
            sender.sendMessage(Component.text(" • Portal no chão: ", NamedTextColor.GRAY)
                    .append(Component.text("X: " + portal.getBlockX() + ", Y: " + portal.getBlockY() + ", Z: " + portal.getBlockZ(), NamedTextColor.AQUA)));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> opts = List.of("end", "multiverso", "aqui", "iniciar", "tp", "musica", "status", "parar");
            List<String> matches = new ArrayList<>();
            for (String o : opts) {
                if (o.startsWith(prefix)) matches.add(o);
            }
            return matches;
        }
        if (args.length == 2) {
            String first = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> opts;
            if (first.equals("end") || first.equals("dragao") || first.equals("multiverso") || first.equals("planeta")) {
                opts = List.of("aqui");
            } else if (first.equals("aqui") || first.equals("iniciar")) {
                opts = List.of("end", "multiverso");
            } else {
                return Collections.emptyList();
            }
            List<String> matches = new ArrayList<>();
            for (String o : opts) {
                if (o.startsWith(prefix)) matches.add(o);
            }
            return matches;
        }
        return Collections.emptyList();
    }
}
