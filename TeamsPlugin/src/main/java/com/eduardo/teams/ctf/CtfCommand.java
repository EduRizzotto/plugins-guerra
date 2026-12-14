package com.eduardo.teams.ctf;

import com.eduardo.teams.ctf.CtfManager.TeamFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Comando /capturetheflag (alias /ctf) — restrito a administradores (OP / teams.admin).
 * - /capturetheflag <time> [min]         -> Inicia o evento (padrao 60 min) defendendo a base do time escolhido
 * - /capturetheflag iniciar <time> [min] -> Alias para iniciar o evento
 * - /capturetheflag status               -> Mostra situacao da bandeira, distancia e tempo restante
 * - /capturetheflag finalizar            -> Finaliza o evento premiando +200 pts se a bandeira foi protegida
 * - /capturetheflag parar                -> Cancela o evento imediatamente sem premiar o bonus final
 */
public class CtfCommand implements CommandExecutor, TabCompleter {

    private final CtfManager ctfManager;

    public CtfCommand(CtfManager ctfManager) {
        this.ctfManager = ctfManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("🚩 Apenas administradores podem usar o comando /capturetheflag!", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            if (ctfManager.isActive()) {
                sendStatus(sender);
            } else {
                sendUsage(sender);
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "iniciar", "start", "agora" -> handleStartArgs(sender, args, 1);
            case "status", "info" -> sendStatus(sender);
            case "finalizar", "encerrar", "finish" -> {
                if (!ctfManager.isActive()) {
                    sender.sendMessage(Component.text("🚩 O evento Capture The Flag não está ativo no momento.", NamedTextColor.RED));
                    return true;
                }
                ctfManager.finishEventWithRewards();
            }
            case "parar", "cancelar", "stop" -> {
                if (!ctfManager.isActive()) {
                    sender.sendMessage(Component.text("🚩 O evento Capture The Flag não está ativo no momento.", NamedTextColor.RED));
                    return true;
                }
                ctfManager.stopEventCancelled();
            }
            case "ajuda", "help" -> sendUsage(sender);
            default -> handleStartArgs(sender, args, 0);
        }
        return true;
    }

    private void handleStartArgs(CommandSender sender, String[] args, int startIdx) {
        if (args.length <= startIdx) {
            sendUsage(sender);
            return;
        }

        int durationSeconds = CtfManager.DEFAULT_DURATION_SECONDS;
        int endIdx = args.length;

        // Se o ultimo argumento for um numero (minutos) e houver pelo menos 1 argumento antes dele para o nome do time
        if (endIdx - startIdx >= 2) {
            try {
                int minutes = Integer.parseInt(args[endIdx - 1]);
                if (minutes < 1 || minutes > 360) {
                    sender.sendMessage(Component.text("Informe uma duração entre 1 e 360 minutos.", NamedTextColor.RED));
                    return;
                }
                durationSeconds = minutes * 60;
                endIdx--;
            } catch (NumberFormatException ignored) {
                // Faz parte do nome do time
            }
        }

        StringBuilder sb = new StringBuilder();
        for (int i = startIdx; i < endIdx; i++) {
            if (i > startIdx) {
                sb.append(' ');
            }
            sb.append(args[i]);
        }
        String teamName = sb.toString().trim();
        if (teamName.length() >= 2 && ((teamName.startsWith("\"") && teamName.endsWith("\""))
                || (teamName.startsWith("'") && teamName.endsWith("'")))) {
            teamName = teamName.substring(1, teamName.length() - 1).trim();
        }

        ctfManager.startEvent(teamName, durationSeconds, sender);
    }

    private void sendStatus(CommandSender sender) {
        if (!ctfManager.isActive()) {
            sender.sendMessage(Component.text("🚩 O evento Capture The Flag não está ativo. Use /capturetheflag <nomedotime> para iniciar!", NamedTextColor.YELLOW));
            return;
        }
        int rem = ctfManager.getRemainingSeconds();
        int mins = rem / 60;
        int secs = rem % 60;
        int targetBlocks = (int) CtfManager.CAPTURE_ESCAPE_DISTANCE;
        sender.sendMessage(Component.text("=== 🚩 Status do Capture The Flag ===", NamedTextColor.GOLD, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" • Tempo restante: ", NamedTextColor.GRAY)
                .append(Component.text(String.format("%02d:%02d", mins, secs), NamedTextColor.YELLOW, TextDecoration.BOLD)));
        for (TeamFlag flag : ctfManager.getAllFlags()) {
            Location loc = flag.getFlagBlockLocation();
            Location dLoc = flag.getDroppedLocation();
            int dist = ctfManager.getFlagDistanceBlocks(flag);
            String state = switch (flag.getStatus()) {
                case AT_BASE -> "Na Base (0/" + targetBlocks + "m | X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ() + ")";
                case CARRIED -> flag.getTeamName().equalsIgnoreCase(flag.getCarrierTeamName())
                        ? "SENDO DEVOLVIDA por " + flag.getCarrierName() + " [" + flag.getCarrierTeamName() + "] (" + dist + "/" + targetBlocks + "m)"
                        : "ROUBADA por " + flag.getCarrierName() + " [" + flag.getCarrierTeamName() + "] (" + dist + "/" + targetBlocks + "m)";
                case DROPPED -> dLoc != null
                        ? "CAÍDA NO CHÃO (" + dist + "/" + targetBlocks + "m | X: " + dLoc.getBlockX() + ", Y: " + dLoc.getBlockY() + ", Z: " + dLoc.getBlockZ() + ")"
                        : "CAÍDA NO CHÃO (" + dist + "/" + targetBlocks + "m)";
                case CAPTURED -> "CAPTURADA por " + flag.getCapturedByTeamName() + " (" + flag.getCapturedByPlayerName() + ")";
            };
            NamedTextColor stateColor = switch (flag.getStatus()) {
                case AT_BASE -> NamedTextColor.GREEN;
                case CARRIED -> flag.getTeamName().equalsIgnoreCase(flag.getCarrierTeamName()) ? NamedTextColor.AQUA : NamedTextColor.RED;
                case DROPPED -> NamedTextColor.GOLD;
                case CAPTURED -> NamedTextColor.DARK_RED;
            };
            sender.sendMessage(Component.text(" • Defensor (" + flag.getTeamName() + "): ", NamedTextColor.WHITE, TextDecoration.BOLD)
                    .append(Component.text(state, stateColor)));
        }
        sender.sendMessage(Component.text(" • Comandos ADM: ", NamedTextColor.GRAY)
                .append(Component.text("/capturetheflag finalizar", NamedTextColor.GREEN))
                .append(Component.text(" (entrega +200 pts à defesa) | ", NamedTextColor.GRAY))
                .append(Component.text("/capturetheflag parar", NamedTextColor.RED))
                .append(Component.text(" (cancela)", NamedTextColor.GRAY)));
    }

    private void sendUsage(CommandSender sender) {
        List<String> validTeams = ctfManager.getTeamsWithBases();
        String available = validTeams.isEmpty() ? "(nenhum time tem base criada com /base criar)" : String.join(", ", validTeams);
        sender.sendMessage(Component.text("🚩 Comandos do Capture The Flag (ADM):", NamedTextColor.GOLD, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" • /capturetheflag <nomedotime> [min]", NamedTextColor.YELLOW)
                .append(Component.text(" — Inicia o CTF (1 hora) na base do time escolhido", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /capturetheflag status", NamedTextColor.YELLOW)
                .append(Component.text(" — Mostra o status, distância da bandeira e tempo restante", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /capturetheflag finalizar", NamedTextColor.YELLOW)
                .append(Component.text(" — Encerra o evento premiando +200 pts se a defesa segurou", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /capturetheflag parar", NamedTextColor.YELLOW)
                .append(Component.text(" — Cancela o evento e remove a bandeira sem bônus final", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • Times com base criada: ", NamedTextColor.GRAY)
                .append(Component.text(available, NamedTextColor.AQUA)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> opts = new ArrayList<>(ctfManager.getTeamsWithBases());
            opts.add("status");
            opts.add("finalizar");
            opts.add("parar");
            opts.add("iniciar");
            List<String> matches = new ArrayList<>();
            for (String opt : opts) {
                if (opt.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    matches.add(opt);
                }
            }
            return matches;
        }
        if (args.length == 2) {
            String first = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> matches = new ArrayList<>();
            if (first.equals("iniciar") || first.equals("start") || first.equals("agora")) {
                for (String team : ctfManager.getTeamsWithBases()) {
                    if (team.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        matches.add(team);
                    }
                }
            } else if (!first.equals("status") && !first.equals("info")
                    && !first.equals("finalizar") && !first.equals("encerrar") && !first.equals("finish")
                    && !first.equals("parar") && !first.equals("cancelar") && !first.equals("stop")) {
                for (String dur : List.of("60", "45", "30")) {
                    if (dur.startsWith(prefix)) {
                        matches.add(dur);
                    }
                }
            }
            return matches;
        }
        return Collections.emptyList();
    }
}
