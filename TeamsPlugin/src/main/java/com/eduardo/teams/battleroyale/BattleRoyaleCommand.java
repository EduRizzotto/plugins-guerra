package com.eduardo.teams.battleroyale;

import com.eduardo.teams.model.Team;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Comando /battleroyale (aliases: /br, /finalguerra, /royale) — restrito a OP / teams.admin:
 * - /battleroyale iniciar               -> Inicia em (0, 0) de -2000 ate +2000
 * - /battleroyale aqui                  -> Inicia centrado na posicao atual do ADM (-2000 a +2000 ao redor dele)
 * - /battleroyale diminuir [segundos]   -> (TESTE) Faz a borda diminuir manualmente agora para o proximo estagio (1000->500->100->20)
 * - /battleroyale fase <1..5> [seg]     -> (TESTE) Pula/diminui direto para uma das fases (1=2000, 2=1000, 3=500, 4=100, 5=20)
 * - /battleroyale borda <raio> [seg]    -> (TESTE) Define manualmente qualquer raio de borda em X segundos
 * - /battleroyale status                -> Exibe tamanho atual da borda, fase, times vivos e jogadores vivos
 * - /battleroyale finalizar             -> Encerra premiando +500 pontos para o time sobrevivente
 * - /battleroyale parar                 -> Cancela o evento sem dar pontos e restaura a WorldBorder original
 */
public class BattleRoyaleCommand implements CommandExecutor, TabCompleter {

    private final BattleRoyaleManager brManager;

    public BattleRoyaleCommand(BattleRoyaleManager brManager) {
        this.brManager = brManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            sender.sendMessage(Component.text("⚔ Apenas administradores podem usar o comando /battleroyale!", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            if (!brManager.isActive()) {
                brManager.startEventAtWorldSpawn(sender);
            } else {
                sendStatus(sender);
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "iniciar", "start", "agora" -> brManager.startEventAtWorldSpawn(sender);

            case "aqui", "here" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar /battleroyale aqui.", NamedTextColor.RED));
                    return true;
                }
                brManager.startEvent(p.getWorld(), p.getLocation().getBlockX(), p.getLocation().getBlockZ(), sender);
            }

            case "diminuir", "avancar", "proximo", "teste", "shrink", "next" -> {
                int seconds = BattleRoyaleManager.DEFAULT_TEST_SHRINK_SECONDS;
                if (args.length >= 2) {
                    try {
                        seconds = Math.max(0, Integer.parseInt(args[1]));
                    } catch (NumberFormatException e) {
                        sender.sendMessage(Component.text("Uso: /battleroyale diminuir [segundos]", NamedTextColor.RED));
                        return true;
                    }
                }
                brManager.triggerManualNextShrink(seconds, sender);
            }

            case "fase", "stage" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Uso: /battleroyale fase <1|2|3|4|5> [segundos] (1=±2000, 2=±1000, 3=±500, 4=±100, 5=±20)", NamedTextColor.YELLOW));
                    return true;
                }
                int stage;
                int seconds = 10;
                try {
                    stage = Integer.parseInt(args[1]);
                    if (args.length >= 3) {
                        seconds = Math.max(0, Integer.parseInt(args[2]));
                    }
                } catch (NumberFormatException e) {
                    sender.sendMessage(Component.text("Informe números válidos! Uso: /battleroyale fase <1..5> [segundos]", NamedTextColor.RED));
                    return true;
                }
                brManager.jumpToStage(stage, seconds, sender);
            }

            case "borda", "tamanho", "raio", "size" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Uso: /battleroyale borda <raioBlocos> [segundos]", NamedTextColor.YELLOW));
                    return true;
                }
                int radius;
                int seconds = BattleRoyaleManager.DEFAULT_TEST_SHRINK_SECONDS;
                try {
                    radius = Integer.parseInt(args[1]);
                    if (args.length >= 3) {
                        seconds = Math.max(0, Integer.parseInt(args[2]));
                    }
                } catch (NumberFormatException e) {
                    sender.sendMessage(Component.text("Informe números válidos! Uso: /battleroyale borda <raio> [segundos]", NamedTextColor.RED));
                    return true;
                }
                brManager.setCustomBorderRadius(radius, seconds, sender);
            }

            case "status", "info" -> sendStatus(sender);

            case "finalizar", "encerrar", "vencer" -> brManager.forceFinishWithRewards(sender);

            case "parar", "cancelar", "stop" -> {
                if (!brManager.isActive()) {
                    sender.sendMessage(Component.text("⚔ O Battle Royale não está ativo no momento.", NamedTextColor.RED));
                    return true;
                }
                brManager.stopCancelled();
            }

            default -> sendUsage(sender);
        }
        return true;
    }

    private void sendStatus(CommandSender sender) {
        if (!brManager.isActive()) {
            sender.sendMessage(Component.text("⚔ O Battle Royale não está ativo. Use /battleroyale iniciar para começar!", NamedTextColor.YELLOW));
            return;
        }
        int radius = brManager.getCurrentRadiusBlocks();
        Map<String, Team> aliveTeams = brManager.getAliveTeamsMap();

        sender.sendMessage(Component.text("=== ⚔ Status do Battle Royale ===", NamedTextColor.GOLD, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" • Centro: ", NamedTextColor.GRAY)
                .append(Component.text("X: " + (int) brManager.getCenterX() + ", Z: " + (int) brManager.getCenterZ(), NamedTextColor.AQUA, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Borda Atual: ", NamedTextColor.GRAY)
                .append(Component.text("-" + radius + " até +" + radius + " (diâmetro " + (radius * 2) + ")", NamedTextColor.GREEN, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Estado: ", NamedTextColor.GRAY)
                .append(Component.text(brManager.getPhaseState().name() + " (" + BattleRoyaleManager.formatTime(brManager.getPhaseTimerSeconds()) + ")", NamedTextColor.YELLOW, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Vivos: ", NamedTextColor.GRAY)
                .append(Component.text(brManager.getAlivePlayers().size() + " jogadores | " + aliveTeams.size() + " times", NamedTextColor.WHITE, TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" • Comandos de Teste: ", NamedTextColor.GRAY)
                .append(Component.text("/br diminuir [seg]", NamedTextColor.GREEN))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text("/br fase <1..5> [seg]", NamedTextColor.GREEN))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text("/br borda <raio> [seg]", NamedTextColor.GREEN)));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(Component.text("=== ⚔ Comandos do Battle Royale ===", NamedTextColor.GOLD, TextDecoration.BOLD));
        sender.sendMessage(Component.text(" • /battleroyale iniciar", NamedTextColor.YELLOW)
                .append(Component.text(" - Inicia de -2000 até +2000 centrado no Spawn do Mundo", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale aqui", NamedTextColor.YELLOW)
                .append(Component.text(" - Inicia centrado na sua posição atual", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale diminuir [seg]", NamedTextColor.GREEN)
                .append(Component.text(" - (Teste) Diminui manualmente p/ o próximo estágio (1000->500->100->20)", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale fase <1..5> [seg]", NamedTextColor.GREEN)
                .append(Component.text(" - (Teste) Vai para a fase 1(2000), 2(1000), 3(500), 4(100) ou 5(20)", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale borda <raio> [seg]", NamedTextColor.GREEN)
                .append(Component.text(" - (Teste) Define um raio qualquer manualmente", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale status", NamedTextColor.YELLOW)
                .append(Component.text(" - Mostra informações da partida", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale finalizar", NamedTextColor.YELLOW)
                .append(Component.text(" - Encerra dando +500 pts ao time sobrevivente", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text(" • /battleroyale parar", NamedTextColor.RED)
                .append(Component.text(" - Cancela o evento e restaura a borda", NamedTextColor.GRAY)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> subs = Arrays.asList("iniciar", "aqui", "diminuir", "fase", "borda", "status", "finalizar", "parar");
            List<String> out = new ArrayList<>();
            for (String s : subs) {
                if (s.startsWith(prefix)) {
                    out.add(s);
                }
            }
            return out;
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if (sub.equals("fase") || sub.equals("stage")) {
                return Arrays.asList("1", "2", "3", "4", "5").stream().filter(s -> s.startsWith(prefix)).toList();
            }
            if (sub.equals("borda") || sub.equals("tamanho") || sub.equals("raio")) {
                return Arrays.asList("2000", "1000", "500", "100", "20").stream().filter(s -> s.startsWith(prefix)).toList();
            }
            if (sub.equals("diminuir") || sub.equals("avancar") || sub.equals("teste")) {
                return Arrays.asList("5", "10", "15", "30").stream().filter(s -> s.startsWith(prefix)).toList();
            }
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("fase") || sub.equals("borda") || sub.equals("tamanho") || sub.equals("raio")) {
                return Arrays.asList("0", "5", "10", "15", "30");
            }
        }
        return Collections.emptyList();
    }
}
