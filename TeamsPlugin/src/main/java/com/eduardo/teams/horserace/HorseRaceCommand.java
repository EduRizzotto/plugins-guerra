package com.eduardo.teams.horserace;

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
 * Comando /corrida:
 * - Jogadores com time: /corrida entrar | sair | cavalo
 * - Admins (OP / teams.admin): /corrida iniciar | aqui | largar | status | parar
 */
public class HorseRaceCommand implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_SUBS = List.of("entrar", "sair", "cavalo", "status");
    private static final List<String> ADMIN_SUBS = List.of("entrar", "sair", "cavalo", "iniciar", "aqui", "largar", "status", "parar");

    private final HorseRaceManager raceManager;

    public HorseRaceCommand(HorseRaceManager raceManager) {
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
                    sender.sendMessage(Component.text("🐴 Gerando largada e chegada da Corrida de Cavalos (KeepInventory ON)...", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar a Corrida de Cavalos agora.", NamedTextColor.RED));
                }
            } else {
                sender.sendMessage(Component.text("Nenhuma Corrida de Cavalos ativa no momento. Quando começar, use /corrida entrar!", NamedTextColor.YELLOW));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "entrar", "join" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem entrar na corrida.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.isActive()) {
                    player.sendMessage(Component.text("Nenhuma Corrida de Cavalos esta ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                raceManager.joinRace(player);
            }
            case "sair", "leave" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /corrida sair.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.leaveRace(player)) {
                    player.sendMessage(Component.text("Voce nao esta participando de nenhuma Corrida de Cavalos.", NamedTextColor.YELLOW));
                }
            }
            case "cavalo", "horse" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem invocar um cavalo.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.isParticipant(player.getUniqueId())) {
                    player.sendMessage(Component.text("Voce precisa entrar na corrida primeiro (/corrida entrar)!", NamedTextColor.RED));
                    return true;
                }
                raceManager.summonReplacementHorse(player);
            }
            case "status" -> sender.sendMessage(Component.text("🐴 " + raceManager.getStatusSummary(), NamedTextColor.YELLOW));
            case "iniciar", "start" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem iniciar a Corrida.", NamedTextColor.RED));
                    return true;
                }
                if (raceManager.startEvent(null)) {
                    sender.sendMessage(Component.text("🐴 Gerando largada e chegada da Corrida de Cavalos (KeepInventory ON)...", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Nao foi possivel iniciar a Corrida de Cavalos agora.", NamedTextColor.RED));
                }
            }
            case "aqui", "here" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem usar /corrida aqui.", NamedTextColor.RED));
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /corrida aqui.", NamedTextColor.RED));
                    return true;
                }
                if (raceManager.startEvent(player.getLocation())) {
                    player.sendMessage(Component.text("🐴 Largada marcada aqui! Gerando Linha de Chegada (~1000 blocos) com KeepInventory ON...", NamedTextColor.GREEN));
                } else {
                    player.sendMessage(Component.text("A Corrida so pode ser iniciada no Overworld.", NamedTextColor.RED));
                }
            }
            case "largar", "go" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem forcar a largada.", NamedTextColor.RED));
                    return true;
                }
                if (raceManager.forceStartRaceNow()) {
                    sender.sendMessage(Component.text("🏁 Largada da Corrida iniciada imediatamente!", NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("A Corrida nao esta na fase de preparacao.", NamedTextColor.YELLOW));
                }
            }
            case "parar", "stop" -> {
                if (!isAdmin) {
                    sender.sendMessage(Component.text("Apenas administradores (OP) podem parar a Corrida.", NamedTextColor.RED));
                    return true;
                }
                if (!raceManager.isActive() && !raceManager.isStartingAsync()) {
                    sender.sendMessage(Component.text("Nenhuma Corrida de Cavalos esta ativa no momento.", NamedTextColor.YELLOW));
                    return true;
                }
                raceManager.stopEvent(true);
                sender.sendMessage(Component.text("🐴 Corrida encerrada, cavalos removidos e KeepInventory restaurado.", NamedTextColor.GREEN));
            }
            default -> {
                String usage = isAdmin
                        ? "Uso: /corrida [entrar|sair|cavalo|iniciar|aqui|largar|status|parar]"
                        : "Uso: /corrida [entrar|sair|cavalo|status]";
                sender.sendMessage(Component.text(usage, NamedTextColor.YELLOW));
            }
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
            List<String> pool = isAdmin ? ADMIN_SUBS : PLAYER_SUBS;
            return pool.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        return List.of();
    }
}
