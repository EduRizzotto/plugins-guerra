package com.eduardo.teams.schedule;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.airdrop.AirDropManager;
import com.eduardo.teams.bankheist.BankHeistManager;
import com.eduardo.teams.bloodmoon.BloodMoonManager;
import com.eduardo.teams.boatrace.BoatRaceManager;
import com.eduardo.teams.convoy.ConvoyManager;
import com.eduardo.teams.horserace.HorseRaceManager;
import com.eduardo.teams.hunt.HuntManager;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.meteor.MeteorShowerManager;
import com.eduardo.teams.sabotage.SabotageManager;
import com.eduardo.teams.skyhunt.SkyHuntManager;
import com.eduardo.teams.spidernest.SpiderNestManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Agendador automatico para os 8 eventos dinamicos do servidor:
 * - Chuva de Meteoros, Chuva de AirDrops, Comboio, Sabotagem, Lua de Sangue,
 *   Roubo ao Banco, Ninho da Aranha Rainha e Caca aos Alvos Aereos.
 * - Mantem Corrida de Cavalos, Corrida de Barcos, CTF, Fortalezas DOOM,
 *   Tempestades End/Nether e Battle Royale 100% manuais.
 * - Nunca inicia um evento se outro evento principal ja estiver rodando, se nao houver times/jogadores,
 *   ou se estiver fora da janela ativa (12:00 - 23:45).
 */
public class AutoEventScheduler {

    public enum AutoEventType {
        METEOR_SHOWER("☄ Chuva de Meteoros"),
        AIRDROP_STORM("📦 Chuva de AirDrops"),
        CONVOY("🚂 Comboio de Suprimentos"),
        SABOTAGE("💣 Sabotagem"),
        BLOOD_MOON("🩸 Lua de Sangue"),
        BANK_HEIST("🏦 Roubo ao Banco"),
        SPIDER_NEST("🕷 Ninho da Aranha Rainha"),
        SKY_HUNT("🎯 Caça aos Alvos Aéreos");

        private final String displayName;

        AutoEventType(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    // Intervalo aleatorio entre eventos automaticos: 60 a 85 minutos (~8-9 eventos por dia)
    private static final int MIN_INTERVAL_SECONDS = 60 * 60;
    private static final int MAX_INTERVAL_SECONDS = 85 * 60;
    // Primeiro evento automatico apos ligar o servidor: 20 a 35 minutos
    private static final int INITIAL_MIN_SECONDS = 20 * 60;
    private static final int INITIAL_MAX_SECONDS = 35 * 60;

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final List<AutoEventType> bag = new ArrayList<>();

    private BukkitTask tickTask;
    private int secondsUntilNextEvent;
    private AutoEventType nextEventType;
    private boolean paused = false;
    private boolean announcedSoon = false;

    public AutoEventScheduler(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        refillBag(null);
        this.nextEventType = drawNextFromBag();
        this.secondsUntilNextEvent = ThreadLocalRandom.current().nextInt(INITIAL_MIN_SECONDS, INITIAL_MAX_SECONDS + 1);
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public String getStatusSummary() {
        if (paused) {
            return "Agendador automático PAUSADO. Próximo na fila: " + nextEventType.getDisplayName();
        }
        return "Próximo evento automático: " + nextEventType.getDisplayName()
                + " em " + formatDuration(secondsUntilNextEvent)
                + " (Janela ativa: 12:00–23:45)";
    }

    public String forceTriggerNextNow() {
        if (isAnyBlockingEventActive()) {
            return null;
        }
        AutoEventType chosen = nextEventType;
        if (startEvent(chosen)) {
            scheduleNextEvent(chosen);
            return chosen.getDisplayName();
        }
        return null;
    }

    private void tickSecond() {
        if (paused || !plugin.isEnabled()) {
            return;
        }
        if (Bukkit.getOnlinePlayers().isEmpty() || teamManager.getAllTeams().isEmpty()) {
            return;
        }
        // Respeita janela de atividade (12:00 ate 23:45)
        int hour = LocalTime.now().getHour();
        int minute = LocalTime.now().getMinute();
        int totalMin = hour * 60 + minute;
        if (totalMin < 12 * 60 || totalMin > 23 * 60 + 45) {
            return;
        }

        // Se algum evento grande/competitivo estiver rodando, pausa a contagem para nao encavalar
        if (isAnyBlockingEventActive()) {
            return;
        }

        if (secondsUntilNextEvent > 0) {
            secondsUntilNextEvent--;
            if (secondsUntilNextEvent == 120 && !announcedSoon) {
                announcedSoon = true;
                Bukkit.broadcast(Component.text("📢 [Eventos] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.text("Em 2 minutos começará automaticamente: ", NamedTextColor.YELLOW))
                        .append(Component.text(nextEventType.getDisplayName(), NamedTextColor.AQUA, TextDecoration.BOLD))
                        .append(Component.text("!", NamedTextColor.YELLOW)));
            }
            return;
        }

        AutoEventType toRun = nextEventType;
        if (startEvent(toRun)) {
            scheduleNextEvent(toRun);
        } else {
            // Se falhou por algum motivo momentaneo, tenta novamente em 3 minutos
            secondsUntilNextEvent = 180;
            announcedSoon = false;
        }
    }

    private void scheduleNextEvent(AutoEventType justRan) {
        this.nextEventType = drawNextFromBagExcluding(justRan);
        this.secondsUntilNextEvent = ThreadLocalRandom.current().nextInt(MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS + 1);
        this.announcedSoon = false;
    }

    private boolean isAnyBlockingEventActive() {
        if (plugin.isBattleRoyaleActive()) return true;
        if (plugin.getCtfManager() != null && plugin.getCtfManager().isActive()) return true;
        if (plugin.getDoomManager() != null && plugin.getDoomManager().isActive()) return true;
        if (plugin.getConvoyManager() != null && plugin.getConvoyManager().isActive()) return true;
        if (plugin.getMeteorShowerManager() != null && plugin.getMeteorShowerManager().isActive()) return true;
        if (plugin.getSabotageManager() != null && (plugin.getSabotageManager().isActive() || plugin.getSabotageManager().isStartingAsync())) return true;
        if (plugin.getBloodMoonManager() != null && (plugin.getBloodMoonManager().isActive() || plugin.getBloodMoonManager().isStartingAsync())) return true;
        if (plugin.getHorseRaceManager() != null && (plugin.getHorseRaceManager().isActive() || plugin.getHorseRaceManager().isStartingAsync())) return true;
        if (plugin.getBoatRaceManager() != null && (plugin.getBoatRaceManager().isActive() || plugin.getBoatRaceManager().isStartingAsync())) return true;
        if (plugin.getBankHeistManager() != null && (plugin.getBankHeistManager().isActive() || plugin.getBankHeistManager().isStartingAsync())) return true;
        if (plugin.getSpiderNestManager() != null && (plugin.getSpiderNestManager().isActive() || plugin.getSpiderNestManager().isStartingAsync())) return true;
        if (plugin.getSkyHuntManager() != null && (plugin.getSkyHuntManager().isActive() || plugin.getSkyHuntManager().isStartingAsync())) return true;
        if (plugin.getAirDropManager() != null && plugin.getAirDropManager().isStormActive()) return true;
        if (plugin.getHuntManager() != null && plugin.getHuntManager().getState() != HuntManager.HuntState.IDLE) return true;
        return false;
    }

    private boolean startEvent(AutoEventType type) {
        World overworld = getDefaultOverworld();
        if (overworld == null) {
            return false;
        }
        return switch (type) {
            case METEOR_SHOWER -> {
                MeteorShowerManager mm = plugin.getMeteorShowerManager();
                yield mm != null && mm.startEvent(null);
            }
            case AIRDROP_STORM -> {
                AirDropManager am = plugin.getAirDropManager();
                yield am != null && am.startAirDropStorm(overworld, AirDropManager.DEFAULT_STORM_COUNT, AirDropManager.DEFAULT_STORM_INTERVAL_SECONDS);
            }
            case CONVOY -> {
                ConvoyManager cm = plugin.getConvoyManager();
                yield cm != null && cm.startRandomConvoyAsync(null);
            }
            case SABOTAGE -> {
                SabotageManager sm = plugin.getSabotageManager();
                yield sm != null && sm.startEvent(null);
            }
            case BLOOD_MOON -> {
                BloodMoonManager bm = plugin.getBloodMoonManager();
                yield bm != null && bm.startEvent(null);
            }
            case BANK_HEIST -> {
                BankHeistManager bh = plugin.getBankHeistManager();
                yield bh != null && bh.startEvent(null);
            }
            case SPIDER_NEST -> {
                SpiderNestManager sn = plugin.getSpiderNestManager();
                yield sn != null && sn.startEvent(null);
            }
            case SKY_HUNT -> {
                SkyHuntManager sh = plugin.getSkyHuntManager();
                yield sh != null && sh.startEvent(null);
            }
        };
    }

    private void refillBag(AutoEventType avoidFirst) {
        bag.clear();
        Collections.addAll(bag, AutoEventType.values());
        Collections.shuffle(bag, ThreadLocalRandom.current());
        if (avoidFirst != null && bag.size() > 1 && bag.getFirst() == avoidFirst) {
            Collections.swap(bag, 0, bag.size() - 1);
        }
    }

    private AutoEventType drawNextFromBag() {
        if (bag.isEmpty()) {
            refillBag(null);
        }
        return bag.removeFirst();
    }

    private AutoEventType drawNextFromBagExcluding(AutoEventType last) {
        if (bag.isEmpty()) {
            refillBag(last);
        }
        AutoEventType next = bag.removeFirst();
        if (next == last && !bag.isEmpty()) {
            AutoEventType alt = bag.removeFirst();
            bag.add(next);
            return alt;
        }
        return next;
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    private static String formatDuration(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        int h = safe / 3600;
        int m = (safe % 3600) / 60;
        int s = safe % 60;
        if (h > 0) {
            return String.format("%dh %02dm %02ds", h, m, s);
        }
        return String.format("%02dm %02ds", m, s);
    }
}
