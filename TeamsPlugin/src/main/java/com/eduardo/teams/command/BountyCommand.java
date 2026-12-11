package com.eduardo.teams.command;

import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Comando /recompensas (aliases: /bounty, /recompensa, /streak, /streaks)
 * Lista todos os jogadores em Kill Streak (>= 3) e a recompensa em pontos pela cabeca de cada um.
 */
public class BountyCommand implements CommandExecutor, TabCompleter {

    private final TeamManager teamManager;

    public BountyCommand(TeamManager teamManager) {
        this.teamManager = teamManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        Map<UUID, Integer> activeStreaks = teamManager.getActiveBountyStreaks();

        sender.sendMessage(Component.text("===================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" 💀 CABEÇAS A PRÊMIO (KILL STREAKS)", NamedTextColor.RED, TextDecoration.BOLD));
        sender.sendMessage(Component.text("===================================", NamedTextColor.GOLD, TextDecoration.BOLD));

        if (activeStreaks.isEmpty()) {
            sender.sendMessage(Component.text(" Nenhum jogador está com recompensa ativa (3+ kills seguidas).", NamedTextColor.GRAY));
        } else {
            List<Map.Entry<UUID, Integer>> sorted = activeStreaks.entrySet().stream()
                    .sorted(Map.Entry.<UUID, Integer>comparingByValue(Comparator.reverseOrder()))
                    .toList();

            int pos = 1;
            for (Map.Entry<UUID, Integer> entry : sorted) {
                UUID uid = entry.getKey();
                int streak = entry.getValue();
                int bounty = teamManager.getBountyPointsForStreak(streak);
                String title = teamManager.getStreakTitle(streak);

                Player online = Bukkit.getPlayer(uid);
                OfflinePlayer offline = online != null ? online : Bukkit.getOfflinePlayer(uid);
                String name = offline.getName() != null ? offline.getName() : uid.toString().substring(0, 8);
                Team team = teamManager.getPlayerTeam(uid);

                Component statusDot = (online != null && online.isOnline())
                        ? Component.text("● ", NamedTextColor.GREEN)
                        : Component.text("● ", NamedTextColor.DARK_GRAY);
                Component tagComp = team != null
                        ? team.getFormattedTag().append(Component.text(" "))
                        : Component.empty();

                sender.sendMessage(Component.text(" #" + pos + " ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                        .append(statusDot)
                        .append(tagComp)
                        .append(Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD))
                        .append(Component.text(" — ", NamedTextColor.DARK_GRAY))
                        .append(Component.text(streak + " kills ", NamedTextColor.RED, TextDecoration.BOLD))
                        .append(Component.text("(" + title + ") ", NamedTextColor.GOLD))
                        .append(Component.text("[+" + bounty + " pts]", NamedTextColor.AQUA, TextDecoration.BOLD)));
                pos++;
            }
        }

        if (sender instanceof Player player) {
            int myStreak = teamManager.getKillStreak(player.getUniqueId());
            int myBounty = teamManager.getBountyPointsForStreak(myStreak);
            Component footer = Component.text(" Seu Kill Streak atual: ", NamedTextColor.GRAY)
                    .append(Component.text(myStreak + " kill(s)", NamedTextColor.YELLOW, TextDecoration.BOLD));
            if (myBounty > 0) {
                footer = footer.append(Component.text(" — Sua cabeça vale +" + myBounty + " pts!", NamedTextColor.RED, TextDecoration.BOLD));
            }
            sender.sendMessage(footer);
        }

        sender.sendMessage(Component.text(" Patamares: 3k (+10) | 5k (+20) | 8k (+35) | 10k+ (+50)", NamedTextColor.DARK_GRAY));
        sender.sendMessage(Component.text("===================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        return List.of();
    }
}
