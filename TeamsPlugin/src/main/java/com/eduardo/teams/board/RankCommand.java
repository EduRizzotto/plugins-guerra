package com.eduardo.teams.board;

import com.eduardo.teams.board.WallBoardManager.ClanRankingEntry;
import com.eduardo.teams.board.WallBoardManager.PlayerRankingEntry;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Comando /rank <jogadores|times> para exibir no chat do jogador o ranking de clas/times ou de jogadores PvP.
 */
public class RankCommand implements CommandExecutor, TabCompleter {

    private static final int MAX_DISPLAY_ENTRIES = 10;
    private static final String DIVIDER = "══════════════════════════════";
    private static final List<String> SUBCOMMANDS = List.of("times", "jogadores");

    private final WallBoardManager wallBoardManager;
    private final TeamManager teamManager;

    public RankCommand(WallBoardManager wallBoardManager, TeamManager teamManager) {
        this.wallBoardManager = wallBoardManager;
        this.teamManager = teamManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "times", "time", "clas", "clãs", "clans", "cla", "clã", "clan", "equipes", "equipe" -> showTeamsRank(sender);
            case "jogadores", "jogador", "players", "player", "pvp", "kills" -> showPlayersRank(sender);
            default -> sendUsage(sender);
        }
        return true;
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(Component.text("Uso correto: ", NamedTextColor.YELLOW)
                .append(Component.text("/rank times", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" ou ", NamedTextColor.YELLOW))
                .append(Component.text("/rank jogadores", NamedTextColor.AQUA, TextDecoration.BOLD)));
    }

    private void showTeamsRank(CommandSender sender) {
        List<ClanRankingEntry> clans = wallBoardManager.collectClanRankings();

        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text(DIVIDER, NamedTextColor.GOLD, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" 🏆 RANKING DE TIMES / CLÃS", NamedTextColor.YELLOW, TextDecoration.BOLD));
        sender.sendMessage(Component.text(DIVIDER, NamedTextColor.GOLD, TextDecoration.BOLD));

        if (clans.isEmpty()) {
            sender.sendMessage(Component.text("  Nenhum time criado no servidor ainda.", NamedTextColor.GRAY));
            sender.sendMessage(Component.text(DIVIDER, NamedTextColor.GOLD, TextDecoration.BOLD));
            return;
        }

        int limit = Math.min(MAX_DISPLAY_ENTRIES, clans.size());
        for (int i = 0; i < limit; i++) {
            sender.sendMessage(formatClanLine(i + 1, clans.get(i)));
        }

        if (sender instanceof Player player) {
            Team ownTeam = teamManager.getPlayerTeam(player.getUniqueId());
            if (ownTeam != null) {
                for (int i = limit; i < clans.size(); i++) {
                    if (clans.get(i).team().getName().equalsIgnoreCase(ownTeam.getName())) {
                        sender.sendMessage(Component.text("  ...", NamedTextColor.DARK_GRAY));
                        sender.sendMessage(formatClanLine(i + 1, clans.get(i)));
                        break;
                    }
                }
            }
        }

        sender.sendMessage(Component.text(DIVIDER, NamedTextColor.GOLD, TextDecoration.BOLD));
    }

    private void showPlayersRank(CommandSender sender) {
        List<PlayerRankingEntry> players = wallBoardManager.collectPlayerRankings();

        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text(DIVIDER, NamedTextColor.AQUA, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" ⚔ RANKING DE JOGADORES PvP", NamedTextColor.YELLOW, TextDecoration.BOLD));
        sender.sendMessage(Component.text(DIVIDER, NamedTextColor.AQUA, TextDecoration.BOLD));

        if (players.isEmpty()) {
            sender.sendMessage(Component.text("  Nenhum abate PvP registrado ainda.", NamedTextColor.GRAY));
            sender.sendMessage(Component.text(DIVIDER, NamedTextColor.AQUA, TextDecoration.BOLD));
            return;
        }

        int limit = Math.min(MAX_DISPLAY_ENTRIES, players.size());
        for (int i = 0; i < limit; i++) {
            sender.sendMessage(formatPlayerLine(i + 1, players.get(i)));
        }

        if (sender instanceof Player player) {
            for (int i = limit; i < players.size(); i++) {
                if (players.get(i).uuid().equals(player.getUniqueId())) {
                    sender.sendMessage(Component.text("  ...", NamedTextColor.DARK_GRAY));
                    sender.sendMessage(formatPlayerLine(i + 1, players.get(i)));
                    break;
                }
            }
        }

        sender.sendMessage(Component.text(DIVIDER, NamedTextColor.AQUA, TextDecoration.BOLD));
    }

    private Component formatClanLine(int pos, ClanRankingEntry entry) {
        Component prefix = formatPositionPrefix(pos);
        String kdrStr = String.format(Locale.US, "%.2f", entry.kdr());
        return Component.text(" ")
                .append(prefix)
                .append(entry.team().getFormattedTag())
                .append(Component.text(" " + entry.team().getName(), NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" — ", NamedTextColor.DARK_GRAY))
                .append(Component.text(entry.points() + " pts", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text(entry.kills() + "K/", NamedTextColor.GREEN))
                .append(Component.text(entry.deaths() + "D", NamedTextColor.RED))
                .append(Component.text(" (KDR " + kdrStr + ")", NamedTextColor.GRAY));
    }

    private Component formatPlayerLine(int pos, PlayerRankingEntry entry) {
        Component prefix = formatPositionPrefix(pos);
        String kdrStr = String.format(Locale.US, "%.2f", entry.kdr());
        Component teamPart = entry.team() != null
                ? entry.team().getFormattedTag().append(Component.text(" "))
                : Component.empty();
        return Component.text(" ")
                .append(prefix)
                .append(teamPart)
                .append(Component.text(entry.name(), NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" — ", NamedTextColor.DARK_GRAY))
                .append(Component.text(entry.kills() + " kills", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text(" / ", NamedTextColor.DARK_GRAY))
                .append(Component.text(entry.deaths() + " mortes", NamedTextColor.RED))
                .append(Component.text(" (KDR " + kdrStr + ")", NamedTextColor.GRAY));
    }

    private Component formatPositionPrefix(int pos) {
        return switch (pos) {
            case 1 -> Component.text("🥇 #1 ", NamedTextColor.GOLD, TextDecoration.BOLD);
            case 2 -> Component.text("🥈 #2 ", NamedTextColor.GRAY, TextDecoration.BOLD);
            case 3 -> Component.text("🥉 #3 ", NamedTextColor.DARK_RED, TextDecoration.BOLD);
            default -> Component.text("#" + pos + " ", NamedTextColor.YELLOW);
        };
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }
        return Collections.emptyList();
    }
}
