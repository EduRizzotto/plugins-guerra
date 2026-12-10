package com.eduardo.teams.sabotage;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.EventItemProtectionUtil;
import com.eduardo.teams.util.XaeroWaypointUtil;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Evento Sabotagem (/sabotagem):
 * - Spawna o Nucleo Instavel (Bomba) em uma zona neutra aleatoria.
 * - Spawna o Altar de Detonacao em outra zona neutra aleatoria (a pelo menos 220 blocos da bomba).
 * - O time que pegar a bomba deve leva-la ao Altar e planta-la (clique direito no Altar).
 * - Apos armada, a bomba detona em 75 segundos (+150 pts para o time que plantou).
 * - Times inimigos podem desarmar clicando direito no Altar armado e mantendo proximidade sem sofrer dano por 5s (+75 pts).
 * - Todas as estruturas sao restauradas com seguranca ao final do evento.
 */
public class SabotageManager {

    public enum BombState {
        DROPPED,
        CARRIED,
        ARMED
    }

    public static final int EVENT_DURATION_SECONDS = 10 * 60; // 10 minutos
    public static final int ARMED_DETONATION_SECONDS = 75;    // 75 segundos para detonar
    public static final int DEFUSE_DURATION_SECONDS = 5;      // 5 segundos para desarmar
    public static final int MIN_SPAWN_RADIUS = 150;
    public static final int MAX_SPAWN_RADIUS = 900;
    public static final double MIN_ALTAR_DISTANCE = 220.0;
    public static final double ALTAR_INTERACT_RADIUS = 4.8;

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey bombEventIdKey;
    private final NamespacedKey sabotageHoloKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private UUID currentEventId;
    private World world;

    private BombState bombState = BombState.DROPPED;
    private int eventSecondsRemaining = 0;
    private int detonationSecondsLeft = 0;
    private int compassTickCounter = 0;

    // Locais
    private Location bombSpawnPedestalCenter;
    private Location bombDropLocation;
    private Location altarCenter;

    // Entidades e estado do portador / desarme
    private UUID droppedBombEntityId;
    private UUID bombHologramId;
    private UUID altarHologramId;
    private UUID carrierId;

    private String armedTeamKey;
    private String armedTeamName;
    private String armedTeamTag;
    private NamedTextColor armedTeamColor = NamedTextColor.RED;
    private String armedByPlayerName;

    private UUID defuserId;
    private int defuseSecondsProgress = 0;

    // Restauracao e protecao de blocos
    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedBlocks = new HashSet<>();
    private final Set<Location> altarBlocks = new HashSet<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public SabotageManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.bombEventIdKey = new NamespacedKey(plugin, "sabotage_bomb_event_id");
        this.sabotageHoloKey = new NamespacedKey(plugin, "sabotage_hologram");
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

    public boolean isStartingAsync() {
        return startingAsync;
    }

    public BombState getBombState() {
        return bombState;
    }

    public boolean hasValidTeam(Player player) {
        return player != null && teamManager != null && teamManager.getPlayerTeam(player.getUniqueId()) != null;
    }

    public boolean isCarrier(UUID playerId) {
        return active && bombState == BombState.CARRIED && carrierId != null && carrierId.equals(playerId);
    }

    public boolean isDefuser(UUID playerId) {
        return active && bombState == BombState.ARMED && defuserId != null && defuserId.equals(playerId);
    }

    public boolean isProtectedStructureBlock(Block block) {
        if (!active || block == null) {
            return false;
        }
        return protectedBlocks.contains(normalizeBlockLocation(block.getLocation()));
    }

    public boolean isAltarBlock(Block block) {
        if (!active || block == null) {
            return false;
        }
        return altarBlocks.contains(normalizeBlockLocation(block.getLocation()));
    }

    public boolean isNearAltar(Location loc) {
        if (!active || altarCenter == null || loc == null || !altarCenter.getWorld().equals(loc.getWorld())) {
            return false;
        }
        return altarCenter.clone().add(0.5, 1.0, 0.5).distanceSquared(loc) <= (ALTAR_INTERACT_RADIUS * ALTAR_INTERACT_RADIUS);
    }

    public boolean isBombItem(ItemStack item) {
        if (item == null || item.getType() != Material.TNT || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        String storedId = meta.getPersistentDataContainer().get(bombEventIdKey, PersistentDataType.STRING);
        return storedId != null && !storedId.isBlank();
    }

    public boolean isCurrentEventBombItem(ItemStack item) {
        if (!active || currentEventId == null || !isBombItem(item)) {
            return false;
        }
        String storedId = item.getItemMeta().getPersistentDataContainer().get(bombEventIdKey, PersistentDataType.STRING);
        return currentEventId.toString().equals(storedId);
    }

    public boolean isActiveDroppedBombEntity(UUID entityId) {
        return active && bombState == BombState.DROPPED && droppedBombEntityId != null && droppedBombEntityId.equals(entityId);
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Preparando zonas neutras da Sabotagem...";
        }
        if (!active) {
            return "Nenhum evento Sabotagem ativo no momento.";
        }
        String stateDesc = switch (bombState) {
            case DROPPED -> "Bomba livre em " + formatCoords(bombDropLocation);
            case CARRIED -> {
                Player c = carrierId != null ? Bukkit.getPlayer(carrierId) : null;
                yield "Carregada por " + (c != null ? c.getName() : "Portador");
            }
            case ARMED -> "ARMADA por [" + armedTeamTag + "] — detona em " + detonationSecondsLeft + "s";
        };
        return stateDesc + " | Altar: " + formatCoords(altarCenter) + " | Tempo: " + formatTime(eventSecondsRemaining);
    }

    public boolean startEvent(Location optionalBombLocation) {
        World overworld = (optionalBombLocation != null
                && optionalBombLocation.getWorld() != null
                && optionalBombLocation.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalBombLocation.getWorld()
                : getDefaultOverworld();

        if (overworld == null) {
            return false;
        }

        if (active) {
            stopEvent(false);
        }
        if (startingAsync) {
            return false;
        }

        this.startingAsync = true;
        this.world = overworld;

        if (optionalBombLocation != null) {
            Location fixedBomb = new Location(overworld,
                    optionalBombLocation.getBlockX(),
                    findSafeSurfaceY(overworld, optionalBombLocation.getBlockX(), optionalBombLocation.getBlockZ()),
                    optionalBombLocation.getBlockZ());
            findSafeNeutralLocationAsync(overworld, fixedBomb, 180.0, 0, altarLoc -> {
                this.startingAsync = false;
                if (!plugin.isEnabled()) {
                    return;
                }
                activateEventAt(overworld, fixedBomb, altarLoc);
            });
        } else {
            findSafeNeutralLocationAsync(overworld, null, 0.0, 0, bombLoc -> {
                if (!plugin.isEnabled()) {
                    this.startingAsync = false;
                    return;
                }
                findSafeNeutralLocationAsync(overworld, bombLoc, MIN_ALTAR_DISTANCE, 0, altarLoc -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    activateEventAt(overworld, bombLoc, altarLoc);
                });
            });
        }
        return true;
    }

    private void activateEventAt(World w, Location bombLoc, Location altarLoc) {
        this.world = w;
        this.currentEventId = UUID.randomUUID();
        this.bombSpawnPedestalCenter = normalizeBlockLocation(bombLoc);
        this.bombDropLocation = this.bombSpawnPedestalCenter.clone().add(0.5, 1.35, 0.5);
        this.altarCenter = normalizeBlockLocation(altarLoc);

        this.bombState = BombState.DROPPED;
        this.eventSecondsRemaining = EVENT_DURATION_SECONDS;
        this.detonationSecondsLeft = 0;
        this.compassTickCounter = 0;
        this.carrierId = null;
        this.defuserId = null;
        this.defuseSecondsProgress = 0;
        this.armedTeamKey = null;
        this.armedTeamName = null;
        this.armedTeamTag = null;
        this.armedByPlayerName = null;

        this.originalBlocks.clear();
        this.protectedBlocks.clear();
        this.altarBlocks.clear();
        this.active = true;

        buildBombPedestal(this.bombSpawnPedestalCenter);
        buildDetonationAltar(this.altarCenter, false);
        spawnDroppedBombAt(this.bombDropLocation);
        updateAltarHologram();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 💣 EVENTO SABOTAGEM INICIADO!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🧨 Bomba (Zona Neutra): ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(this.bombSpawnPedestalCenter), NamedTextColor.YELLOW, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" 🔥 Altar de Detonação: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(this.altarCenter), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" ⚔ Pegue a Bomba, leve até o Altar e clique direito para armar!", NamedTextColor.WHITE));
        Bukkit.broadcast(Component.text(" ⭐ Detonar: +" + TeamManager.POINTS_SABOTAGE_DETONATE + " pts | Desarmar: +" + TeamManager.POINTS_SABOTAGE_DEFUSE + " pts", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Sabotagem-Bomba", "B", this.bombSpawnPedestalCenter, XaeroWaypointUtil.COLOR_YELLOW);
        XaeroWaypointUtil.broadcastWaypoint("Sabotagem-Altar", "A", this.altarCenter, XaeroWaypointUtil.COLOR_RED);

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 0.9f, 0.95f);
        }

        updateAllCompasses();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    private void tick() {
        if (!active) {
            return;
        }

        if (bombState == BombState.DROPPED) {
            ensureDroppedBombPresent();
            spawnDroppedBombParticles();
        } else if (bombState == BombState.CARRIED) {
            tickCarrier();
        } else if (bombState == BombState.ARMED) {
            tickArmedBomb();
            if (!active) {
                return;
            }
        }

        // Particulas constantes no Altar
        spawnAltarParticles();
        updateAltarHologram();

        // Contagem de tempo total do evento (com Prorrogacao se a bomba estiver armada)
        if (eventSecondsRemaining > 0) {
            eventSecondsRemaining--;
            if (eventSecondsRemaining == 120 || eventSecondsRemaining == 60) {
                Bukkit.broadcast(Component.text("💣 [Sabotagem] ", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.text("Faltam " + formatTime(eventSecondsRemaining) + " para o fim do evento!", NamedTextColor.YELLOW)));
            }
        } else if (bombState != BombState.ARMED) {
            Bukkit.broadcast(Component.empty());
            Bukkit.broadcast(Component.text("========================================", NamedTextColor.GRAY, TextDecoration.BOLD));
            Bukkit.broadcast(Component.text(" 💣 EVENTO SABOTAGEM ENCERRADO POR TEMPO!", NamedTextColor.YELLOW, TextDecoration.BOLD));
            Bukkit.broadcast(Component.text(" Nenhum time conseguiu detonar ou desarmar a bomba a tempo.", NamedTextColor.GRAY));
            Bukkit.broadcast(Component.text("========================================", NamedTextColor.GRAY, TextDecoration.BOLD));
            Bukkit.broadcast(Component.empty());
            stopEvent(false);
            return;
        }

        updateBossBar();

        compassTickCounter++;
        if (compassTickCounter >= 2) {
            compassTickCounter = 0;
            updateAllCompasses();
        }
    }

    private void tickCarrier() {
        Player carrier = carrierId != null ? Bukkit.getPlayer(carrierId) : null;
        if (carrier == null || !carrier.isOnline() || carrier.isDead()) {
            dropBombAt(bombDropLocation != null ? bombDropLocation : bombSpawnPedestalCenter.clone().add(0.5, 1.35, 0.5),
                    "O portador saiu de combate e a Bomba caiu no chão!");
            return;
        }
        if (!hasValidTeam(carrier)) {
            stripBombFromPlayer(carrier);
            dropBombAt(carrier.getLocation(), carrier.getName() + " ficou sem time e largou a Bomba!");
            return;
        }
        if (!playerHasCurrentBomb(carrier)) {
            dropBombAt(carrier.getLocation(), "A Bomba escapou de " + carrier.getName() + "!");
            return;
        }

        bombDropLocation = carrier.getLocation().clone();
        carrier.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 45, 0, false, false, true));
        carrier.getWorld().spawnParticle(Particle.FLAME, carrier.getLocation().add(0, 1.2, 0), 6, 0.3, 0.4, 0.3, 0.02);

        if (isNearAltar(carrier.getLocation())) {
            carrier.sendActionBar(Component.text("🔥 Você está no Altar! Clique DIREITO no Altar para ARMAR a Bomba!", NamedTextColor.GOLD, TextDecoration.BOLD));
        } else {
            double dist = carrier.getWorld().equals(altarCenter.getWorld())
                    ? carrier.getLocation().distance(altarCenter)
                    : -1;
            String distStr = dist >= 0 ? ((int) Math.round(dist) + "m") : "outra dimensão";
            carrier.sendActionBar(Component.text("💣 Carregando Bomba! Leve até o Altar (" + distStr + ")", NamedTextColor.YELLOW, TextDecoration.BOLD));
        }
    }

    private void tickArmedBomb() {
        // Verifica desarme em andamento
        if (defuserId != null) {
            Player defuser = Bukkit.getPlayer(defuserId);
            Team defuserTeam = defuser != null ? teamManager.getPlayerTeam(defuser.getUniqueId()) : null;
            if (defuser == null || !defuser.isOnline() || defuser.isDead()
                    || defuserTeam == null
                    || defuserTeam.getName().toLowerCase(Locale.ROOT).equals(armedTeamKey)
                    || !isNearAltar(defuser.getLocation())) {
                cancelDefuse("O desarme foi interrompido!");
            } else {
                defuseSecondsProgress++;
                int remaining = Math.max(0, DEFUSE_DURATION_SECONDS - defuseSecondsProgress);
                defuser.sendActionBar(Component.text("🔧 DESARMANDO BOMBA... [" + defuseSecondsProgress + "/" + DEFUSE_DURATION_SECONDS + "s]", NamedTextColor.AQUA, TextDecoration.BOLD));
                world.playSound(altarCenter, Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.BLOCKS, 1.4f, 1.0f + (defuseSecondsProgress * 0.15f));
                world.spawnParticle(Particle.ELECTRIC_SPARK, altarCenter.clone().add(0.5, 1.8, 0.5), 14, 0.4, 0.4, 0.4, 0.05);

                if (remaining <= 0) {
                    completeDefuse(defuser, defuserTeam);
                    return;
                }
            }
        }

        // Contagem regressiva de detonacao
        detonationSecondsLeft--;
        if (isChunkLoaded(altarCenter)) {
            float pitch = detonationSecondsLeft <= 10 ? 1.8f : (detonationSecondsLeft <= 25 ? 1.35f : 0.95f);
            world.playSound(altarCenter, Sound.BLOCK_NOTE_BLOCK_BIT, SoundCategory.BLOCKS, 2.0f, pitch);
            world.spawnParticle(Particle.LAVA, altarCenter.clone().add(0.5, 1.6, 0.5), 8, 0.4, 0.3, 0.4, 0.05);
        }

        if (detonationSecondsLeft == 60 || detonationSecondsLeft == 30 || detonationSecondsLeft == 15 || detonationSecondsLeft == 10 || (detonationSecondsLeft <= 5 && detonationSecondsLeft > 0)) {
            Bukkit.broadcast(Component.text("💣 [Sabotagem] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("A Bomba detona em ", NamedTextColor.YELLOW))
                    .append(Component.text(detonationSecondsLeft + "s", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text("!", NamedTextColor.YELLOW)));
        }

        if (detonationSecondsLeft <= 0) {
            completeDetonation();
        }
    }

    public void handleCarrierPickup(Player player) {
        if (!active || bombState != BombState.DROPPED || player == null || !player.isOnline()) {
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            stripBombFromPlayer(player);
            return;
        }
        if (!playerHasCurrentBomb(player)) {
            return;
        }

        removeDroppedBombEntity();
        removeHologram(bombHologramId);
        bombHologramId = null;

        this.bombState = BombState.CARRIED;
        this.carrierId = player.getUniqueId();
        this.bombDropLocation = player.getLocation().clone();

        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 60, 0, false, false, true));

        Bukkit.broadcast(Component.text("💣 [Sabotagem] ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("[" + team.getTag() + "] ", team.getColor(), TextDecoration.BOLD))
                .append(Component.text(player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" pegou o Núcleo Instável! Impeçam-no de chegar ao Altar em ", NamedTextColor.WHITE))
                .append(Component.text(formatCoords(altarCenter), NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text("!", NamedTextColor.WHITE)));

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.MASTER, 0.35f, 1.4f);
        }

        updateBossBar();
        updateAllCompasses();
    }

    public void handleCarrierLostBomb(Player player, Player killer, boolean quit) {
        if (!active || !isCarrier(player.getUniqueId())) {
            return;
        }
        stripBombFromPlayer(player);
        Location dropLoc = player.getLocation().clone();
        if (dropLoc.getWorld() == null || dropLoc.getWorld().getEnvironment() != World.Environment.NORMAL) {
            dropLoc = bombSpawnPedestalCenter.clone().add(0.5, 1.35, 0.5);
        } else {
            int safeY = Math.max(dropLoc.getWorld().getMinHeight() + 2, dropLoc.getBlockY());
            dropLoc = new Location(dropLoc.getWorld(), dropLoc.getBlockX() + 0.5, safeY + 0.5, dropLoc.getBlockZ() + 0.5);
        }

        String reason = quit
                ? player.getName() + " desconectou e a Bomba caiu no chão!"
                : (killer != null
                        ? killer.getName() + " abateu o portador " + player.getName() + " e derrubou a Bomba!"
                        : player.getName() + " morreu e derrubou a Bomba!");

        dropBombAt(dropLoc, reason);
    }

    private void dropBombAt(Location loc, String broadcastReason) {
        this.carrierId = null;
        this.bombState = BombState.DROPPED;
        this.bombDropLocation = loc.clone();

        spawnDroppedBombAt(this.bombDropLocation);

        Bukkit.broadcast(Component.text("💣 [Sabotagem] ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text(broadcastReason + " Coordenadas: ", NamedTextColor.YELLOW))
                .append(Component.text(formatCoords(this.bombDropLocation), NamedTextColor.AQUA, TextDecoration.BOLD)));

        XaeroWaypointUtil.broadcastWaypoint("Sabotagem-Bomba", "B", this.bombDropLocation, XaeroWaypointUtil.COLOR_YELLOW);
        updateBossBar();
        updateAllCompasses();
    }

    public void handleAltarRightClick(Player player) {
        if (!active || player == null || !player.isOnline()) {
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendActionBar(Component.text("💣 Você precisa pertencer a um time (/team) para participar da Sabotagem!", NamedTextColor.RED));
            return;
        }

        // Caso 1: Portador armando a bomba no Altar
        if (bombState == BombState.CARRIED && isCarrier(player.getUniqueId())) {
            armBomb(player, team);
            return;
        }

        // Caso 2: Inimigo tentando desarmar a bomba armada
        if (bombState == BombState.ARMED) {
            String teamKey = team.getName().toLowerCase(Locale.ROOT);
            if (teamKey.equals(armedTeamKey)) {
                player.sendActionBar(Component.text("🛡 Proteja o Altar! Sua equipe armou esta bomba (" + detonationSecondsLeft + "s)!", NamedTextColor.GREEN));
                return;
            }
            if (defuserId != null && defuserId.equals(player.getUniqueId())) {
                player.sendActionBar(Component.text("🔧 Continuando desarme... Fique próximo e sem levar dano!", NamedTextColor.AQUA));
                return;
            }
            if (defuserId != null) {
                Player currentDefuser = Bukkit.getPlayer(defuserId);
                if (currentDefuser != null && currentDefuser.isOnline() && !currentDefuser.isDead()) {
                    player.sendActionBar(Component.text("🔧 " + currentDefuser.getName() + " já está desarmando a bomba!", NamedTextColor.YELLOW));
                    return;
                }
            }
            startDefuse(player, team);
            return;
        }

        // Caso 3: Bomba ainda nao esta aqui
        player.sendActionBar(Component.text("🔥 Este é o Altar de Detonação! Traga o Núcleo Instável (Bomba) até aqui!", NamedTextColor.YELLOW));
    }

    private void armBomb(Player planter, Team team) {
        stripBombFromPlayer(planter);
        planter.removePotionEffect(PotionEffectType.GLOWING);

        this.carrierId = null;
        this.bombState = BombState.ARMED;
        this.detonationSecondsLeft = ARMED_DETONATION_SECONDS;
        this.armedTeamKey = team.getName().toLowerCase(Locale.ROOT);
        this.armedTeamName = team.getName();
        this.armedTeamTag = team.getTag();
        this.armedTeamColor = team.getColor();
        this.armedByPlayerName = planter.getName();
        this.defuserId = null;
        this.defuseSecondsProgress = 0;

        // Atualiza centro do Altar para TNT armada
        Block core = altarCenter.clone().add(0, 1, 0).getBlock();
        core.setType(Material.TNT, false);
        updateAltarHologram();

        world.strikeLightningEffect(altarCenter.clone().add(0.5, 1.0, 0.5));
        world.spawnParticle(Particle.EXPLOSION, altarCenter.clone().add(0.5, 1.5, 0.5), 10, 0.8, 0.8, 0.8, 0.05);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ⚠ BOMBA ARMADA NO ALTAR DE DETONAÇÃO!", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏴 Plantada por: ", NamedTextColor.GRAY)
                .append(Component.text("[" + team.getTag() + "] " + planter.getName(), team.getColor(), TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" 📍 Altar: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(altarCenter), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" ⏳ Detonação em " + ARMED_DETONATION_SECONDS + " segundos! Inimigos: clique direito no Altar para desarmar (5s)!", NamedTextColor.YELLOW));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("BOMBA-ARMADA", "!", altarCenter, XaeroWaypointUtil.COLOR_DARK_RED);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.MASTER, 0.7f, 0.85f);
        }

        updateBossBar();
        updateAllCompasses();
    }

    private void startDefuse(Player defuser, Team team) {
        this.defuserId = defuser.getUniqueId();
        this.defuseSecondsProgress = 0;

        defuser.sendActionBar(Component.text("🔧 Desarme iniciado! Permaneça perto do Altar sem tomar dano por " + DEFUSE_DURATION_SECONDS + "s!", NamedTextColor.AQUA, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("🔧 [Sabotagem] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(Component.text("[" + team.getTag() + "] " + defuser.getName(), team.getColor(), TextDecoration.BOLD))
                .append(Component.text(" começou a DESARMAR a Bomba no Altar!", NamedTextColor.YELLOW)));

        world.playSound(altarCenter, Sound.BLOCK_IRON_TRAPDOOR_OPEN, SoundCategory.BLOCKS, 1.6f, 1.2f);
        updateBossBar();
    }

    public void handleDefuserDamaged(Player player) {
        if (!isDefuser(player.getUniqueId())) {
            return;
        }
        cancelDefuse("🔧 " + player.getName() + " tomou dano e teve o desarme interrompido!");
    }

    private void cancelDefuse(String notice) {
        if (defuserId != null) {
            Player prev = Bukkit.getPlayer(defuserId);
            if (prev != null && prev.isOnline()) {
                prev.sendActionBar(Component.text("✖ Desarme interrompido!", NamedTextColor.RED, TextDecoration.BOLD));
                prev.playSound(prev.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.PLAYERS, 1.0f, 0.8f);
            }
        }
        defuserId = null;
        defuseSecondsProgress = 0;
        if (notice != null && !notice.isBlank()) {
            Bukkit.broadcast(Component.text("💣 [Sabotagem] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text(notice, NamedTextColor.YELLOW)));
        }
        updateBossBar();
    }

    private void completeDefuse(Player defuser, Team defuserTeam) {
        teamManager.awardTeamPoints(defuserTeam, TeamManager.POINTS_SABOTAGE_DEFUSE, "Desarmou a Bomba na Sabotagem");

        if (isChunkLoaded(altarCenter)) {
            world.playSound(altarCenter, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 1.6f, 1.2f);
            world.spawnParticle(Particle.TOTEM_OF_UNDYING, altarCenter.clone().add(0.5, 1.5, 0.5), 45, 0.8, 0.9, 0.8, 0.15);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.AQUA, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🔧 BOMBA DESARMADA COM SUCESSO!", NamedTextColor.GREEN, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏆 Time vencedor: ", NamedTextColor.GRAY)
                .append(Component.text("[" + defuserTeam.getTag() + "] " + defuserTeam.getName(), defuserTeam.getColor(), TextDecoration.BOLD))
                .append(Component.text(" (por " + defuser.getName() + ")", NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.text(" ⭐ Recompensa: +" + TeamManager.POINTS_SABOTAGE_DEFUSE + " pontos para o time!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.AQUA, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER, 0.9f, 1.1f);
        }

        stopEvent(false);
    }

    private void completeDetonation() {
        Team winner = armedTeamKey != null ? teamManager.getTeamByName(armedTeamKey) : null;
        if (winner == null && armedTeamName != null) {
            winner = teamManager.getTeamByName(armedTeamName);
        }
        if (winner != null) {
            teamManager.awardTeamPoints(winner, TeamManager.POINTS_SABOTAGE_DETONATE, "Detonou o Altar na Sabotagem");
        }

        if (isChunkLoaded(altarCenter)) {
            Location blastLoc = altarCenter.clone().add(0.5, 1.5, 0.5);
            world.strikeLightningEffect(blastLoc);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, blastLoc, 6, 2.0, 1.5, 2.0, 0.1);
            world.spawnParticle(Particle.FLAME, blastLoc, 80, 2.5, 2.0, 2.5, 0.15);
            world.playSound(blastLoc, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 4.0f, 0.6f);
        }

        String winnerLabel = winner != null
                ? "[" + winner.getTag() + "] " + winner.getName()
                : (armedTeamTag != null ? "[" + armedTeamTag + "] " + armedTeamName : "Desconhecido");
        NamedTextColor winColor = winner != null ? winner.getColor() : armedTeamColor;

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 💥 BOOOOM! O ALTAR FOI DETONADO!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏆 Time vencedor: ", NamedTextColor.GRAY)
                .append(Component.text(winnerLabel, winColor, TextDecoration.BOLD))
                .append(Component.text(" (plantada por " + armedByPlayerName + ")", NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.text(" ⭐ Recompensa: +" + TeamManager.POINTS_SABOTAGE_DETONATE + " pontos para o time!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 0.9f, 0.7f);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 0.8f, 1.0f);
        }

        stopEvent(false);
    }

    public void stopEvent(boolean announceCancel) {
        if (!active && !startingAsync) {
            return;
        }
        this.active = false;
        this.startingAsync = false;

        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }

        removeDroppedBombEntity();
        removeHologram(bombHologramId);
        removeHologram(altarHologramId);
        bombHologramId = null;
        altarHologramId = null;

        for (Player p : Bukkit.getOnlinePlayers()) {
            stripBombFromPlayer(p);
            if (bossBar != null) {
                p.hideBossBar(bossBar);
            }
        }
        bossBar = null;

        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.SABOTAGE);
        }

        restoreAllBlocksSafely();

        this.carrierId = null;
        this.defuserId = null;
        this.defuseSecondsProgress = 0;
        this.armedTeamKey = null;
        this.currentEventId = null;

        if (announceCancel) {
            Bukkit.broadcast(Component.text("💣 [Sabotagem] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("O evento Sabotagem foi encerrado por um administrador.", NamedTextColor.YELLOW)));
        }
    }

    public void shutdown() {
        stopEvent(false);
    }

    public void handlePlayerJoin(Player player) {
        if (!active) {
            stripBombFromPlayer(player);
            return;
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
        if (carrierId == null || !carrierId.equals(player.getUniqueId())) {
            stripBombFromPlayer(player);
        }
        updateCompassForPlayer(player);
    }

    // =========================================================================
    // ITEM DA BOMBA E ENTIDADE DROPPED
    // =========================================================================

    public ItemStack createBombItem() {
        ItemStack stack = new ItemStack(Material.TNT, 1);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("💣 Núcleo Instável (Bomba)", NamedTextColor.RED, TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text("Item exclusivo do evento Sabotagem!", NamedTextColor.GRAY)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.empty(),
                    Component.text("• Leve até o Altar de Detonação", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("• Clique DIREITO no Altar para armar!", NamedTextColor.GOLD)
                            .decoration(TextDecoration.ITALIC, false)
            ));
            meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            if (currentEventId != null) {
                meta.getPersistentDataContainer().set(bombEventIdKey, PersistentDataType.STRING, currentEventId.toString());
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void spawnDroppedBombAt(Location loc) {
        removeDroppedBombEntity();
        removeHologram(bombHologramId);
        bombHologramId = null;

        if (loc == null || loc.getWorld() == null) {
            return;
        }
        World w = loc.getWorld();
        if (!isChunkLoaded(loc)) {
            w.getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
        }

        Item dropped = w.dropItem(loc, createBombItem());
        dropped.setVelocity(new Vector(0, 0, 0));
        dropped.setInvulnerable(true);
        dropped.setUnlimitedLifetime(true);
        dropped.setGlowing(true);
        dropped.setPickupDelay(15);
        dropped.setPersistent(false);
        this.droppedBombEntityId = dropped.getUniqueId();

        Location holoLoc = loc.clone().add(0, 1.15, 0);
        TextDisplay holo = w.spawn(holoLoc, TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setSeeThrough(true);
            td.setPersistent(false);
            td.setBackgroundColor(Color.fromARGB(170, 40, 10, 10));
            td.getPersistentDataContainer().set(sabotageHoloKey, PersistentDataType.BYTE, (byte) 1);
            td.text(Component.text("💣 NÚCLEO INSTÁVEL (BOMBA)", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Pegue e leve até o Altar de Detonação!", NamedTextColor.YELLOW)));
        });
        this.bombHologramId = holo.getUniqueId();
    }

    private void ensureDroppedBombPresent() {
        if (bombDropLocation == null || !isChunkEntitiesReady(bombDropLocation)) {
            return;
        }
        Entity existing = droppedBombEntityId != null ? Bukkit.getEntity(droppedBombEntityId) : null;
        if (!(existing instanceof Item item) || !item.isValid() || item.isDead()) {
            spawnDroppedBombAt(bombDropLocation);
        } else {
            bombDropLocation = item.getLocation().clone();
            Entity holo = bombHologramId != null ? Bukkit.getEntity(bombHologramId) : null;
            if (holo instanceof TextDisplay td && td.isValid()) {
                td.teleport(bombDropLocation.clone().add(0, 1.15, 0));
            }
        }
    }

    private void removeDroppedBombEntity() {
        if (droppedBombEntityId != null) {
            Entity e = Bukkit.getEntity(droppedBombEntityId);
            if (e != null) {
                e.remove();
            }
            droppedBombEntityId = null;
        }
    }

    public boolean playerHasCurrentBomb(Player player) {
        if (player == null) {
            return false;
        }
        for (ItemStack item : player.getInventory().getContents()) {
            if (isCurrentEventBombItem(item)) {
                return true;
            }
        }
        return isCurrentEventBombItem(player.getItemOnCursor());
    }

    public void stripBombFromPlayer(Player player) {
        if (player == null) {
            return;
        }
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (isBombItem(inv.getItem(i))) {
                inv.setItem(i, null);
            }
        }
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(inv, this::isBombItem);

        ItemStack cursor = player.getItemOnCursor();
        if (isBombItem(cursor)) {
            player.setItemOnCursor(null);
        } else if (EventItemProtectionUtil.stripMatchingFromBundleStack(cursor, this::isBombItem)) {
            player.setItemOnCursor(cursor);
        }

        Inventory top = player.getOpenInventory().getTopInventory();
        for (int i = 0; i < top.getSize(); i++) {
            if (isBombItem(top.getItem(i))) {
                top.setItem(i, null);
            }
        }
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(top, this::isBombItem);
    }

    // =========================================================================
    // ESTRUTURAS (PEDESTAL DA BOMBA E ALTAR DE DETONACAO)
    // =========================================================================

    private void buildBombPedestal(Location center) {
        World w = center.getWorld();
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Block base = w.getBlockAt(cx + dx, cy, cz + dz);
                Material mat = (dx == 0 && dz == 0) ? Material.CRYING_OBSIDIAN : Material.POLISHED_BLACKSTONE;
                setEventBlock(base, mat, false);
                Block above = w.getBlockAt(cx + dx, cy + 1, cz + dz);
                if (!above.getType().isAir()) {
                    setEventBlock(above, Material.AIR, false);
                }
            }
        }
    }

    private void buildDetonationAltar(Location center, boolean armed) {
        World w = center.getWorld();
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        // Plataforma 5x5 + limpeza de 3 blocos acima
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Block floor = w.getBlockAt(cx + dx, cy, cz + dz);
                boolean isBorder = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                boolean isCorner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                Material floorMat;
                if (isCorner) {
                    floorMat = Material.GILDED_BLACKSTONE;
                } else if (isBorder) {
                    floorMat = Material.OBSIDIAN;
                } else if (dx == 0 && dz == 0) {
                    floorMat = Material.CRYING_OBSIDIAN;
                } else {
                    floorMat = Material.POLISHED_BLACKSTONE_BRICKS;
                }
                setEventBlock(floor, floorMat, true);

                for (int dy = 1; dy <= 3; dy++) {
                    Block above = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!above.getType().isAir()) {
                        setEventBlock(above, Material.AIR, true);
                    }
                }
            }
        }

        // 4 Pilares nos cantos
        int[][] corners = {{-2, -2}, {-2, 2}, {2, -2}, {2, 2}};
        for (int[] c : corners) {
            setEventBlock(w.getBlockAt(cx + c[0], cy + 1, cz + c[1]), Material.OBSIDIAN, true);
            setEventBlock(w.getBlockAt(cx + c[0], cy + 2, cz + c[1]), Material.CRYING_OBSIDIAN, true);
            setEventBlock(w.getBlockAt(cx + c[0], cy + 3, cz + c[1]), Material.GLOWSTONE, true);
        }

        // Nucleo central do Altar
        setEventBlock(w.getBlockAt(cx, cy + 1, cz), armed ? Material.TNT : Material.REDSTONE_BLOCK, true);
    }

    private void setEventBlock(Block b, Material mat, boolean isAltar) {
        if (!canModifyBlock(b)) {
            return;
        }
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedBlocks.add(norm);
        if (isAltar) {
            altarBlocks.add(norm);
        }
        b.setType(mat, false);
    }

    private boolean canModifyBlock(Block b) {
        Material type = b.getType();
        if (type == Material.BEDROCK || type == Material.BARRIER || type == Material.END_PORTAL_FRAME
                || type == Material.END_PORTAL || type == Material.NETHER_PORTAL) {
            return false;
        }
        return !(b.getState() instanceof TileState);
    }

    private void restoreAllBlocksSafely() {
        if (originalBlocks.isEmpty()) {
            return;
        }

        // Eleva jogadores que possam estar dentro dos blocos que serao restaurados
        if (world != null) {
            for (Player p : world.getPlayers()) {
                Location pl = p.getLocation();
                boolean insideBomb = bombSpawnPedestalCenter != null && pl.distanceSquared(bombSpawnPedestalCenter) <= 25.0;
                boolean insideAltar = altarCenter != null && pl.distanceSquared(altarCenter) <= 49.0;
                if (insideBomb || insideAltar) {
                    int safeY = Math.max(pl.getBlockY(), findSafeSurfaceY(world, pl.getBlockX(), pl.getBlockZ())) + 2;
                    Location safe = new Location(world, pl.getX(), safeY, pl.getZ(), pl.getYaw(), pl.getPitch());
                    p.teleport(safe);
                }
            }
        }

        for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
            Location loc = entry.getKey();
            if (loc.getWorld() != null) {
                loc.getBlock().setBlockData(entry.getValue(), false);
            }
        }
        originalBlocks.clear();
        protectedBlocks.clear();
        altarBlocks.clear();
    }

    // =========================================================================
    // HOLOGRAMAS, PARTICULAS, BOSSBAR E BUSSOLAS
    // =========================================================================

    private void updateAltarHologram() {
        if (altarCenter == null || !isChunkEntitiesReady(altarCenter)) {
            return;
        }
        Location holoLoc = altarCenter.clone().add(0.5, 2.75, 0.5);
        TextDisplay holo = null;
        if (altarHologramId != null) {
            Entity e = Bukkit.getEntity(altarHologramId);
            if (e instanceof TextDisplay td && td.isValid()) {
                holo = td;
            }
        }
        if (holo == null) {
            holo = world.spawn(holoLoc, TextDisplay.class, td -> {
                td.setBillboard(Display.Billboard.CENTER);
                td.setShadowed(true);
                td.setSeeThrough(true);
                td.setPersistent(false);
                td.setBackgroundColor(Color.fromARGB(170, 20, 10, 20));
                td.getPersistentDataContainer().set(sabotageHoloKey, PersistentDataType.BYTE, (byte) 1);
            });
            altarHologramId = holo.getUniqueId();
        }

        if (bombState == BombState.ARMED) {
            Component text = Component.text("💣 BOMBA ARMADA [" + armedTeamTag + "]", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("⏳ Detona em: ", NamedTextColor.GRAY))
                    .append(Component.text(formatTime(detonationSecondsLeft), NamedTextColor.YELLOW, TextDecoration.BOLD));
            if (defuserId != null) {
                text = text.append(Component.newline())
                        .append(Component.text("🔧 DESARMANDO (" + defuseSecondsProgress + "/" + DEFUSE_DURATION_SECONDS + "s)", NamedTextColor.AQUA, TextDecoration.BOLD));
            } else {
                text = text.append(Component.newline())
                        .append(Component.text("Inimigos: Clique Direito para desarmar (5s)", NamedTextColor.WHITE));
            }
            holo.text(text);
        } else {
            holo.text(Component.text("🔥 ALTAR DE DETONAÇÃO", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Traga o Núcleo Instável e clique direito!", NamedTextColor.YELLOW)));
        }
    }

    private void spawnDroppedBombParticles() {
        if (bombDropLocation != null && isChunkLoaded(bombDropLocation)) {
            bombDropLocation.getWorld().spawnParticle(Particle.FLAME, bombDropLocation.clone().add(0, 0.3, 0), 6, 0.25, 0.25, 0.25, 0.02);
            bombDropLocation.getWorld().spawnParticle(Particle.SMOKE, bombDropLocation.clone().add(0, 0.5, 0), 4, 0.15, 0.25, 0.15, 0.01);
        }
    }

    private void spawnAltarParticles() {
        if (altarCenter == null || !isChunkLoaded(altarCenter)) {
            return;
        }
        Location pLoc = altarCenter.clone().add(0.5, 1.6, 0.5);
        if (bombState == BombState.ARMED) {
            world.spawnParticle(Particle.FLAME, pLoc, 10, 0.5, 0.5, 0.5, 0.03);
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pLoc.clone().add(0, 0.6, 0), 4, 0.2, 0.4, 0.2, 0.01);
        } else {
            world.spawnParticle(Particle.PORTAL, pLoc, 10, 0.6, 0.6, 0.6, 0.05);
        }
    }

    private void updateBossBar() {
        if (bossBar == null) {
            return;
        }
        bossBar.name(buildBossBarTitle());
        if (bombState == BombState.ARMED) {
            bossBar.color(defuserId != null ? BossBar.Color.BLUE : BossBar.Color.RED);
            float progress = Math.max(0.0f, Math.min(1.0f, (float) detonationSecondsLeft / (float) ARMED_DETONATION_SECONDS));
            bossBar.progress(progress);
        } else {
            bossBar.color(bombState == BombState.CARRIED ? BossBar.Color.PURPLE : BossBar.Color.YELLOW);
            float progress = Math.max(0.0f, Math.min(1.0f, (float) eventSecondsRemaining / (float) EVENT_DURATION_SECONDS));
            bossBar.progress(progress);
        }
    }

    private Component buildBossBarTitle() {
        if (bombState == BombState.ARMED) {
            String defuseTag = defuserId != null ? " | 🔧 DESARMANDO " + defuseSecondsProgress + "/" + DEFUSE_DURATION_SECONDS + "s" : "";
            return Component.text("💣 SABOTAGEM: BOMBA ARMADA [" + armedTeamTag + "] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("| 💥 " + formatTime(detonationSecondsLeft), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(defuseTag, NamedTextColor.AQUA, TextDecoration.BOLD));
        }
        if (bombState == BombState.CARRIED) {
            Player carrier = carrierId != null ? Bukkit.getPlayer(carrierId) : null;
            Team t = carrier != null ? teamManager.getPlayerTeam(carrier.getUniqueId()) : null;
            String who = carrier != null ? ((t != null ? "[" + t.getTag() + "] " : "") + carrier.getName()) : "Portador";
            return Component.text("💣 SABOTAGEM: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Portador: " + who + " ", NamedTextColor.YELLOW))
                    .append(Component.text("| ⏳ " + formatTime(eventSecondsRemaining), NamedTextColor.WHITE));
        }
        return Component.text("💣 SABOTAGEM: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("Bomba Livre! ", NamedTextColor.YELLOW))
                .append(Component.text("| ⏳ " + formatTime(eventSecondsRemaining), NamedTextColor.WHITE));
    }

    private void updateAllCompasses() {
        if (compassManager == null || !active) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            updateCompassForPlayer(p);
        }
    }

    private void updateCompassForPlayer(Player player) {
        if (compassManager == null || !active || player == null || !player.isOnline()) {
            return;
        }
        if (bombState == BombState.ARMED) {
            compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.SABOTAGE, altarCenter, "Altar (Bomba Armada " + detonationSecondsLeft + "s)");
            return;
        }
        if (bombState == BombState.CARRIED) {
            Player carrier = carrierId != null ? Bukkit.getPlayer(carrierId) : null;
            Team carrierTeam = carrier != null ? teamManager.getPlayerTeam(carrier.getUniqueId()) : null;
            Team playerTeam = teamManager.getPlayerTeam(player.getUniqueId());
            boolean sameTeam = carrierTeam != null && playerTeam != null
                    && carrierTeam.getName().equalsIgnoreCase(playerTeam.getName());
            if (sameTeam) {
                compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.SABOTAGE, altarCenter, "Altar de Detonação");
            } else if (carrier != null && carrier.isOnline()) {
                compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.SABOTAGE, carrier.getLocation(), "Portador: " + carrier.getName());
            } else {
                compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.SABOTAGE, altarCenter, "Altar de Detonação");
            }
            return;
        }
        Location target = bombDropLocation != null ? bombDropLocation : bombSpawnPedestalCenter;
        compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.SABOTAGE, target, "Bomba (Zona Neutra)");
    }

    // =========================================================================
    // BUSCA ASSINCRONA DE ZONAS NEUTRAS SEGURAS (ZERO LAG NO TERRALITH)
    // =========================================================================

    private void findSafeNeutralLocationAsync(World w, Location avoidPoint, double minDistFromAvoid, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) {
            return;
        }
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        int x = spawn.getBlockX() + (avoidPoint == null ? 240 : -240);
        int z = spawn.getBlockZ() + (avoidPoint == null ? 180 : -180);

        if (attempt < 25) {
            for (int tries = 0; tries < 30; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(MIN_SPAWN_RADIUS, MAX_SPAWN_RADIUS);
                int candX = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int candZ = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);

                if (isLocationUnsafe(w, candX, candZ)) {
                    continue;
                }
                if (avoidPoint != null && Math.hypot(candX - avoidPoint.getBlockX(), candZ - avoidPoint.getBlockZ()) < minDistFromAvoid) {
                    continue;
                }
                x = candX;
                z = candZ;
                break;
            }
        }

        final int fx = x;
        final int fz = z;
        w.getChunkAtAsync(fx >> 4, fz >> 4).thenAccept(chunk -> {
            if (!plugin.isEnabled()) {
                return;
            }
            int y = findSafeSurfaceY(w, fx, fz);
            Block ground = w.getBlockAt(fx, y, fz);
            boolean invalid = ground.getType() == Material.LAVA
                    || (attempt < 15 && ground.isLiquid())
                    || hasNearbyTileEntities(w, fx, y, fz);
            if (invalid && attempt < 25) {
                findSafeNeutralLocationAsync(w, avoidPoint, minDistFromAvoid, attempt + 1, callback);
                return;
            }
            callback.accept(new Location(w, fx, y, fz));
        });
    }

    private boolean isLocationUnsafe(World w, int x, int z) {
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

    private boolean hasNearbyTileEntities(World w, int cx, int cy, int cz) {
        for (int dx = -3; dx <= 3; dx += 2) {
            for (int dz = -3; dz <= 3; dz += 2) {
                for (int dy = -1; dy <= 3; dy++) {
                    if (w.getBlockAt(cx + dx, cy + dy, cz + dz).getState() instanceof TileState) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public Location computeLocationInFrontOf(Player player) {
        World w = player.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) {
            return null;
        }
        Vector dir = player.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.001) {
            dir = new Vector(0, 0, 1);
        } else {
            dir.normalize().multiply(6.0);
        }
        int x = player.getLocation().getBlockX() + (int) Math.round(dir.getX());
        int z = player.getLocation().getBlockZ() + (int) Math.round(dir.getZ());
        int y = findSafeSurfaceY(w, x, z);
        return new Location(w, x, y, z);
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

    private void removeHologram(UUID id) {
        if (id == null) {
            return;
        }
        Entity e = Bukkit.getEntity(id);
        if (e != null) {
            e.remove();
        }
    }

    private boolean isChunkLoaded(Location loc) {
        return loc != null && loc.getWorld() != null && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
    }

    private boolean isChunkEntitiesReady(Location loc) {
        if (!isChunkLoaded(loc)) {
            return false;
        }
        return loc.getWorld().getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).isEntitiesLoaded();
    }

    private static Location normalizeBlockLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        return new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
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
