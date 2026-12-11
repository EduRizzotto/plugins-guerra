package com.eduardo.teams.boatrace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
 * Comando /barcos [entrar|sair|barco|iniciar|aqui|largar|status|parar].
 */
public class BoatRaceCommand implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_SUBS = List.of("entrar", "sair", "barco", "status");
    private static final List<String> ADMIN_SUBS = List.of("entrar", "sair", "barco", "iniciar", "aqui", "largar", "status", "parar");

    private final BoatRaceManager raceManager;

    public BoatRaceCommand(BoatRaceManager raceManager) {
        this.raceManager = raceManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        boolean isAdmin = sender.isOp() || sender.hasPermission("teams.admin");

        if (args.length == 0) {
            if (raceManager.isActive() && sender instanceof Player player) {
                raceManager.joinRace(player);
                return true;
            }
            if (isAdmin) {
                if (raceManager.startEvent(null)) {
                    sender.sendMessage(Component.text("⛵ Construindo a Mega Pista de Gelo Azul (PvP OFF)...", NamedTextColor.AQUA));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar a Corrida de Barcos agora.", NamedTextColor.RED));
                }
            } else {
                sender.sendMessage(Component.text("Nenhuma Corrida de Barcos ativa no momento. Quando começar, use /barcos entrar!", NamedTextColor.YELLOW));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "entrar", "join" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem entrar na corrida.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.isActive()) {
                    p.sendMessage(Component.text("Nenhuma Corrida de Barcos ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                raceManager.joinRace(p);
            }
            case "sair", "leave" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem sair da corrida.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.leaveRace(p)) {
                    p.sendMessage(Component.text("Voce nao esta na Corrida de Barcos.", NamedTextColor.YELLOW));
                }
            }
            case "barco", "boat" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem invocar um barco.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.isParticipant(p.getUniqueId())) {
                    p.sendMessage(Component.text("Entre na corrida primeiro usando /barcos entrar!", NamedTextColor.RED));
                    return true;
                }
                raceManager.summonReplacementBoat(p);
            }
            case "status" -> sender.sendMessage(Component.text("⛵ " + raceManager.getStatusSummary(), NamedTextColor.AQUA));
            case "iniciar", "start" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem iniciar.", NamedTextColor.RED));
                    return true;
                }
                if (raceManager.startEvent(null)) {
                    sender.sendMessage(Component.text("⛵ Construindo a Mega Pista de Gelo Azul (PvP OFF)...", NamedTextColor.AQUA));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar agora.", NamedTextColor.RED));
                }
            }
            case "aqui", "here" -> {
                if (!isAdmin || !(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas administradores jogadores podem usar /barcos aqui.", NamedTextColor.RED));
                    return true;
                }
                if (raceManager.startEvent(p.getLocation())) {
                    p.sendMessage(Component.text("⛵ Construindo a Mega Pista de Gelo Azul acima da sua posição!", NamedTextColor.AQUA));
                } else {
                    p.sendMessage(Component.text("A Corrida so pode ser iniciada no Overworld.", NamedTextColor.RED));
                }
            }
            case "largar", "go" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem forcar a largada.", NamedTextColor.RED));
                    return true;
                }
                if (raceManager.forceStartRaceNow()) {
                    sender.sendMessage(Component.text("🏁 Barreira da pista aberta imediatamente!", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("A corrida nao esta na fase de preparacao.", NamedTextColor.YELLOW));
                }
            }
            case "parar", "stop" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem encerrar.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.isActive() && !raceManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhuma Corrida de Barcos ativa.", NamedTextColor.YELLOW));
                    return true;
                }
                raceManager.stopEvent(true);
                sender.sendMessage(Component.text("⛵ Corrida encerrada e pista removida.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text(
                    isAdmin ? "Uso: /barcos [entrar|sair|barco|iniciar|aqui|largar|status|parar]" : "Uso: /barcos [entrar|sair|barco|status]",
                    NamedTextColor.YELLOW));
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
        if (args.length == 1) {
            boolean isAdmin = sender.isOp() || sender.hasPermission("teams.admin");
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return (isAdmin ? ADMIN_SUBS : PLAYER_SUBS).stream().filter(s -> s.startsWith(prefix)).toList();
        }
        return List.of();
    }
}
