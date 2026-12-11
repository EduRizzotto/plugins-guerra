package com.eduardo.teams.convoy;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.horn.TrackerHornManager;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.XaeroWaypointUtil;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Evento Comboio / Carga Escoltada (/comboio):
 * - Um Minecart com Bau blindado surge no mapa e deve ser escoltado por 350 blocos ate o ponto de extracao.
 * - Anda por interpolacao suave sobre o terreno (sem trilhos e sem colisao), nunca trava em montanhas, agua ou blocos.
 * - O time com mais jogadores em um raio de 12 blocos faz o comboio avancar; se houver empate, fica CONTESTADO.
 * - Recompensa: +80 pontos para o time vencedor + pacote de loot raro dropado na chegada.
 */
public class ConvoyManager {

    public static final int MAX_DURATION_SECONDS = 15 * 60; // 15 minutos
    public static final int ROUTE_DISTANCE_BLOCKS = 350;
    public static final double ESCORT_RADIUS = 12.0;
    public static final double ESCORT_RADIUS_SQ = ESCORT_RADIUS * ESCORT_RADIUS;
    public static final double ESCORT_VERTICAL_RANGE = 8.0;
    public static final int MIN_SPAWN_RADIUS = 150;
    public static final int MAX_SPAWN_RADIUS = 600;

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final TrackerHornManager trackerHornManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey convoyCartKey;
    private final NamespacedKey convoyHoloKey;

    private boolean active = false;
    private World world;
    private Location startLocation;
    private Location currentLocation;
    private Location destinationLocation;
    private double totalDistance = ROUTE_DISTANCE_BLOCKS;

    private UUID cartEntityId;
    private UUID hologramEntityId;
    private BossBar bossBar;
    private BukkitTask moveTask;
    private BukkitTask secondTask;

    private int secondsRemaining = 0;
    private int compassTickCounter = 0;
    private int stepCounter = 0;
    private String currentStatusLabel = "Aguardando escolta";
    private String currentDominantTeamName = null;
    private NamedTextColor currentDominantTeamColor = NamedTextColor.GRAY;
    private boolean contested = false;

    // Tempo acumulado de escolta (em ciclos de 5 ticks) por chave de time
    private final Map<String, Integer> escortTicksByTeam = new HashMap<>();

    public ConvoyManager(TeamsPlugin plugin, TeamManager teamManager, TrackerHornManager trackerHornManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.trackerHornManager = trackerHornManager;
        this.convoyCartKey = new NamespacedKey(plugin, "convoy_cart");
        this.convoyHoloKey = new NamespacedKey(plugin, "convoy_hologram");
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public void setZoneManager(ZoneManager zoneManager) {
        this.zoneManager = zoneManager;
    }

    public void setBaseManager(BaseManager baseManager) {
        this.baseManager = baseManager;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isConvoyEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (cartEntityId != null && cartEntityId.equals(entity.getUniqueId())) {
            return true;
        }
        if (hologramEntityId != null && hologramEntityId.equals(entity.getUniqueId())) {
            return true;
        }
        var pdc = entity.getPersistentDataContainer();
        return pdc.has(convoyCartKey, PersistentDataType.BYTE)
                || pdc.has(convoyHoloKey, PersistentDataType.BYTE);
    }

    public Location getCurrentLocation() {
        return currentLocation != null ? currentLocation.clone() : null;
    }

    public Location getDestinationLocation() {
        return destinationLocation != null ? destinationLocation.clone() : null;
    }

    public int getSecondsRemaining() {
        return secondsRemaining;
    }

    public double getProgressPercent() {
        if (!active || currentLocation == null || destinationLocation == null || totalDistance <= 0.01) {
            return 0.0;
        }
        double rem = horizontalDistance(currentLocation, destinationLocation);
        double done = Math.max(0.0, totalDistance - rem);
        return Math.min(100.0, (done / totalDistance) * 100.0);
    }

    public String getStatusSummary() {
        if (!active || currentLocation == null || destinationLocation == null) {
            return "Nenhum Comboio ativo no momento.";
        }
        return String.format(Locale.US,
                "Progresso: %.1f%% | Posição: %s | Destino: %s | Estado: %s | Tempo: %s",
                getProgressPercent(),
                formatCoords(currentLocation),
                formatCoords(destinationLocation),
                currentStatusLabel,
                formatTime(secondsRemaining));
    }

    private boolean searchingStart = false;

    public boolean startRandomConvoyAsync(org.bukkit.command.CommandSender feedbackSender) {
        if (searchingStart) {
            if (feedbackSender != null) {
                feedbackSender.sendMessage(Component.text("⏳ Já existe uma busca de rota para o Comboio em andamento...", NamedTextColor.YELLOW));
            }
            return false;
        }
        World overworld = getDefaultOverworld();
        if (overworld == null) {
            return false;
        }
        searchingStart = true;
        if (feedbackSender != null) {
            feedbackSender.sendMessage(Component.text("⚡ Buscando rota segura assincronamente para o Comboio...", NamedTextColor.YELLOW));
        }
        searchRouteAttemptAsync(overworld, 0, feedbackSender);
        return true;
    }

    private void searchRouteAttemptAsync(World overworld, int attempt, org.bukkit.command.CommandSender feedbackSender) {
        Location spawn = overworld.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        int sx = spawn.getBlockX() + 180;
        int sz = spawn.getBlockZ();
        int dx = sx + ROUTE_DISTANCE_BLOCKS;
        int dz = sz;

        if (attempt < 25) {
            boolean pickedCoords = false;
            for (int tries = 0; tries < 20; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(MIN_SPAWN_RADIUS, MAX_SPAWN_RADIUS);
                int candSx = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int candSz = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);

                double dirAngle = rng.nextDouble(0, Math.PI * 2);
                int candDx = candSx + (int) Math.round(Math.cos(dirAngle) * ROUTE_DISTANCE_BLOCKS);
                int candDz = candSz + (int) Math.round(Math.sin(dirAngle) * ROUTE_DISTANCE_BLOCKS);

                double destFromSpawn = Math.hypot(candDx - spawn.getX(), candDz - spawn.getZ());
                if (destFromSpawn > 1000.0) {
                    dirAngle = Math.atan2(spawn.getZ() - candSz, spawn.getX() - candSx) + rng.nextDouble(-0.6, 0.6);
                    candDx = candSx + (int) Math.round(Math.cos(dirAngle) * ROUTE_DISTANCE_BLOCKS);
                    candDz = candSz + (int) Math.round(Math.sin(dirAngle) * ROUTE_DISTANCE_BLOCKS);
                }

                if (!isLocationBlockedByZonesOrBases(overworld, candSx, candSz)
                        && !isLocationBlockedByZonesOrBases(overworld, candDx, candDz)) {
                    sx = candSx;
                    sz = candSz;
                    dx = candDx;
                    dz = candDz;
                    pickedCoords = true;
                    break;
                }
            }
            if (!pickedCoords && attempt < 24) {
                searchRouteAttemptAsync(overworld, attempt + 1, feedbackSender);
                return;
            }
        }

        final int fSx = sx, fSz = sz, fDx = dx, fDz = dz;
        overworld.getChunkAtAsync(fSx >> 4, fSz >> 4).thenAccept(startChunk -> {
            overworld.getChunkAtAsync(fDx >> 4, fDz >> 4).thenAccept(destChunk -> {
                if (!plugin.isEnabled()) {
                    searchingStart = false;
                    return;
                }
                int sy = findSafeSurfaceY(overworld, fSx, fSz);
                int dy = findSafeSurfaceY(overworld, fDx, fDz);
                Block startGround = overworld.getBlockAt(fSx, sy, fSz);
                Block destGround = overworld.getBlockAt(fDx, dy, fDz);

                boolean badTerrain = startGround.getType() == Material.LAVA || destGround.getType() == Material.LAVA
                        || (attempt < 15 && (startGround.isLiquid() || destGround.isLiquid()));
                if (badTerrain && attempt < 25) {
                    searchRouteAttemptAsync(overworld, attempt + 1, feedbackSender);
                    return;
                }

                searchingStart = false;
                Location chosenStart = new Location(overworld, fSx + 0.5, sy + 1.0, fSz + 0.5);
                Location chosenDest = new Location(overworld, fDx + 0.5, dy + 1.0, fDz + 0.5);
                startConvoy(chosenStart, chosenDest);
                if (feedbackSender != null) {
                    feedbackSender.sendMessage(Component.text("🚂 Comboio iniciado em " + formatCoords(chosenStart) + "!", NamedTextColor.GREEN));
                }
            });
        });
    }

    public void startConvoyHereAsync(Player admin) {
        World w = admin.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) {
            w = getDefaultOverworld();
            if (w == null) {
                return;
            }
        }
        Vector dir = admin.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.001) {
            dir = new Vector(1, 0, 0);
        } else {
            dir.normalize();
        }
        final World targetW = w;
        final int sx = admin.getLocation().getBlockX() + (int) Math.round(dir.getX() * 4.0);
        final int sz = admin.getLocation().getBlockZ() + (int) Math.round(dir.getZ() * 4.0);
        final int dx = sx + (int) Math.round(dir.getX() * ROUTE_DISTANCE_BLOCKS);
        final int dz = sz + (int) Math.round(dir.getZ() * ROUTE_DISTANCE_BLOCKS);

        targetW.getChunkAtAsync(sx >> 4, sz >> 4).thenAccept(c1 ->
                targetW.getChunkAtAsync(dx >> 4, dz >> 4).thenAccept(c2 -> {
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    Location start = new Location(targetW, sx + 0.5, findSafeSurfaceY(targetW, sx, sz) + 1.0, sz + 0.5);
                    Location dest = new Location(targetW, dx + 0.5, findSafeSurfaceY(targetW, dx, dz) + 1.0, dz + 0.5);
                    startConvoy(start, dest);
                    if (admin.isOnline()) {
                        admin.sendMessage(Component.text("🚂 Comboio iniciado na sua frente em " + formatCoords(start) + "!", NamedTextColor.GREEN));
                    }
                }));
    }

    private void startConvoy(Location start, Location dest) {
        if (active) {
            stopConvoy(false);
        }

        this.world = start.getWorld();
        this.startLocation = start.clone();
        this.currentLocation = start.clone();
        this.destinationLocation = dest.clone();
        this.totalDistance = Math.max(1.0, horizontalDistance(start, dest));
        this.secondsRemaining = MAX_DURATION_SECONDS;
        this.compassTickCounter = 0;
        this.stepCounter = 0;
        this.escortTicksByTeam.clear();
        this.currentDominantTeamName = null;
        this.currentDominantTeamColor = NamedTextColor.GRAY;
        this.contested = false;
        this.currentStatusLabel = "Aguardando escolta";
        this.active = true;

        spawnOrSyncEntities();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                0.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        if (compassManager != null) {
            compassManager.giveOrUpdateAllPlayers(CompassEventType.CONVOY, currentLocation, formatCoords(currentLocation));
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🚂 COMBOIO DE SUPRIMENTOS INICIADO!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 📍 Origem: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(startLocation), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" 🏁 Destino: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(destinationLocation), NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text(" (" + (int) Math.round(totalDistance) + " blocos)", NamedTextColor.GRAY)));
        Bukkit.broadcast(Component.text(" ⚔ Fique a até 12 blocos do Comboio para escoltá-lo até o destino!", NamedTextColor.WHITE));
        Bukkit.broadcast(Component.text(" 🏆 Recompensa: +" + TeamManager.POINTS_CONVOY_WIN + " pts + Loot Raro!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Comboio", "C", currentLocation, XaeroWaypointUtil.COLOR_GOLD);
        XaeroWaypointUtil.broadcastWaypoint("Comboio-Destino", "D", destinationLocation, XaeroWaypointUtil.COLOR_GREEN);

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 0.9f, 1.05f);
        }

        this.moveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickMovement, 5L, 5L);
        this.secondTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    private void tickMovement() {
        if (!active || world == null || currentLocation == null || destinationLocation == null) {
            return;
        }
        stepCounter++;

        // Conta jogadores por time dentro do raio de escolta
        Map<String, Integer> countByTeam = new HashMap<>();
        Map<String, Team> teamLookup = new HashMap<>();
        List<Player> nearbyTeamPlayers = new ArrayList<>();

        double cx = currentLocation.getX();
        double cy = currentLocation.getY();
        double cz = currentLocation.getZ();

        for (Player p : world.getPlayers()) {
            if (!p.isOnline() || p.isDead()) {
                continue;
            }
            GameMode gm = p.getGameMode();
            if (gm == GameMode.SPECTATOR || gm == GameMode.CREATIVE) {
                continue;
            }
            Location pLoc = p.getLocation();
            double dx = pLoc.getX() - cx;
            double dz = pLoc.getZ() - cz;
            if ((dx * dx + dz * dz) > ESCORT_RADIUS_SQ) {
                continue;
            }
            if (Math.abs(pLoc.getY() - cy) > ESCORT_VERTICAL_RANGE) {
                continue;
            }
            Team team = teamManager.getPlayerTeam(p.getUniqueId());
            if (team == null) {
                if (stepCounter % 8 == 0) {
                    p.sendActionBar(Component.text("🚂 Você precisa pertencer a um time (/team) para escoltar o Comboio!", NamedTextColor.RED));
                }
                continue;
            }
            String key = team.getName().toLowerCase(Locale.ROOT);
            countByTeam.merge(key, 1, Integer::sum);
            teamLookup.put(key, team);
            nearbyTeamPlayers.add(p);
        }

        // Determina time dominante ou empate (CONTESTADO)
        String topKey = null;
        int topCount = 0;
        boolean tied = false;

        for (Map.Entry<String, Integer> entry : countByTeam.entrySet()) {
            int c = entry.getValue();
            if (c > topCount) {
                topCount = c;
                topKey = entry.getKey();
                tied = false;
            } else if (c == topCount && c > 0) {
                tied = true;
            }
        }

        if (tied) {
            this.contested = true;
            this.currentDominantTeamName = null;
            this.currentDominantTeamColor = NamedTextColor.RED;
            this.currentStatusLabel = "⚔ CONTESTADO!";
            if (stepCounter % 4 == 0) {
                for (Player p : nearbyTeamPlayers) {
                    p.sendActionBar(Component.text("⚔ Comboio CONTESTADO! Elimine os rivais para avançar!", NamedTextColor.RED, TextDecoration.BOLD));
                }
            }
        } else if (topKey != null) {
            Team dom = teamLookup.get(topKey);
            this.contested = false;
            this.currentDominantTeamName = dom.getName();
            this.currentDominantTeamColor = dom.getColor() != null ? dom.getColor() : NamedTextColor.GOLD;
            this.currentStatusLabel = "[" + dom.getTag() + "] " + dom.getName() + " (" + topCount + "x)";
            this.escortTicksByTeam.merge(topKey, 1, Integer::sum);

            // Velocidade escalonada de acordo com o numero de jogadores escoltando (0.40 a 0.70 blocos por 5 ticks)
            double speed = (topCount >= 3) ? 0.70 : (topCount == 2 ? 0.55 : 0.40);
            advanceConvoy(speed, dom);

            if (!active) {
                return; // Vitoria disparada dentro de advanceConvoy
            }

            if (stepCounter % 4 == 0) {
                String pct = String.format(Locale.US, "%.1f%%", getProgressPercent());
                Component bar = Component.text("🚂 Escoltando Comboio: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.text(pct, NamedTextColor.GREEN, TextDecoration.BOLD))
                        .append(Component.text(" | Destino: " + formatCoords(destinationLocation), NamedTextColor.GRAY));
                for (Player p : nearbyTeamPlayers) {
                    p.sendActionBar(bar);
                }
            }
        } else {
            this.contested = false;
            this.currentDominantTeamName = null;
            this.currentDominantTeamColor = NamedTextColor.GRAY;
            this.currentStatusLabel = "Aguardando escolta";
        }

        // Mantem entidade e holograma sincronizados quando o chunk esta carregado
        if (isChunkEntitiesReady(world, currentLocation.getBlockX(), currentLocation.getBlockZ())) {
            spawnOrSyncEntities();
            if (stepCounter % 2 == 0) {
                spawnTrailParticles();
            }
        }
    }

    private void advanceConvoy(double stepBlocks, Team escortingTeam) {
        double dx = destinationLocation.getX() - currentLocation.getX();
        double dz = destinationLocation.getZ() - currentLocation.getZ();
        double dist = Math.hypot(dx, dz);

        if (dist <= 4.0) {
            finishVictory(escortingTeam);
            return;
        }

        double ratio = Math.min(1.0, stepBlocks / dist);
        double nextX = currentLocation.getX() + dx * ratio;
        double nextZ = currentLocation.getZ() + dz * ratio;

        int bx = (int) Math.floor(nextX);
        int bz = (int) Math.floor(nextZ);
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            // Pre-carrega assincronamente sem travar a main thread e avanca no proximo ciclo
            world.getChunkAtAsync(bx >> 4, bz >> 4);
            return;
        }
        // Pre-carrega assincronamente o chunk a frente na direcao do movimento
        int aheadX = (int) Math.floor(nextX + (dx / dist) * 16.0);
        int aheadZ = (int) Math.floor(nextZ + (dz / dist) * 16.0);
        if (!world.isChunkLoaded(aheadX >> 4, aheadZ >> 4)) {
            world.getChunkAtAsync(aheadX >> 4, aheadZ >> 4);
        }

        int groundY = findSafeSurfaceY(world, bx, bz);
        Block groundBlock = world.getBlockAt(bx, groundY, bz);
        double targetY = groundBlock.isLiquid() ? (groundY + 1.15) : (groundY + 1.0);

        // Interpolacao suave no eixo Y para nao dar saltos bruscos em declives
        double curY = currentLocation.getY();
        double nextY = (Math.abs(targetY - curY) <= 1.2)
                ? targetY
                : (curY + Math.signum(targetY - curY) * 1.1);

        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        this.currentLocation = new Location(world, nextX, nextY, nextZ, yaw, 0f);

        if (stepCounter % 4 == 0) {
            world.playSound(currentLocation, Sound.ENTITY_MINECART_RIDING, SoundCategory.AMBIENT, 0.35f, 1.15f);
        }

        if (horizontalDistance(currentLocation, destinationLocation) <= 4.0) {
            finishVictory(escortingTeam);
        }
    }

    private void tickSecond() {
        if (!active) {
            return;
        }
        secondsRemaining--;

        // Atualiza BossBar
        if (bossBar != null) {
            bossBar.name(buildBossBarTitle());
            bossBar.progress((float) Math.max(0.0, Math.min(1.0, getProgressPercent() / 100.0)));
            if (contested) {
                bossBar.color(BossBar.Color.RED);
            } else if (currentDominantTeamName != null) {
                bossBar.color(BossBar.Color.GREEN);
            } else {
                bossBar.color(BossBar.Color.YELLOW);
            }
        }

        // Atualiza bussola a cada 2 segundos
        compassTickCounter++;
        if (compassManager != null && currentLocation != null && compassTickCounter >= 2) {
            compassTickCounter = 0;
            String label = String.format(Locale.US, "Comboio (%.0f%%)", getProgressPercent());
            compassManager.giveOrUpdateAllPlayers(CompassEventType.CONVOY, currentLocation, label);
        }

        // Farol de particulas no destino se o chunk estiver carregado
        if (destinationLocation != null && isChunkEntitiesReady(world, destinationLocation.getBlockX(), destinationLocation.getBlockZ())) {
            for (int yOff = 0; yOff <= 10; yOff += 2) {
                world.spawnParticle(Particle.HAPPY_VILLAGER,
                        destinationLocation.getX(), destinationLocation.getY() + yOff, destinationLocation.getZ(),
                        4, 0.7, 0.2, 0.7, 0.02);
            }
        }

        if (secondsRemaining <= 0) {
            finishByTimeout();
        }
    }

    private void finishVictory(Team winnerTeam) {
        Location winLoc = (currentLocation != null ? currentLocation : destinationLocation).clone();
        stopConvoy(false);

        if (winnerTeam != null) {
            teamManager.awardTeamPoints(winnerTeam, TeamManager.POINTS_CONVOY_WIN, "Escoltou o Comboio de Suprimentos até o destino");
        }

        dropConvoyLootAt(winLoc);
        spawnVictoryFireworks(winLoc, winnerTeam != null ? winnerTeam.getColor() : NamedTextColor.GOLD);

        Component teamDisplay = winnerTeam != null
                ? winnerTeam.getFormattedTag().append(Component.text(" " + winnerTeam.getName(), NamedTextColor.WHITE, TextDecoration.BOLD))
                : Component.text("Um time", NamedTextColor.WHITE, TextDecoration.BOLD);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🚂 COMBOIO EXTRAÍDO COM SUCESSO!", NamedTextColor.GREEN, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏆 Time Vencedor: ", NamedTextColor.YELLOW).append(teamDisplay));
        Bukkit.broadcast(Component.text(" ⭐ Recompensa: +" + TeamManager.POINTS_CONVOY_WIN + " pontos + Loot Raro liberado em ", NamedTextColor.GOLD)
                .append(Component.text(formatCoords(winLoc), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        Title winTitle = Title.title(
                Component.text("🚂 COMBOIO EXTRAÍDO!", NamedTextColor.GOLD, TextDecoration.BOLD),
                teamDisplay.append(Component.text(" venceu (+80 pts)!", NamedTextColor.GREEN)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(500))
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(winTitle);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 1.0f, 1.05f);
        }
    }

    private void finishByTimeout() {
        Map.Entry<String, Integer> best = escortTicksByTeam.entrySet().stream()
                .max(Comparator.comparingInt(Map.Entry::getValue))
                .orElse(null);

        Team bestTeam = (best != null && best.getValue() >= 60) // pelo menos 15s de escolta
                ? teamManager.getTeamByName(best.getKey())
                : null;

        stopConvoy(false);

        if (bestTeam != null) {
            teamManager.awardTeamPoints(bestTeam, TeamManager.POINTS_CONVOY_PARTIAL, "Maior tempo de escolta no Comboio");
            Bukkit.broadcast(Component.text("🚂 [Comboio] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Tempo esgotado! ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(bestTeam.getFormattedTag())
                    .append(Component.text(" " + bestTeam.getName(), NamedTextColor.WHITE, TextDecoration.BOLD))
                    .append(Component.text(" dominou a escolta e recebeu +" + TeamManager.POINTS_CONVOY_PARTIAL + " pts!", NamedTextColor.GREEN)
                            .decoration(TextDecoration.BOLD, false)));
        } else {
            Bukkit.broadcast(Component.text("🚂 [Comboio] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Tempo esgotado! O Comboio desapareceu sem ser escoltado.", NamedTextColor.RED)
                            .decoration(TextDecoration.BOLD, false)));
        }
    }

    public void stopConvoy(boolean broadcastCancel) {
        this.active = false;
        if (moveTask != null) {
            moveTask.cancel();
            moveTask = null;
        }
        if (secondTask != null) {
            secondTask.cancel();
            secondTask = null;
        }
        removeEntities();

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.CONVOY);
        }
        if (broadcastCancel) {
            Bukkit.broadcast(Component.text("🚂 [Comboio] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("O evento Comboio de Suprimentos foi encerrado pela administração.", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.BOLD, false)));
        }
    }

    public void shutdown() {
        stopConvoy(false);
    }

    public void handlePlayerJoin(Player player) {
        if (!active || player == null) {
            return;
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
        if (compassManager != null && currentLocation != null) {
            compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.CONVOY, currentLocation, formatCoords(currentLocation));
        }
    }

    public void onChunkEntitiesLoaded(Chunk chunk) {
        if (!active || chunk == null || world == null || currentLocation == null) {
            return;
        }
        if (!world.equals(chunk.getWorld())) {
            return;
        }
        // Remove sobras orfas no chunk caso o servidor tenha descarregado/recarregado
        for (Entity e : chunk.getEntities()) {
            if (isConvoyEntity(e)
                    && !e.getUniqueId().equals(cartEntityId)
                    && !e.getUniqueId().equals(hologramEntityId)) {
                e.remove();
            }
        }
        if (chunk.getX() == (currentLocation.getBlockX() >> 4)
                && chunk.getZ() == (currentLocation.getBlockZ() >> 4)) {
            spawnOrSyncEntities();
        }
    }

    private void spawnOrSyncEntities() {
        if (world == null || currentLocation == null) {
            return;
        }
        if (!isChunkEntitiesReady(world, currentLocation.getBlockX(), currentLocation.getBlockZ())) {
            return;
        }

        // 1. StorageMinecart
        StorageMinecart cart = null;
        if (cartEntityId != null) {
            Entity existing = Bukkit.getEntity(cartEntityId);
            if (existing instanceof StorageMinecart sm && sm.isValid()) {
                cart = sm;
            }
        }
        if (cart == null) {
            cart = world.spawn(currentLocation, StorageMinecart.class, sm -> {
                sm.setGravity(false);
                sm.setInvulnerable(true);
                sm.setSilent(true);
                sm.setGlowing(true);
                sm.setPersistent(false);
                sm.setSlowWhenEmpty(false);
                sm.customName(Component.text("🚂 Comboio de Suprimentos", NamedTextColor.GOLD, TextDecoration.BOLD));
                sm.setCustomNameVisible(false);
                sm.getPersistentDataContainer().set(convoyCartKey, PersistentDataType.BYTE, (byte) 1);
            });
            this.cartEntityId = cart.getUniqueId();
        } else {
            cart.setVelocity(new Vector(0, 0, 0));
            cart.teleport(currentLocation);
        }

        // 2. Holograma TextDisplay acima do carrinho
        Location holoLoc = currentLocation.clone().add(0, 1.85, 0);
        TextDisplay holo = null;
        if (hologramEntityId != null) {
            Entity existing = Bukkit.getEntity(hologramEntityId);
            if (existing instanceof TextDisplay td && td.isValid()) {
                holo = td;
            }
        }
        if (holo == null) {
            holo = world.spawn(holoLoc, TextDisplay.class, td -> {
                td.setBillboard(Display.Billboard.CENTER);
                td.setShadowed(true);
                td.setSeeThrough(true);
                td.setPersistent(false);
                td.setBackgroundColor(Color.fromARGB(160, 15, 20, 30));
                td.getPersistentDataContainer().set(convoyHoloKey, PersistentDataType.BYTE, (byte) 1);
            });
            this.hologramEntityId = holo.getUniqueId();
        } else {
            holo.teleport(holoLoc);
        }

        String pctStr = String.format(Locale.US, "%.1f%%", getProgressPercent());
        holo.text(
                Component.text("🚂 COMBOIO DE SUPRIMENTOS", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Progresso: ", NamedTextColor.GRAY))
                        .append(Component.text(pctStr, NamedTextColor.GREEN, TextDecoration.BOLD))
                        .append(Component.text(" | ⏳ " + formatTime(secondsRemaining), NamedTextColor.YELLOW))
                        .append(Component.newline())
                        .append(Component.text(currentStatusLabel, currentDominantTeamColor, TextDecoration.BOLD))
        );
    }

    private void removeEntities() {
        if (cartEntityId != null) {
            Entity e = Bukkit.getEntity(cartEntityId);
            if (e != null) {
                e.remove();
            }
            cartEntityId = null;
        }
        if (hologramEntityId != null) {
            Entity e = Bukkit.getEntity(hologramEntityId);
            if (e != null) {
                e.remove();
            }
            hologramEntityId = null;
        }
        if (world != null && currentLocation != null
                && isChunkEntitiesReady(world, currentLocation.getBlockX(), currentLocation.getBlockZ())) {
            for (Entity nearby : world.getNearbyEntities(currentLocation, 6.0, 6.0, 6.0)) {
                if (isConvoyEntity(nearby)) {
                    nearby.remove();
                }
            }
        }
    }

    private void spawnTrailParticles() {
        if (world == null || currentLocation == null) {
            return;
        }
        if (contested) {
            world.spawnParticle(Particle.SMOKE, currentLocation.getX(), currentLocation.getY() + 0.8, currentLocation.getZ(), 6, 0.5, 0.3, 0.5, 0.02);
        } else if (currentDominantTeamName != null) {
            world.spawnParticle(Particle.FLAME, currentLocation.getX(), currentLocation.getY() + 0.5, currentLocation.getZ(), 4, 0.35, 0.2, 0.35, 0.02);
            world.spawnParticle(Particle.END_ROD, currentLocation.getX(), currentLocation.getY() + 0.9, currentLocation.getZ(), 2, 0.3, 0.2, 0.3, 0.01);
        } else {
            world.spawnParticle(Particle.CRIT, currentLocation.getX(), currentLocation.getY() + 0.7, currentLocation.getZ(), 2, 0.3, 0.2, 0.3, 0.01);
        }
    }

    private void dropConvoyLootAt(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        World w = loc.getWorld();
        Location dropPoint = loc.clone().add(0, 0.6, 0);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        List<ItemStack> loot = new ArrayList<>();
        // Suprimentos equilibrados (sem excesso de itens raros garantidos)
        loot.add(new ItemStack(Material.IRON_INGOT, rng.nextInt(30, 55)));      // 30-54 Ferros (3x)
        loot.add(new ItemStack(Material.GOLD_INGOT, rng.nextInt(18, 37)));      // 18-36 Ouros (3x)
        loot.add(new ItemStack(Material.COOKED_BEEF, rng.nextInt(12, 21)));     // 12-20 Bifes
        loot.add(new ItemStack(Material.DIAMOND, rng.nextInt(9, 19)));          // 9-18 Diamantes (3x)
        loot.add(new ItemStack(Material.GOLDEN_APPLE, rng.nextInt(2, 4)));      // 2-3 Macas Douradas
        loot.add(new ItemStack(Material.ENDER_PEARL, rng.nextInt(3, 7)));       // 3-6 Perolas do Ender
        loot.add(new ItemStack(Material.EXPERIENCE_BOTTLE, rng.nextInt(8, 17))); // 8-16 Frascos de XP

        // 1 Pocao Arremessavel (Forca I, Velocidade II ou Cura II)
        ItemStack potion = new ItemStack(Material.SPLASH_POTION, 1);
        if (potion.getItemMeta() instanceof PotionMeta pm) {
            PotionType type = switch (rng.nextInt(3)) {
                case 0 -> PotionType.STRENGTH;
                case 1 -> PotionType.STRONG_SWIFTNESS;
                default -> PotionType.STRONG_HEALING;
            };
            pm.setBasePotionType(type);
            potion.setItemMeta(pm);
        }
        loot.add(potion);

        // 1 Livro encantado moderado (nivel II ou III)
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK, 1);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta esm) {
            Enchantment[] enchants = {Enchantment.SHARPNESS, Enchantment.PROTECTION, Enchantment.POWER, Enchantment.UNBREAKING};
            Enchantment chosen = enchants[rng.nextInt(enchants.length)];
            int lvl = Math.min(chosen.getMaxLevel(), rng.nextInt(2, 4)); // nivel 2 ou 3
            esm.addStoredEnchant(chosen, lvl, true);
            book.setItemMeta(esm);
        }
        loot.add(book);

        // Chance moderada (25%) de apenas 1 item especial bonus
        if (rng.nextDouble() < 0.25) {
            int bonusRoll = rng.nextInt(trackerHornManager != null ? 3 : 2);
            switch (bonusRoll) {
                case 0 -> loot.add(new ItemStack(Material.ANCIENT_DEBRIS, 1));
                case 1 -> loot.add(new ItemStack(Material.TOTEM_OF_UNDYING, 1));
                default -> loot.add(trackerHornManager.createHornItem(TrackerHornManager.MAX_USES));
            }
        }

        for (ItemStack item : loot) {
            w.dropItemNaturally(dropPoint, item);
        }
    }

    private void spawnVictoryFireworks(Location loc, NamedTextColor namedColor) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        Color fwColor = (namedColor != null) ? Color.fromRGB(namedColor.value()) : Color.ORANGE;
        for (int i = 0; i < 3; i++) {
            Location fwLoc = loc.clone().add((i - 1) * 1.5, 1.0, (i - 1) * 0.8);
            loc.getWorld().spawn(fwLoc, Firework.class, fw -> {
                FireworkMeta meta = fw.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder()
                        .with(FireworkEffect.Type.BALL_LARGE)
                        .withColor(fwColor, Color.YELLOW)
                        .withTrail()
                        .build());
                meta.setPower(1);
                fw.setFireworkMeta(meta);
            });
        }
    }

    private Component buildBossBarTitle() {
        String pct = String.format(Locale.US, "%.1f%%", getProgressPercent());
        return Component.text("🚂 COMBOIO ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("[" + pct + "] ", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text("| " + currentStatusLabel + " ", currentDominantTeamColor))
                .append(Component.text("| ⏳ " + formatTime(secondsRemaining), NamedTextColor.YELLOW));
    }

    private boolean isLocationBlockedByZonesOrBases(World w, int x, int z) {
        Location probe = new Location(w, x, 64, z);
        if (zoneManager != null && (zoneManager.isBuildProtected(probe) || zoneManager.isPvpBlocked(probe))) {
            return true;
        }
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (w.getName().equalsIgnoreCase(base.getWorldName())) {
                    if (Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + 20
                            && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + 20) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private int findSafeSurfaceY(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z);
        int minY = w.getMinHeight() + 1;
        while (y > minY) {
            Material type = w.getBlockAt(x, y, z).getType();
            if (type.isAir() || Tag.LEAVES.isTagged(type) || Tag.FLOWERS.isTagged(type)
                    || type == Material.SHORT_GRASS || type == Material.TALL_GRASS
                    || type == Material.SNOW || type == Material.VINE) {
                y--;
                continue;
            }
            break;
        }
        return y;
    }

    private boolean isChunkEntitiesReady(World w, int blockX, int blockZ) {
        int cx = blockX >> 4;
        int cz = blockZ >> 4;
        return w != null && w.isChunkLoaded(cx, cz) && w.getChunkAt(cx, cz).isEntitiesLoaded();
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    private static double horizontalDistance(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    public static String formatCoords(Location loc) {
        if (loc == null) {
            return "Desconhecido";
        }
        return "X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ();
    }

    private static String formatTime(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        int m = safe / 60;
        int s = safe % 60;
        return String.format("%02d:%02d", m, s);
    }
}
