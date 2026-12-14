package com.eduardo.teams.ctf;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.base.BaseManager.TeamBase;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.EventItemProtectionUtil;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Gerencia o evento Capture The Flag (/capturetheflag <time>).
 * - O ADM escolhe um time que possui base criada (/base criar).
 * - A bandeira nasce no pedestal da base do time defensor; todas as outras equipes disputam para rouba-la.
 * - Todos recebem uma bussola apontando para a base do time defensor (clique direito alterna para o portador/bandeira caida).
 * - Atacante precisa levar a bandeira a 200 blocos horizontais de distancia do local onde ela foi colocada (+100 pts e vitoria imediata),
 *   sem poder usar Elytra, Foguetes, Ender Pearl, Chorus Fruit, Bifrost, Portais, Wind Charge, Riptide ou montarias.
 * - Se o time defensor matar o portador e levar a bandeira de volta ao pedestal original, ela retorna e a defesa continua.
 * - Duracao padrao: 1 hora (3600 segundos). Se a defesa segurar ate o fim, ganha +200 pontos.
 */
public class CtfManager {

    public static final int POINTS_CAPTURE_FLAG = 200;
    public static final int POINTS_DEFEND_FLAG = 300;
    public static final int DEFAULT_DURATION_SECONDS = 3600; // 1 hora
    public static final int DROPPED_FLAG_RETURN_SECONDS = 60;
    public static final double CAPTURE_ESCAPE_DISTANCE = 200.0;
    public static final double RETURN_TO_PEDESTAL_RADIUS = 4.5;

    public enum FlagStatus {
        AT_BASE,
        CARRIED,
        DROPPED,
        CAPTURED
    }

    public static class TeamFlag {
        private final String teamKey;
        private final String teamName;
        private final Material bannerMaterial;
        private final Location flagBlockLocation;
        private final Location supportBlockLocation;
        private BlockData originalFlagBlockData;
        private BlockData originalSupportBlockData;
        private boolean modifiedSupportBlock;

        private FlagStatus status = FlagStatus.AT_BASE;
        private UUID carrierId;
        private String carrierName;
        private String carrierTeamName;
        private boolean pickedUpInsideOwnBase = false;

        private UUID droppedItemEntityId;
        private Location droppedLocation;
        private int droppedRemainingSeconds;

        private String capturedByTeamName;
        private String capturedByPlayerName;

        private UUID hologramEntityId;

        public TeamFlag(String teamKey, String teamName, Material bannerMaterial,
                        Location flagBlockLocation, Location supportBlockLocation) {
            this.teamKey = teamKey.toLowerCase(Locale.ROOT);
            this.teamName = teamName;
            this.bannerMaterial = bannerMaterial;
            this.flagBlockLocation = flagBlockLocation;
            this.supportBlockLocation = supportBlockLocation;
        }

        public String getTeamKey() {
            return teamKey;
        }

        public String getTeamName() {
            return teamName;
        }

        public Material getBannerMaterial() {
            return bannerMaterial;
        }

        public Location getFlagBlockLocation() {
            return flagBlockLocation;
        }

        public Location getSupportBlockLocation() {
            return supportBlockLocation;
        }

        public FlagStatus getStatus() {
            return status;
        }

        public UUID getCarrierId() {
            return carrierId;
        }

        public String getCarrierName() {
            return carrierName;
        }

        public String getCarrierTeamName() {
            return carrierTeamName;
        }

        public UUID getDroppedItemEntityId() {
            return droppedItemEntityId;
        }

        public Location getDroppedLocation() {
            return droppedLocation;
        }

        public int getDroppedRemainingSeconds() {
            return droppedRemainingSeconds;
        }

        public String getCapturedByTeamName() {
            return capturedByTeamName;
        }

        public String getCapturedByPlayerName() {
            return capturedByPlayerName;
        }
    }

    public record CtfCompassTarget(String label, NamedTextColor color, Location location) {}

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final BaseManager baseManager;
    private final NamespacedKey ctfFlagKey;
    private EventCompassManager compassManager;

    private final Map<String, TeamFlag> flagsByTeamKey = new LinkedHashMap<>();
    private final Map<UUID, Integer> playerCompassTargetIndex = new HashMap<>();
    private final Map<UUID, Long> compassActionBarUntil = new HashMap<>();
    private final Map<NamedTextColor, Particle.DustOptions> baseDustCache = new HashMap<>();
    private final Map<NamedTextColor, Particle.DustOptions> carrierDustCache = new HashMap<>();
    private final Map<NamedTextColor, Particle.DustOptions> droppedDustCache = new HashMap<>();
    private String defendingTeamKey = null;
    private boolean active = false;
    private int totalDurationSeconds = DEFAULT_DURATION_SECONDS;
    private int remainingSeconds = 0;
    private int compassSyncTick = 0;
    private BukkitTask tickTask;
    private BossBar bossBar;

    public CtfManager(TeamsPlugin plugin, TeamManager teamManager, BaseManager baseManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.baseManager = baseManager;
        this.ctfFlagKey = new NamespacedKey(plugin, "ctf_flag_team");
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public EventCompassManager getCompassManager() {
        return compassManager;
    }

    public boolean isActive() {
        return active;
    }

    public int getRemainingSeconds() {
        return remainingSeconds;
    }

    public Collection<TeamFlag> getAllFlags() {
        return Collections.unmodifiableCollection(flagsByTeamKey.values());
    }

    public TeamFlag getFlagByTeam(String teamName) {
        if (teamName == null) {
            return null;
        }
        return flagsByTeamKey.get(teamName.toLowerCase(Locale.ROOT));
    }

    public TeamFlag getPrimaryFlag() {
        if (defendingTeamKey != null && flagsByTeamKey.containsKey(defendingTeamKey)) {
            return flagsByTeamKey.get(defendingTeamKey);
        }
        for (TeamFlag flag : flagsByTeamKey.values()) {
            return flag;
        }
        return null;
    }

    public List<String> getTeamsWithBases() {
        List<String> names = new ArrayList<>();
        for (TeamBase base : baseManager.getAllBases()) {
            Team team = teamManager.getTeamByName(base.getTeamKey());
            if (team == null) {
                team = teamManager.getTeamByName(base.getTeamDisplayName());
            }
            if (team != null && Bukkit.getWorld(base.getWorldName()) != null) {
                names.add(team.getName());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    public double getHorizontalDistanceFromOrigin(Location origin, Location target) {
        if (origin == null || target == null || origin.getWorld() == null || target.getWorld() == null) {
            return 0.0;
        }
        if (!origin.getWorld().equals(target.getWorld())) {
            return 0.0;
        }
        double dx = target.getX() - (origin.getBlockX() + 0.5);
        double dz = target.getZ() - (origin.getBlockZ() + 0.5);
        return Math.hypot(dx, dz);
    }

    public double getFlagDistanceFromOrigin(TeamFlag flag) {
        if (flag == null) {
            return 0.0;
        }
        return switch (flag.getStatus()) {
            case AT_BASE -> 0.0;
            case CAPTURED -> CAPTURE_ESCAPE_DISTANCE;
            case CARRIED -> {
                Player carrier = flag.getCarrierId() != null ? Bukkit.getPlayer(flag.getCarrierId()) : null;
                if (carrier == null || !carrier.isOnline()) {
                    yield 0.0;
                }
                yield getHorizontalDistanceFromOrigin(flag.getFlagBlockLocation(), carrier.getLocation());
            }
            case DROPPED -> {
                Location dLoc = flag.getDroppedLocation();
                if (flag.getDroppedItemEntityId() != null) {
                    Entity ent = Bukkit.getEntity(flag.getDroppedItemEntityId());
                    if (ent != null && ent.isValid()) {
                        dLoc = ent.getLocation();
                    }
                }
                yield getHorizontalDistanceFromOrigin(flag.getFlagBlockLocation(), dLoc);
            }
        };
    }

    public int getFlagDistanceBlocks(TeamFlag flag) {
        return Math.max(0, (int) Math.floor(getFlagDistanceFromOrigin(flag)));
    }

    /**
     * Inicia o evento Capture The Flag posicionando a bandeira na base do time defensor escolhido.
     */
    public boolean startEvent(String targetTeamName, int durationSeconds, org.bukkit.command.CommandSender initiator) {
        if (active) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🚩 O evento Capture The Flag já está em andamento! Use /capturetheflag parar ou /capturetheflag status.", NamedTextColor.RED));
            }
            return false;
        }

        if (targetTeamName == null || targetTeamName.isBlank()) {
            if (initiator != null) {
                List<String> validTeams = getTeamsWithBases();
                String available = validTeams.isEmpty() ? "(nenhum time tem base criada)" : String.join(", ", validTeams);
                initiator.sendMessage(Component.text("🚩 Informe o nome do time defensor! Uso: /capturetheflag <nomedotime>", NamedTextColor.RED));
                initiator.sendMessage(Component.text(" • Times com base criada: ", NamedTextColor.GRAY)
                        .append(Component.text(available, NamedTextColor.YELLOW)));
            }
            return false;
        }

        Team targetTeam = teamManager.getTeamByName(targetTeamName.trim());
        if (targetTeam == null) {
            if (initiator != null) {
                List<String> validTeams = getTeamsWithBases();
                String available = validTeams.isEmpty() ? "(nenhum)" : String.join(", ", validTeams);
                initiator.sendMessage(Component.text("🚩 Time \"" + targetTeamName + "\" não encontrado! Times com base criada: " + available, NamedTextColor.RED));
            }
            return false;
        }

        TeamBase base = baseManager.getBaseByTeam(targetTeam.getName());
        if (base == null) {
            if (initiator != null) {
                List<String> validTeams = getTeamsWithBases();
                String available = validTeams.isEmpty() ? "(nenhum)" : String.join(", ", validTeams);
                initiator.sendMessage(Component.text("🚩 O time " + targetTeam.getName() + " ainda não possui base criada (/base criar)!", NamedTextColor.RED));
                initiator.sendMessage(Component.text(" • Times com base criada: ", NamedTextColor.GRAY)
                        .append(Component.text(available, NamedTextColor.YELLOW)));
            }
            return false;
        }

        World world = Bukkit.getWorld(base.getWorldName());
        if (world == null) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🚩 O mundo da base do time " + targetTeam.getName() + " (" + base.getWorldName() + ") não está carregado!", NamedTextColor.RED));
            }
            return false;
        }

        flagsByTeamKey.clear();
        defendingTeamKey = null;
        playerCompassTargetIndex.clear();
        compassActionBarUntil.clear();

        Location flagLoc = findSafeFlagLocation(world, base.getCenterX(), base.getCenterY(), base.getCenterZ());
        Location supportLoc = flagLoc.clone().subtract(0, 1, 0);
        Material bannerMat = mapColorToBanner(targetTeam.getColor());

        TeamFlag teamFlag = new TeamFlag(targetTeam.getName(), targetTeam.getName(), bannerMat, flagLoc, supportLoc);
        placeFlagAtBase(teamFlag, targetTeam, true);
        flagsByTeamKey.put(teamFlag.getTeamKey(), teamFlag);
        this.defendingTeamKey = teamFlag.getTeamKey();

        this.active = true;
        this.totalDurationSeconds = Math.max(60, durationSeconds);
        this.remainingSeconds = this.totalDurationSeconds;
        this.compassSyncTick = 0;

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.GREEN,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.showBossBar(this.bossBar);
        }

        updateBossBar();
        updateAllPlayerCompasses();
        evictPlayersFromNether();
        broadcastEventStart();

        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        return true;
    }

    /**
     * Procura a posicao exata no centro da base para posicionar o estandarte em pe sem sufocar em blocos.
     */
    private Location findSafeFlagLocation(World world, int centerX, int centerY, int centerZ) {
        if (!world.isChunkLoaded(centerX >> 4, centerZ >> 4)) {
            world.getChunkAt(centerX >> 4, centerZ >> 4).load();
        }
        int minHeight = world.getMinHeight() + 1;
        int maxHeight = world.getMaxHeight() - 2;
        int startY = Math.max(minHeight, Math.min(maxHeight, centerY));

        // Se o bloco em centerY for ar/substituivel e o de baixo for solido, usa centerY diretamente
        Block atCenter = world.getBlockAt(centerX, startY, centerZ);
        Block belowCenter = world.getBlockAt(centerX, startY - 1, centerZ);
        if ((atCenter.getType().isAir() || !atCenter.getType().isSolid()) && belowCenter.getType().isSolid()) {
            return new Location(world, centerX, startY, centerZ);
        }

        // Procura ate 8 blocos para cima ou para baixo por um piso solido com espaco livre acima
        for (int offset = 1; offset <= 8; offset++) {
            int upY = startY + offset;
            if (upY < maxHeight) {
                Block b = world.getBlockAt(centerX, upY, centerZ);
                Block below = world.getBlockAt(centerX, upY - 1, centerZ);
                if ((b.getType().isAir() || !b.getType().isSolid()) && below.getType().isSolid()) {
                    return new Location(world, centerX, upY, centerZ);
                }
            }
            int downY = startY - offset;
            if (downY > minHeight) {
                Block b = world.getBlockAt(centerX, downY, centerZ);
                Block below = world.getBlockAt(centerX, downY - 1, centerZ);
                if ((b.getType().isAir() || !b.getType().isSolid()) && below.getType().isSolid()) {
                    return new Location(world, centerX, downY, centerZ);
                }
            }
        }

        return new Location(world, centerX, startY, centerZ);
    }

    private void placeFlagAtBase(TeamFlag flag, Team team, boolean recordOriginals) {
        Location flagLoc = flag.getFlagBlockLocation();
        Location supportLoc = flag.getSupportBlockLocation();
        World world = flagLoc.getWorld();
        if (world == null) {
            return;
        }
        if (!world.isChunkLoaded(flagLoc.getBlockX() >> 4, flagLoc.getBlockZ() >> 4)) {
            world.getChunkAt(flagLoc.getBlockX() >> 4, flagLoc.getBlockZ() >> 4).load();
        }

        Block supportBlock = supportLoc.getBlock();
        Block flagBlock = flagLoc.getBlock();

        if (recordOriginals) {
            flag.originalFlagBlockData = flagBlock.getBlockData().clone();
            flag.originalSupportBlockData = supportBlock.getBlockData().clone();
            flag.modifiedSupportBlock = false;
        }

        if (!supportBlock.getType().isSolid()) {
            supportBlock.setType(mapColorToWool(team != null ? team.getColor() : NamedTextColor.WHITE), false);
            flag.modifiedSupportBlock = true;
        }

        flagBlock.setType(flag.getBannerMaterial(), false);
        flag.status = FlagStatus.AT_BASE;
        flag.carrierId = null;
        flag.carrierName = null;
        flag.carrierTeamName = null;
        flag.droppedItemEntityId = null;
        flag.droppedLocation = null;
        flag.droppedRemainingSeconds = 0;

        spawnOrUpdateBaseHologram(flag, team);
    }

    private void removeFlagBlockFromBase(TeamFlag flag) {
        Location flagLoc = flag.getFlagBlockLocation();
        World world = flagLoc.getWorld();
        if (world != null) {
            if (!world.isChunkLoaded(flagLoc.getBlockX() >> 4, flagLoc.getBlockZ() >> 4)) {
                world.getChunkAt(flagLoc.getBlockX() >> 4, flagLoc.getBlockZ() >> 4).load();
            }
            Block flagBlock = flagLoc.getBlock();
            if (flagBlock.getType() == flag.getBannerMaterial() || flagBlock.getType().name().endsWith("_BANNER")) {
                flagBlock.setType(Material.AIR, false);
            }
        }
        Team team = teamManager.getTeamByName(flag.getTeamKey());
        spawnOrUpdateBaseHologram(flag, team);
    }

    private void restoreOriginalBaseBlocks(TeamFlag flag) {
        removeHologram(flag);
        Location flagLoc = flag.getFlagBlockLocation();
        Location supportLoc = flag.getSupportBlockLocation();
        World world = flagLoc.getWorld();
        if (world == null) {
            return;
        }
        if (!world.isChunkLoaded(flagLoc.getBlockX() >> 4, flagLoc.getBlockZ() >> 4)) {
            world.getChunkAt(flagLoc.getBlockX() >> 4, flagLoc.getBlockZ() >> 4).load();
        }
        if (flag.originalFlagBlockData != null) {
            flagLoc.getBlock().setBlockData(flag.originalFlagBlockData, false);
        } else {
            flagLoc.getBlock().setType(Material.AIR, false);
        }
        if (flag.modifiedSupportBlock && flag.originalSupportBlockData != null) {
            supportLoc.getBlock().setBlockData(flag.originalSupportBlockData, false);
        }
    }

    private void spawnOrUpdateBaseHologram(TeamFlag flag, Team team) {
        removeHologram(flag);
        Location flagLoc = flag.getFlagBlockLocation();
        World world = flagLoc.getWorld();
        if (world == null) {
            return;
        }
        NamedTextColor color = (team != null && team.getColor() != null) ? team.getColor() : NamedTextColor.GOLD;
        Component tagComp = (team != null) ? team.getFormattedTag() : Component.text("[" + flag.getTeamName() + "]", color);

        Component text;
        if (flag.getStatus() == FlagStatus.AT_BASE) {
            text = Component.text("🚩 BANDEIRA DE ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(tagComp)
                    .append(Component.text(" " + flag.getTeamName(), color, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text("Atacantes: Roube e leve 200 blocos para longe! (+100 pts)", NamedTextColor.YELLOW));
        } else if (flag.getStatus() == FlagStatus.CARRIED) {
            boolean ownTeamCarrying = flag.getTeamName().equalsIgnoreCase(flag.getCarrierTeamName());
            if (ownTeamCarrying) {
                text = Component.text("🛡 BANDEIRA DE ", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(tagComp)
                        .append(Component.text(" SENDO DEVOLVIDA!", NamedTextColor.GREEN, TextDecoration.BOLD))
                        .append(Component.newline())
                        .append(Component.text("Defensor trazendo de volta: " + flag.getCarrierName(), NamedTextColor.YELLOW));
            } else {
                text = Component.text("⚠ BANDEIRA DE ", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(tagComp)
                        .append(Component.text(" ROUBADA!", NamedTextColor.RED, TextDecoration.BOLD))
                        .append(Component.newline())
                        .append(Component.text("Ladrão: " + flag.getCarrierName() + " (" + flag.getCarrierTeamName() + ")", NamedTextColor.YELLOW));
            }
        } else if (flag.getStatus() == FlagStatus.DROPPED) {
            text = Component.text("⚠ BANDEIRA DE ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(tagComp)
                    .append(Component.text(" CAÍDA NO CHÃO!", NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text("Defensores: tragam de volta para este pedestal!", NamedTextColor.WHITE));
        } else {
            return;
        }

        Location holoLoc = flagLoc.clone().add(0.5, 2.15, 0.5);
        TextDisplay display = world.spawn(holoLoc, TextDisplay.class, td -> {
            td.text(text);
            td.setBillboard(Display.Billboard.CENTER);
            td.setSeeThrough(true);
            td.setShadowed(true);
            td.setPersistent(false);
        });
        flag.hologramEntityId = display.getUniqueId();
    }

    private void removeHologram(TeamFlag flag) {
        if (flag.hologramEntityId != null) {
            Entity entity = Bukkit.getEntity(flag.hologramEntityId);
            if (entity != null) {
                entity.remove();
            }
            flag.hologramEntityId = null;
        }
    }

    private void removeDroppedFlagEntity(TeamFlag flag) {
        if (flag.droppedItemEntityId != null) {
            Entity entity = Bukkit.getEntity(flag.droppedItemEntityId);
            if (entity != null) {
                entity.remove();
            }
            flag.droppedItemEntityId = null;
        }
    }

    private boolean isChunkEntitiesReady(World w, int blockX, int blockZ) {
        int cx = blockX >> 4;
        int cz = blockZ >> 4;
        return w != null && w.isChunkLoaded(cx, cz) && w.getChunkAt(cx, cz).isEntitiesLoaded();
    }

    private Particle.DustOptions getCachedDust(Map<NamedTextColor, Particle.DustOptions> cache, NamedTextColor color, float size) {
        NamedTextColor safe = color != null ? color : NamedTextColor.GOLD;
        return cache.computeIfAbsent(safe, c -> new Particle.DustOptions(mapNamedColorToBukkitColor(c), size));
    }

    public void onChunkEntitiesLoaded(org.bukkit.Chunk chunk) {
        if (!active || chunk == null || flagsByTeamKey.isEmpty()) {
            return;
        }
        int cx = chunk.getX();
        int cz = chunk.getZ();
        World chunkWorld = chunk.getWorld();

        for (TeamFlag flag : flagsByTeamKey.values()) {
            if (flag.getStatus() == FlagStatus.CAPTURED) {
                continue;
            }
            Team flagTeam = teamManager.getTeamByName(flag.getTeamKey());
            NamedTextColor teamColor = (flagTeam != null && flagTeam.getColor() != null) ? flagTeam.getColor() : NamedTextColor.GOLD;

            Location bLoc = flag.getFlagBlockLocation();
            if (bLoc.getWorld() != null && bLoc.getWorld().equals(chunkWorld)
                    && (bLoc.getBlockX() >> 4) == cx && (bLoc.getBlockZ() >> 4) == cz) {
                if (flag.getStatus() == FlagStatus.AT_BASE && bLoc.getBlock().getType() != flag.getBannerMaterial()) {
                    bLoc.getBlock().setType(flag.getBannerMaterial(), false);
                }
                Entity holo = flag.hologramEntityId != null ? Bukkit.getEntity(flag.hologramEntityId) : null;
                if (holo == null || !holo.isValid()) {
                    spawnOrUpdateBaseHologram(flag, flagTeam);
                }
            }

            if (flag.getStatus() == FlagStatus.DROPPED) {
                Location dLoc = flag.getDroppedLocation();
                if (dLoc != null && dLoc.getWorld() != null && dLoc.getWorld().equals(chunkWorld)
                        && (dLoc.getBlockX() >> 4) == cx && (dLoc.getBlockZ() >> 4) == cz) {
                    Entity itemEntity = flag.getDroppedItemEntityId() != null ? Bukkit.getEntity(flag.getDroppedItemEntityId()) : null;
                    if (itemEntity == null || !itemEntity.isValid()) {
                        if (dLoc.getBlockY() > chunkWorld.getMinHeight()) {
                            spawnDroppedFlagEntity(flag, dLoc, teamColor);
                        }
                    }
                }
            }
        }
    }

    private void tick() {
        if (!active) {
            return;
        }

        remainingSeconds--;
        compassSyncTick++;

        // Verifica portadores, aplica partículas/glowing e checa se entraram na própria base
        for (TeamFlag flag : flagsByTeamKey.values()) {
            Team flagTeam = teamManager.getTeamByName(flag.getTeamKey());
            NamedTextColor teamColor = (flagTeam != null && flagTeam.getColor() != null) ? flagTeam.getColor() : NamedTextColor.GOLD;

            if (flag.getStatus() == FlagStatus.AT_BASE) {
                Location loc = flag.getFlagBlockLocation();
                World w = loc.getWorld();
                if (isChunkEntitiesReady(w, loc.getBlockX(), loc.getBlockZ())) {
                    // Garante que o estandarte continue intacto no pedestal
                    if (loc.getBlock().getType() != flag.getBannerMaterial()) {
                        loc.getBlock().setType(flag.getBannerMaterial(), false);
                    }
                    // Garante que o holograma da bandeira reapareca caso o chunk tenha sido descarregado
                    Entity holo = flag.hologramEntityId != null ? Bukkit.getEntity(flag.hologramEntityId) : null;
                    if (holo == null || !holo.isValid()) {
                        spawnOrUpdateBaseHologram(flag, flagTeam);
                    }
                    Particle.DustOptions dust = getCachedDust(baseDustCache, teamColor, 1.5f);
                    w.spawnParticle(Particle.DUST, loc.getBlockX() + 0.5, loc.getBlockY() + 1.3, loc.getBlockZ() + 0.5, 10, 0.35, 0.5, 0.35, 0.0, dust);
                }
            } else if (flag.getStatus() == FlagStatus.CARRIED) {
                Player carrier = flag.getCarrierId() != null ? Bukkit.getPlayer(flag.getCarrierId()) : null;
                if (carrier == null || !carrier.isOnline()) {
                    continue;
                }

                Location cLoc = carrier.getLocation();
                // Garante que o portador nao consiga voar de Elytra nem montar em veiculos/montarias
                if (carrier.isGliding()) {
                    carrier.setGliding(false);
                }
                if (carrier.isInsideVehicle()) {
                    carrier.leaveVehicle();
                }

                // Se por algum motivo o portador saiu do mundo da bandeira, devolve a bandeira ao pedestal
                World flagWorld = flag.getFlagBlockLocation().getWorld();
                if (flagWorld != null && !flagWorld.equals(cLoc.getWorld())) {
                    removeFlagItemFromPlayer(carrier, flag.getTeamKey());
                    carrier.removePotionEffect(PotionEffectType.GLOWING);
                    returnFlagToBase(flag, carrier.getName() + " saiu da dimensão da bandeira e ela voltou ao pedestal de " + flag.getTeamName() + "!");
                    continue;
                }

                // Verifica se o atacante atingiu 200 blocos de distancia ou se o defensor voltou ao pedestal
                if (checkCarrierReachedBase(carrier, cLoc)) {
                    continue;
                }

                // Aplica Glowing e partículas da cor da bandeira no portador
                carrier.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 45, 0, false, false, true));
                Particle.DustOptions dust = getCachedDust(carrierDustCache, teamColor, 1.8f);
                carrier.getWorld().spawnParticle(Particle.DUST, cLoc.getX(), cLoc.getY() + 2.1, cLoc.getZ(), 14, 0.3, 0.3, 0.3, 0.0, dust);

                Team carrierTeam = teamManager.getPlayerTeam(carrier.getUniqueId());
                int distBlocks = getFlagDistanceBlocks(flag);
                int targetBlocks = (int) CAPTURE_ESCAPE_DISTANCE;
                int remainingToEscape = Math.max(0, targetBlocks - distBlocks);
                Location originLoc = flag.getFlagBlockLocation();

                boolean ownTeamCarrying = carrierTeam != null && carrierTeam.getName().equalsIgnoreCase(flag.getTeamName());
                if (ownTeamCarrying) {
                    if (!isShowingCompassActionBar(carrier.getUniqueId())) {
                        carrier.sendActionBar(Component.text("🛡 Devolvendo a Bandeira! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                                .append(Component.text("Distância até o pedestal: " + distBlocks + "m ", NamedTextColor.YELLOW, TextDecoration.BOLD))
                                .append(Component.text("(X: " + originLoc.getBlockX() + ", Y: " + originLoc.getBlockY() + ", Z: " + originLoc.getBlockZ() + ")", NamedTextColor.AQUA)));
                    }
                } else {
                    if (!isShowingCompassActionBar(carrier.getUniqueId())) {
                        carrier.sendActionBar(Component.text("🚩 Fugindo com a Bandeira de ", NamedTextColor.GOLD, TextDecoration.BOLD)
                                .append(Component.text(flag.getTeamName(), teamColor, TextDecoration.BOLD))
                                .append(Component.text("! 📏 " + distBlocks + "/" + targetBlocks + "m ", NamedTextColor.AQUA, TextDecoration.BOLD))
                                .append(Component.text("(faltam " + remainingToEscape + "m) [+" + POINTS_CAPTURE_FLAG + " pts]", NamedTextColor.YELLOW)));
                    }

                    // Avisa membros do time defensor com as coordenadas e distância do ladrão
                    if (flagTeam != null) {
                        Component victimAlert = Component.text("⚠ Bandeira com ", NamedTextColor.RED, TextDecoration.BOLD)
                                .append(Component.text(carrier.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                                .append(Component.text(" em X: " + cLoc.getBlockX() + ", Y: " + cLoc.getBlockY() + ", Z: " + cLoc.getBlockZ(), NamedTextColor.WHITE))
                                .append(Component.text(" | 📏 " + distBlocks + "/" + targetBlocks + "m!", NamedTextColor.GOLD, TextDecoration.BOLD));
                        for (UUID memberId : flagTeam.getMembers()) {
                            Player member = Bukkit.getPlayer(memberId);
                            if (member != null && member.isOnline() && !isShowingCompassActionBar(member.getUniqueId())) {
                                member.sendActionBar(victimAlert);
                            }
                        }
                    }
                }
            } else if (flag.getStatus() == FlagStatus.DROPPED) {
                Location dLoc = flag.getDroppedLocation();
                if (dLoc == null || dLoc.getWorld() == null) {
                    returnFlagToBase(flag, "A bandeira caída de " + flag.getTeamName() + " desapareceu e voltou para a base!");
                } else if (isChunkEntitiesReady(dLoc.getWorld(), dLoc.getBlockX(), dLoc.getBlockZ())) {
                    Entity itemEntity = flag.getDroppedItemEntityId() != null ? Bukkit.getEntity(flag.getDroppedItemEntityId()) : null;
                    if (itemEntity == null || !itemEntity.isValid()) {
                        // Se o item sumiu por descarga de chunk, recria na última posição caída assim que as entidades do chunk carregarem
                        if (dLoc.getBlockY() > dLoc.getWorld().getMinHeight()) {
                            spawnDroppedFlagEntity(flag, dLoc, teamColor);
                        } else {
                            returnFlagToBase(flag, "A bandeira caída de " + flag.getTeamName() + " caiu no void e voltou para a base!");
                        }
                    } else {
                        Location entLoc = itemEntity.getLocation();
                        if (entLoc.getBlockY() < itemEntity.getWorld().getMinHeight()) {
                            returnFlagToBase(flag, "A bandeira caída de " + flag.getTeamName() + " caiu no void e voltou para a base!");
                        } else {
                            flag.droppedLocation = entLoc;
                            Particle.DustOptions dust = getCachedDust(droppedDustCache, teamColor, 1.6f);
                            itemEntity.getWorld().spawnParticle(Particle.DUST, entLoc.getX(), entLoc.getY() + 0.6, entLoc.getZ(), 10, 0.25, 0.3, 0.25, 0.0, dust);
                        }
                    }
                }
            }
        }

        updateBossBar();
        if (compassSyncTick % 2 == 0) {
            updateAllPlayerCompasses();
        }
        checkPeriodicAnnouncements();

        if (shouldAutoFinishEvent() || remainingSeconds <= 0) {
            finishEventWithRewards();
        }
    }

    private void checkPeriodicAnnouncements() {
        // Anuncia faltando 45m, 30m, 20m, 15m, 10m, 5m, 1m e últimos 10s
        if (remainingSeconds == 2700 || remainingSeconds == 1800 || remainingSeconds == 1200
                || remainingSeconds == 900 || remainingSeconds == 600
                || remainingSeconds == 300 || remainingSeconds == 60) {
            int mins = remainingSeconds / 60;
            Bukkit.broadcast(Component.empty());
            Bukkit.broadcast(Component.text("🚩 [CAPTURE THE FLAG] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Faltam " + mins + (mins == 1 ? " minuto" : " minutos") + " para o fim do evento!", NamedTextColor.YELLOW))
                    .append(Component.text(" (Defender = +" + POINTS_DEFEND_FLAG + " pts | Levar 200 blocos = +" + POINTS_CAPTURE_FLAG + " pts)", NamedTextColor.GRAY)));
            broadcastFlagsSummaryLine();
            Bukkit.broadcast(Component.empty());
        } else if (remainingSeconds <= 10 && remainingSeconds > 0) {
            Bukkit.broadcast(Component.text("🚩 [CAPTURE THE FLAG] Encerrando em " + remainingSeconds + "s!", NamedTextColor.RED, TextDecoration.BOLD));
        }
    }

    public void broadcastFlagsSummaryLine() {
        int targetBlocks = (int) CAPTURE_ESCAPE_DISTANCE;
        for (TeamFlag flag : flagsByTeamKey.values()) {
            Team t = teamManager.getTeamByName(flag.getTeamKey());
            NamedTextColor color = (t != null && t.getColor() != null) ? t.getColor() : NamedTextColor.WHITE;
            Location bLoc = flag.getFlagBlockLocation();
            Location dLoc = flag.getDroppedLocation();
            int dist = getFlagDistanceBlocks(flag);
            String statusText = switch (flag.getStatus()) {
                case AT_BASE -> "§aNa Base §7(0/" + targetBlocks + "m | X: " + bLoc.getBlockX() + ", Y: " + bLoc.getBlockY() + ", Z: " + bLoc.getBlockZ() + ")";
                case CARRIED -> flag.getTeamName().equalsIgnoreCase(flag.getCarrierTeamName())
                        ? "§bSENDO DEVOLVIDA por §e" + flag.getCarrierName() + " §7[" + flag.getCarrierTeamName() + "] §8| §eDistância: " + dist + "/" + targetBlocks + "m"
                        : "§cROUBADA por §e" + flag.getCarrierName() + " §7[" + flag.getCarrierTeamName() + "] §8| §cDistância: " + dist + "/" + targetBlocks + "m";
                case DROPPED -> dLoc != null
                        ? "§6CAÍDA NO CHÃO §7(" + dist + "/" + targetBlocks + "m | X: " + dLoc.getBlockX() + ", Y: " + dLoc.getBlockY() + ", Z: " + dLoc.getBlockZ() + ")"
                        : "§6CAÍDA NO CHÃO §7(" + dist + "/" + targetBlocks + "m)";
                case CAPTURED -> "§4CAPTURADA por §e" + flag.getCapturedByTeamName() + " §7(" + flag.getCapturedByPlayerName() + " - " + targetBlocks + "m!)";
            };
            Bukkit.broadcast(Component.text(" • Bandeira de ", NamedTextColor.GRAY)
                    .append(Component.text(flag.getTeamName(), color, TextDecoration.BOLD))
                    .append(Component.text(": " + statusText)));
        }
    }

    private void updateBossBar() {
        if (bossBar == null) {
            return;
        }
        TeamFlag flag = getPrimaryFlag();
        bossBar.name(buildBossBarTitle());

        if (flag == null || flag.getStatus() == FlagStatus.AT_BASE) {
            bossBar.color(BossBar.Color.GREEN);
            float progress = Math.max(0.0f, Math.min(1.0f, (float) remainingSeconds / (float) totalDurationSeconds));
            bossBar.progress(progress);
        } else if (flag.getStatus() == FlagStatus.CARRIED) {
            boolean defenderCarrying = flag.getTeamName().equalsIgnoreCase(flag.getCarrierTeamName());
            bossBar.color(defenderCarrying ? BossBar.Color.BLUE : BossBar.Color.RED);
            double dist = getFlagDistanceFromOrigin(flag);
            float progress = (float) Math.max(0.0, Math.min(1.0, dist / CAPTURE_ESCAPE_DISTANCE));
            bossBar.progress(progress);
        } else if (flag.getStatus() == FlagStatus.DROPPED) {
            bossBar.color(BossBar.Color.YELLOW);
            double dist = getFlagDistanceFromOrigin(flag);
            float progress = (float) Math.max(0.0, Math.min(1.0, dist / CAPTURE_ESCAPE_DISTANCE));
            bossBar.progress(progress);
        } else {
            bossBar.color(BossBar.Color.PURPLE);
            bossBar.progress(1.0f);
        }
    }

    private Component buildBossBarTitle() {
        TeamFlag flag = getPrimaryFlag();
        int targetBlocks = (int) CAPTURE_ESCAPE_DISTANCE;
        if (flag == null) {
            return Component.text("🚩 CAPTURE THE FLAG ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("⏱ " + formatTime(remainingSeconds), NamedTextColor.YELLOW, TextDecoration.BOLD));
        }

        Team defTeam = teamManager.getTeamByName(flag.getTeamKey());
        NamedTextColor defColor = (defTeam != null && defTeam.getColor() != null) ? defTeam.getColor() : NamedTextColor.GOLD;
        int dist = getFlagDistanceBlocks(flag);

        Component statusPart = switch (flag.getStatus()) {
            case AT_BASE -> Component.text("🛡 Na Base", NamedTextColor.GREEN, TextDecoration.BOLD);
            case CARRIED -> flag.getTeamName().equalsIgnoreCase(flag.getCarrierTeamName())
                    ? Component.text("🛡 Devolvendo: " + flag.getCarrierName(), NamedTextColor.AQUA, TextDecoration.BOLD)
                    : Component.text("⚠ Roubada: " + flag.getCarrierName(), NamedTextColor.RED, TextDecoration.BOLD);
            case DROPPED -> Component.text("⚠ No Chão", NamedTextColor.GOLD, TextDecoration.BOLD);
            case CAPTURED -> Component.text("🏆 Capturada!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD);
        };

        NamedTextColor distColor = dist >= 150 ? NamedTextColor.RED
                : (dist >= 75 ? NamedTextColor.GOLD : (dist > 0 ? NamedTextColor.YELLOW : NamedTextColor.GREEN));

        return Component.text("🚩 CTF ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("[" + flag.getTeamName() + "] ", defColor, TextDecoration.BOLD))
                .append(Component.text("⏱ " + formatTime(remainingSeconds), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" | 📏 Distância: ", NamedTextColor.GRAY))
                .append(Component.text(dist + "/" + targetBlocks + "m", distColor, TextDecoration.BOLD))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(statusPart);
    }

    private static String formatTime(int totalSec) {
        int m = Math.max(0, totalSec) / 60;
        int s = Math.max(0, totalSec) % 60;
        return String.format("%02d:%02d", m, s);
    }

    private void broadcastEventStart() {
        TeamFlag flag = getPrimaryFlag();
        Team defTeam = flag != null ? teamManager.getTeamByName(flag.getTeamKey()) : null;
        String defName = flag != null ? flag.getTeamName() : "Defensor";
        NamedTextColor defColor = (defTeam != null && defTeam.getColor() != null) ? defTeam.getColor() : NamedTextColor.GOLD;
        Component defTag = defTeam != null ? defTeam.getFormattedTag() : Component.text("[" + defName + "]", defColor);
        int targetBlocks = (int) CAPTURE_ESCAPE_DISTANCE;

        Title title = Title.title(
                Component.text("🚩 CAPTURE THE FLAG", NamedTextColor.RED, TextDecoration.BOLD),
                Component.text("Ataque à base de " + defName + "! Leve a bandeira a " + targetBlocks + " blocos!", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(700))
        );

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 1.0f, 1.0f);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("         🚩 EVENTO CAPTURE THE FLAG INICIADO! 🚩", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" • Time Defensor: ", NamedTextColor.GRAY)
                .append(defTag)
                .append(Component.text(" " + defName, defColor, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" • Duração: ", NamedTextColor.GRAY)
                .append(Component.text((totalDurationSeconds / 60) + " minutos", NamedTextColor.YELLOW, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" • Atacantes: ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("Roubem a bandeira e levem-na a ", NamedTextColor.WHITE))
                .append(Component.text(targetBlocks + " blocos de distância ", NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text("para vencer na hora (", NamedTextColor.WHITE))
                .append(Component.text("+" + POINTS_CAPTURE_FLAG + " pts", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text(")!", NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.text(" • Restrição do portador: ", NamedTextColor.GRAY)
                .append(Component.text("SEM Elytra, Foguetes, Ender Pearl, Chorus, Bifrost, Portais, Wind Charge, Riptide ou Montarias!", NamedTextColor.RED)));
        Bukkit.broadcast(Component.text(" • Defensores: ", NamedTextColor.GREEN, TextDecoration.BOLD)
                .append(Component.text("Matem o portador e levem a bandeira de volta ao pedestal! Segurar até o fim = ", NamedTextColor.WHITE))
                .append(Component.text("+" + POINTS_DEFEND_FLAG + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" • 🧭 Bússola CTF entregue a todos apontando para a base de " + defName + " (clique direito alterna alvo)!", NamedTextColor.AQUA));
        broadcastFlagsSummaryLine();
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    /**
     * Finaliza o evento ao fim de 1 hora (ou quando a bandeira e capturada / ADM usa /capturetheflag finalizar),
     * premiando com +200 pontos o time defensor caso a bandeira nao tenha sido capturada.
     */
    public void finishEventWithRewards() {
        if (!active) {
            return;
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("        🏆 FIM DO EVENTO CAPTURE THE FLAG! 🏆", NamedTextColor.YELLOW, TextDecoration.BOLD));

        for (TeamFlag flag : flagsByTeamKey.values()) {
            Team team = teamManager.getTeamByName(flag.getTeamKey());
            if (flag.getStatus() != FlagStatus.CAPTURED && team != null) {
                teamManager.awardTeamPoints(
                        team,
                        POINTS_DEFEND_FLAG,
                        "Protegeu a bandeira do time até o final do Capture The Flag!"
                );
                Bukkit.broadcast(Component.text(" 🛡 VITÓRIA DA DEFESA! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(team.getFormattedTag())
                        .append(Component.text(" " + team.getName(), team.getColor(), TextDecoration.BOLD))
                        .append(Component.text(" protegeu sua bandeira até o final e ganhou ", NamedTextColor.WHITE))
                        .append(Component.text("+" + POINTS_DEFEND_FLAG + " pontos!", NamedTextColor.GOLD, TextDecoration.BOLD)));
            } else if (flag.getStatus() == FlagStatus.CAPTURED) {
                NamedTextColor c = (team != null && team.getColor() != null) ? team.getColor() : NamedTextColor.RED;
                Bukkit.broadcast(Component.text(" 🏆 VITÓRIA DOS ATACANTES! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.text("A bandeira de ", NamedTextColor.WHITE))
                        .append(Component.text(flag.getTeamName(), c, TextDecoration.BOLD))
                        .append(Component.text(" foi levada a " + (int) CAPTURE_ESCAPE_DISTANCE + " blocos por ", NamedTextColor.WHITE))
                        .append(Component.text(flag.getCapturedByTeamName() + " (" + flag.getCapturedByPlayerName() + ")!", NamedTextColor.YELLOW, TextDecoration.BOLD)));
            }
        }

        Bukkit.broadcast(Component.text("================================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
        }

        cleanupEvent();
    }

    /**
     * Cancela/para o evento imediatamente sem conceder os +200 pontos de finalizacao.
     */
    public void stopEventCancelled() {
        if (!active) {
            return;
        }
        cleanupEvent();
        Bukkit.broadcast(Component.text("🚩 O evento Capture The Flag foi encerrado por um administrador.", NamedTextColor.RED, TextDecoration.BOLD));
    }

    public void shutdown() {
        if (active) {
            cleanupEvent();
        }
    }

    private void cleanupEvent() {
        this.active = false;
        if (this.tickTask != null) {
            this.tickTask.cancel();
            this.tickTask = null;
        }
        if (this.bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(this.bossBar);
            }
            this.bossBar = null;
        }

        for (TeamFlag flag : flagsByTeamKey.values()) {
            removeDroppedFlagEntity(flag);
            restoreOriginalBaseBlocks(flag);
        }
        flagsByTeamKey.clear();
        defendingTeamKey = null;
        playerCompassTargetIndex.clear();
        compassActionBarUntil.clear();

        if (this.compassManager != null) {
            this.compassManager.removeCompassFromAllPlayers(CompassEventType.CTF);
        }

        // Remove qualquer item de bandeira remanescente dos inventários de jogadores online
        for (Player p : Bukkit.getOnlinePlayers()) {
            removeAllFlagItemsFromPlayer(p);
        }
    }

    public void handlePlayerJoin(Player player) {
        removeAllFlagItemsFromPlayer(player);
        if (active && bossBar != null) {
            player.showBossBar(bossBar);
            updateSinglePlayerCompass(player, buildCompassTargets());
            evictSinglePlayerFromNether(player);
        }
    }

    private void evictPlayersFromNether() {
        for (Player online : Bukkit.getOnlinePlayers()) {
            evictSinglePlayerFromNether(online);
        }
    }

    private void evictSinglePlayerFromNether(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (player.getWorld().getEnvironment() != World.Environment.NETHER) {
            return;
        }
        World overworld = null;
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                overworld = w;
                break;
            }
        }
        if (overworld != null) {
            player.teleport(overworld.getSpawnLocation());
            player.sendMessage(Component.text("🚩 [Capture The Flag] O Nether está bloqueado durante o evento! Você foi enviado ao spawn do Overworld.", NamedTextColor.RED, TextDecoration.BOLD));
        }
    }

    // =========================================================================
    // BUSSOLA UNICA DO CAPTURE THE FLAG (TROCA DE ALVO COM BOTAO DIREITO)
    // =========================================================================

    public List<CtfCompassTarget> buildCompassTargets() {
        List<CtfCompassTarget> targets = new ArrayList<>();
        if (!active) {
            return targets;
        }

        // 1. Todas as bases dos times participantes
        for (TeamFlag flag : flagsByTeamKey.values()) {
            Team team = teamManager.getTeamByName(flag.getTeamKey());
            NamedTextColor color = (team != null && team.getColor() != null) ? team.getColor() : NamedTextColor.GOLD;
            String stateSuffix = switch (flag.getStatus()) {
                case AT_BASE -> " [Na Base]";
                case CARRIED -> " [Roubada]";
                case DROPPED -> " [No Chão]";
                case CAPTURED -> " [Capturada]";
            };
            targets.add(new CtfCompassTarget(
                    "Base de " + flag.getTeamName() + stateSuffix,
                    color,
                    flag.getFlagBlockLocation()
            ));
        }

        // 2. Todos os jogadores que capturaram/roubaram uma bandeira e estao correndo com ela (ou bandeiras no chao)
        for (TeamFlag flag : flagsByTeamKey.values()) {
            Team team = teamManager.getTeamByName(flag.getTeamKey());
            NamedTextColor color = (team != null && team.getColor() != null) ? team.getColor() : NamedTextColor.RED;
            if (flag.getStatus() == FlagStatus.CARRIED && flag.getCarrierId() != null) {
                Player carrier = Bukkit.getPlayer(flag.getCarrierId());
                if (carrier != null && carrier.isOnline()) {
                    targets.add(new CtfCompassTarget(
                            "Portador: " + carrier.getName() + " [Bandeira de " + flag.getTeamName() + "]",
                            color,
                            carrier.getLocation()
                    ));
                }
            } else if (flag.getStatus() == FlagStatus.DROPPED && flag.getDroppedLocation() != null) {
                targets.add(new CtfCompassTarget(
                        "Bandeira Caída de " + flag.getTeamName(),
                        color,
                        flag.getDroppedLocation()
                ));
            }
        }
        return targets;
    }

    public void updateAllPlayerCompasses() {
        if (!active || compassManager == null) {
            return;
        }
        List<CtfCompassTarget> targets = buildCompassTargets();
        if (targets.isEmpty()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            updateSinglePlayerCompass(player, targets);
        }
    }

    public void updateSinglePlayerCompass(Player player, List<CtfCompassTarget> targets) {
        if (!active || compassManager == null || player == null || !player.isOnline() || targets == null || targets.isEmpty()) {
            return;
        }
        int idx = playerCompassTargetIndex.getOrDefault(player.getUniqueId(), 0);
        if (idx < 0 || idx >= targets.size()) {
            idx = 0;
            playerCompassTargetIndex.put(player.getUniqueId(), 0);
        }
        CtfCompassTarget chosen = targets.get(idx);
        compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.CTF, chosen.location(), chosen.label());
    }

    public void cyclePlayerCompassTarget(Player player) {
        if (!active || compassManager == null || player == null) {
            return;
        }
        List<CtfCompassTarget> targets = buildCompassTargets();
        if (targets.isEmpty()) {
            return;
        }
        int currentIdx = playerCompassTargetIndex.getOrDefault(player.getUniqueId(), 0);
        int nextIdx = (currentIdx + 1) % targets.size();
        playerCompassTargetIndex.put(player.getUniqueId(), nextIdx);

        CtfCompassTarget chosen = targets.get(nextIdx);
        compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.CTF, chosen.location(), chosen.label());

        Location loc = chosen.location();
        compassActionBarUntil.put(player.getUniqueId(), System.currentTimeMillis() + 3500L);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.3f);
        player.sendActionBar(Component.text("🧭 Bússola CTF [" + (nextIdx + 1) + "/" + targets.size() + "]: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(chosen.label(), chosen.color(), TextDecoration.BOLD))
                .append(Component.text(" (X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ() + ")", NamedTextColor.AQUA)));
    }

    private boolean isShowingCompassActionBar(UUID playerId) {
        Long until = compassActionBarUntil.get(playerId);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() < until) {
            return true;
        }
        compassActionBarUntil.remove(playerId);
        return false;
    }

    /**
     * Verifica se o evento deve terminar imediatamente:
     * - Quando todas as bandeiras foram capturadas (0 bandeiras vivas), OU
     * - Quando ha 2+ times no evento e restou apenas 1 unica bandeira nao capturada que esta segura na base (AT_BASE),
     *   significando que todas as bandeiras adversarias ja foram capturadas!
     */
    public boolean shouldAutoFinishEvent() {
        if (!active || flagsByTeamKey.isEmpty()) {
            return false;
        }
        List<TeamFlag> uncaptured = new ArrayList<>();
        for (TeamFlag f : flagsByTeamKey.values()) {
            if (f.getStatus() != FlagStatus.CAPTURED) {
                uncaptured.add(f);
            }
        }
        if (uncaptured.isEmpty()) {
            return true;
        }
        if (flagsByTeamKey.size() >= 2 && uncaptured.size() == 1) {
            TeamFlag lastFlag = uncaptured.get(0);
            if (lastFlag.getStatus() == FlagStatus.AT_BASE) {
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // INTERACAO COM AS BANDEIRAS (ROUBAR, CAPTURAR, CAIR NO CHAO, RECUPERAR)
    // =========================================================================

    public TeamFlag getFlagAtBlock(Block block) {
        if (!active || block == null) {
            return null;
        }
        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        for (TeamFlag flag : flagsByTeamKey.values()) {
            Location fLoc = flag.getFlagBlockLocation();
            if (fLoc.getBlockX() == bx && fLoc.getBlockY() == by && fLoc.getBlockZ() == bz
                    && fLoc.getWorld() != null && fLoc.getWorld().equals(block.getWorld())) {
                return flag;
            }
        }
        return null;
    }

    public TeamFlag getFlagAtBlock(Location loc) {
        if (!active || loc == null || loc.getWorld() == null) {
            return null;
        }
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        for (TeamFlag flag : flagsByTeamKey.values()) {
            Location fLoc = flag.getFlagBlockLocation();
            if (fLoc.getBlockX() == bx
                    && fLoc.getBlockY() == by
                    && fLoc.getBlockZ() == bz
                    && fLoc.getWorld() != null
                    && fLoc.getWorld().equals(loc.getWorld())) {
                return flag;
            }
        }
        return null;
    }

    public boolean isSupportBlockOfActiveFlag(Block block) {
        if (!active || block == null) {
            return false;
        }
        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        for (TeamFlag flag : flagsByTeamKey.values()) {
            if (flag.getStatus() == FlagStatus.CAPTURED) {
                continue;
            }
            Location sLoc = flag.getSupportBlockLocation();
            if (sLoc.getBlockX() == bx && sLoc.getBlockY() == by && sLoc.getBlockZ() == bz
                    && sLoc.getWorld() != null && sLoc.getWorld().equals(block.getWorld())) {
                return true;
            }
        }
        return false;
    }

    public boolean isSupportBlockOfActiveFlag(Location loc) {
        if (!active || loc == null || loc.getWorld() == null) {
            return false;
        }
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        for (TeamFlag flag : flagsByTeamKey.values()) {
            if (flag.getStatus() == FlagStatus.CAPTURED) {
                continue;
            }
            Location sLoc = flag.getSupportBlockLocation();
            if (sLoc.getBlockX() == bx
                    && sLoc.getBlockY() == by
                    && sLoc.getBlockZ() == bz
                    && sLoc.getWorld() != null
                    && sLoc.getWorld().equals(loc.getWorld())) {
                return true;
            }
        }
        return false;
    }

    public boolean isProtectedFlagOrSupportBlock(Block block) {
        return getFlagAtBlock(block) != null || isSupportBlockOfActiveFlag(block);
    }

    public boolean isProtectedFlagOrSupportBlock(Location loc) {
        return getFlagAtBlock(loc) != null || isSupportBlockOfActiveFlag(loc);
    }

    public TeamFlag getCarriedFlag(UUID playerId) {
        if (!active || playerId == null) {
            return null;
        }
        for (TeamFlag flag : flagsByTeamKey.values()) {
            if (flag.getStatus() == FlagStatus.CARRIED && playerId.equals(flag.getCarrierId())) {
                return flag;
            }
        }
        return null;
    }

    public boolean isCarryingFlag(UUID playerId) {
        return getCarriedFlag(playerId) != null;
    }

    public boolean isCtfFlagItem(ItemStack stack) {
        if (stack == null || !stack.getType().name().endsWith("_BANNER") || !stack.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(ctfFlagKey, PersistentDataType.STRING);
    }

    public String getFlagTeamKeyFromItem(ItemStack stack) {
        if (!isCtfFlagItem(stack)) {
            return null;
        }
        return stack.getItemMeta().getPersistentDataContainer().get(ctfFlagKey, PersistentDataType.STRING);
    }

    public ItemStack createFlagItem(TeamFlag flag) {
        Team team = teamManager.getTeamByName(flag.getTeamKey());
        NamedTextColor color = (team != null && team.getColor() != null) ? team.getColor() : NamedTextColor.GOLD;

        ItemStack item = new ItemStack(flag.getBannerMaterial(), 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("🚩 Bandeira de " + flag.getTeamName(), color, TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text("Bandeira oficial do time " + flag.getTeamName(), NamedTextColor.GRAY)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("Atacantes: leve a " + (int) CAPTURE_ESCAPE_DISTANCE + " blocos de distância (+" + POINTS_CAPTURE_FLAG + " pts)", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("Defensores: leve de volta ao pedestal da base!", NamedTextColor.GREEN, TextDecoration.BOLD)
                            .decoration(TextDecoration.ITALIC, false)
            ));
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            meta.getPersistentDataContainer().set(ctfFlagKey, PersistentDataType.STRING, flag.getTeamKey());
            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * Tenta roubar uma bandeira que esta posicionada na base inimiga (AT_BASE).
     */
    public void tryStealFlagFromBase(Player player, TeamFlag flag) {
        if (!active || player == null || flag == null || flag.getStatus() != FlagStatus.AT_BASE) {
            return;
        }
        if (player.isDead() || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            return;
        }

        Team playerTeam = teamManager.getPlayerTeam(player.getUniqueId());
        if (playerTeam == null) {
            player.sendMessage(Component.text("🚩 Você precisa estar em um time (/team) para roubar uma bandeira!", NamedTextColor.RED));
            return;
        }

        if (playerTeam.getName().equalsIgnoreCase(flag.getTeamName())) {
            player.sendMessage(Component.text("🛡 Esta é a bandeira do seu próprio time! Proteja-a até o final para ganhar +" + POINTS_DEFEND_FLAG + " pontos!", NamedTextColor.GREEN));
            return;
        }

        if (isCarryingFlag(player.getUniqueId())) {
            player.sendMessage(Component.text("🚩 Você já está carregando a bandeira! Leve-a a " + (int) CAPTURE_ESCAPE_DISTANCE + " blocos de distância!", NamedTextColor.RED));
            return;
        }

        if (player.getInventory().firstEmpty() == -1) {
            player.sendMessage(Component.text("🚩 Seu inventário está cheio! Libere 1 espaço para pegar a bandeira inimiga!", NamedTextColor.RED));
            return;
        }

        // Rouba a bandeira!
        flag.status = FlagStatus.CARRIED;
        flag.carrierId = player.getUniqueId();
        flag.carrierName = player.getName();
        flag.carrierTeamName = playerTeam.getName();

        removeFlagBlockFromBase(flag);
        player.getInventory().addItem(createFlagItem(flag));
        if (player.isGliding()) {
            player.setGliding(false);
        }
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 60, 0, false, false, true));

        Team victimTeam = teamManager.getTeamByName(flag.getTeamKey());
        Component victimTag = victimTeam != null ? victimTeam.getFormattedTag() : Component.text("[" + flag.getTeamName() + "]", NamedTextColor.RED);
        NamedTextColor victimColor = (victimTeam != null && victimTeam.getColor() != null) ? victimTeam.getColor() : NamedTextColor.RED;

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("🚩 BANDEIRA ROUBADA! ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(playerTeam.getFormattedTag())
                .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" roubou a bandeira de ", NamedTextColor.WHITE))
                .append(victimTag)
                .append(Component.text(" " + flag.getTeamName(), victimColor, TextDecoration.BOLD))
                .append(Component.text(" e precisa levá-la a ", NamedTextColor.WHITE))
                .append(Component.text((int) CAPTURE_ESCAPE_DISTANCE + " blocos de distância!", NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.empty());

        for (Player online : Bukkit.getOnlinePlayers()) {
            online.playSound(online.getLocation(), Sound.BLOCK_BELL_USE, 1.0f, 0.8f);
        }

        if (victimTeam != null) {
            Title alertTitle = Title.title(
                    Component.text("⚠ BANDEIRA ROUBADA!", NamedTextColor.DARK_RED, TextDecoration.BOLD),
                    Component.text(player.getName() + " [" + playerTeam.getName() + "] está fugindo com sua bandeira!", NamedTextColor.YELLOW),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))
            );
            for (UUID memberId : victimTeam.getMembers()) {
                Player member = Bukkit.getPlayer(memberId);
                if (member != null && member.isOnline()) {
                    member.showTitle(alertTitle);
                    member.playSound(member.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.7f, 1.3f);
                }
            }
        }

        updateBossBar();
        updateAllPlayerCompasses();
        checkCarrierReachedBase(player, player.getLocation());
    }

    /**
     * Verifica progresso do portador da bandeira:
     * - Se for do time DEFENSOR: ao chegar no local onde a bandeira foi colocada (<= 4.5 blocos), devolve a bandeira ao pedestal!
     * - Se for de um time ATACANTE: ao atingir 200 blocos horizontais de distancia do local onde ela foi colocada, captura (+100 pts) e vence!
     */
    public boolean checkCarrierReachedBase(Player player, Location location) {
        if (!active || player == null || location == null) {
            return false;
        }
        TeamFlag flag = getCarriedFlag(player.getUniqueId());
        if (flag == null) {
            return false;
        }

        Team carrierTeam = teamManager.getPlayerTeam(player.getUniqueId());
        if (carrierTeam == null) {
            return false;
        }

        Location originLoc = flag.getFlagBlockLocation();
        if (originLoc == null || originLoc.getWorld() == null || !originLoc.getWorld().equals(location.getWorld())) {
            return false;
        }

        // Caso 1: O jogador é do time defensor e está trazendo a própria bandeira de volta para onde ela estava!
        if (carrierTeam.getName().equalsIgnoreCase(flag.getTeamName())) {
            Location pedCenter = originLoc.clone().add(0.5, 0.5, 0.5);
            double dist3D = location.distance(pedCenter);
            if (dist3D > RETURN_TO_PEDESTAL_RADIUS) {
                updateBossBar();
                return false;
            }

            removeFlagItemFromPlayer(player, flag.getTeamKey());
            player.removePotionEffect(PotionEffectType.GLOWING);
            flag.pickedUpInsideOwnBase = false;

            returnFlagToBase(flag, player.getName() + " levou a bandeira de " + flag.getTeamName() + " de volta ao pedestal da base!");
            player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.3f);
            updateBossBar();
            return true;
        }

        // Caso 2: Jogador atacante levando a bandeira para longe (>= 200 blocos horizontais do pedestal)!
        double horizontalDist = getHorizontalDistanceFromOrigin(originLoc, location);
        if (horizontalDist < CAPTURE_ESCAPE_DISTANCE) {
            updateBossBar();
            return false;
        }

        removeFlagItemFromPlayer(player, flag.getTeamKey());
        player.removePotionEffect(PotionEffectType.GLOWING);

        flag.status = FlagStatus.CAPTURED;
        flag.carrierId = null;
        flag.pickedUpInsideOwnBase = false;
        flag.capturedByTeamName = carrierTeam.getName();
        flag.capturedByPlayerName = player.getName();

        restoreOriginalBaseBlocks(flag);

        teamManager.awardTeamPoints(
                carrierTeam,
                POINTS_CAPTURE_FLAG,
                "Levou a bandeira do time " + flag.getTeamName() + " a " + (int) CAPTURE_ESCAPE_DISTANCE + " blocos de distância por " + player.getName() + "!"
        );

        Team victimTeam = teamManager.getTeamByName(flag.getTeamKey());
        Component victimTag = victimTeam != null ? victimTeam.getFormattedTag() : Component.text("[" + flag.getTeamName() + "]", NamedTextColor.RED);
        NamedTextColor victimColor = (victimTeam != null && victimTeam.getColor() != null) ? victimTeam.getColor() : NamedTextColor.RED;

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("🏆 BANDEIRA CAPTURADA! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(carrierTeam.getFormattedTag())
                .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" levou a bandeira de ", NamedTextColor.WHITE))
                .append(victimTag)
                .append(Component.text(" " + flag.getTeamName(), victimColor, TextDecoration.BOLD))
                .append(Component.text(" a " + (int) CAPTURE_ESCAPE_DISTANCE + " blocos de distância e garantiu ", NamedTextColor.WHITE))
                .append(Component.text("+" + POINTS_CAPTURE_FLAG + " PONTOS!", NamedTextColor.GREEN, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.empty());

        spawnVictoryFirework(player.getLocation(), carrierTeam.getColor());
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.playSound(online.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.85f, 1.15f);
        }

        updateBossBar();
        updateAllPlayerCompasses();
        if (shouldAutoFinishEvent()) {
            finishEventWithRewards();
        }
        return true;
    }

    /**
     * Chamado quando o portador da bandeira morre ou desconecta.
     * A bandeira fica dropada no chao ate que alguem (defensor ou atacante) a pegue.
     */
    public void handleCarrierLostFlag(Player carrier, Location dropLoc) {
        if (!active || carrier == null) {
            return;
        }
        TeamFlag flag = getCarriedFlag(carrier.getUniqueId());
        if (flag == null) {
            return;
        }

        removeFlagItemFromPlayer(carrier, flag.getTeamKey());
        carrier.removePotionEffect(PotionEffectType.GLOWING);

        World world = dropLoc != null ? dropLoc.getWorld() : null;
        if (world == null || dropLoc.getBlockY() <= world.getMinHeight()) {
            returnFlagToBase(flag, "O portador " + carrier.getName() + " caiu no void e a bandeira de " + flag.getTeamName() + " voltou para a base!");
            return;
        }

        Team victimTeam = teamManager.getTeamByName(flag.getTeamKey());
        NamedTextColor victimColor = (victimTeam != null && victimTeam.getColor() != null) ? victimTeam.getColor() : NamedTextColor.GOLD;

        spawnDroppedFlagEntity(flag, dropLoc, victimColor);

        flag.status = FlagStatus.DROPPED;
        flag.carrierId = null;
        flag.carrierName = null;
        flag.carrierTeamName = null;
        flag.pickedUpInsideOwnBase = false;
        flag.droppedRemainingSeconds = 0;

        spawnOrUpdateBaseHologram(flag, victimTeam);
        int dist = getFlagDistanceBlocks(flag);

        Bukkit.broadcast(Component.text("🚩 BANDEIRA NO CHÃO! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(carrier.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" perdeu a bandeira de ", NamedTextColor.WHITE))
                .append(Component.text(flag.getTeamName(), victimColor, TextDecoration.BOLD))
                .append(Component.text(" a " + dist + "/" + (int) CAPTURE_ESCAPE_DISTANCE + "m (X: " + dropLoc.getBlockX() + ", Y: " + dropLoc.getBlockY() + ", Z: " + dropLoc.getBlockZ() + ")! ", NamedTextColor.GRAY))
                .append(Component.text("(Atacantes: levem a 200m | Defensores: devolvam ao pedestal!)", NamedTextColor.YELLOW)));
        updateBossBar();
        updateAllPlayerCompasses();
    }

    private void spawnDroppedFlagEntity(TeamFlag flag, Location dropLoc, NamedTextColor victimColor) {
        removeDroppedFlagEntity(flag);
        World world = dropLoc.getWorld();
        if (world == null) {
            return;
        }
        if (!world.isChunkLoaded(dropLoc.getBlockX() >> 4, dropLoc.getBlockZ() >> 4)) {
            world.getChunkAt(dropLoc.getBlockX() >> 4, dropLoc.getBlockZ() >> 4).load();
        }
        ItemStack flagStack = createFlagItem(flag);
        Item dropped = world.dropItem(dropLoc.clone().add(0, 0.4, 0), flagStack);
        dropped.setInvulnerable(true);
        dropped.setGlowing(true);
        dropped.setUnlimitedLifetime(true);
        dropped.setPersistent(false);
        dropped.setPickupDelay(15);
        dropped.customName(Component.text("🚩 Bandeira de " + flag.getTeamName() + " (Pegue!)", victimColor, TextDecoration.BOLD));
        dropped.setCustomNameVisible(true);

        flag.droppedItemEntityId = dropped.getUniqueId();
        flag.droppedLocation = dropped.getLocation();
    }

    /**
     * Chamado quando um jogador passa por cima de uma bandeira caida no chao.
     * - Time defensor: pega e precisa levar de volta ao pedestal original da base.
     * - Time atacante: pega e precisa levar a 200 blocos de distancia do pedestal original.
     */
    public void handlePickupDroppedFlag(Player player, Item itemEntity, String flagTeamKey) {
        if (!active || player == null || itemEntity == null || flagTeamKey == null) {
            return;
        }
        if (player.isDead() || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            return;
        }

        TeamFlag flag = flagsByTeamKey.get(flagTeamKey.toLowerCase(Locale.ROOT));
        if (flag == null || flag.getStatus() != FlagStatus.DROPPED) {
            itemEntity.remove();
            return;
        }

        Team playerTeam = teamManager.getPlayerTeam(player.getUniqueId());
        if (playerTeam == null) {
            player.sendActionBar(Component.text("🚩 Você precisa estar em um time (/team) para pegar a bandeira!", NamedTextColor.RED));
            return;
        }

        if (isCarryingFlag(player.getUniqueId())) {
            player.sendActionBar(Component.text("🚩 Você já está carregando a bandeira!", NamedTextColor.RED));
            return;
        }
        if (player.getInventory().firstEmpty() == -1) {
            player.sendActionBar(Component.text("🚩 Seu inventário está cheio! Libere 1 slot para pegar a bandeira!", NamedTextColor.RED));
            return;
        }

        boolean isOwnerTeam = playerTeam.getName().equalsIgnoreCase(flag.getTeamName());

        itemEntity.remove();
        flag.droppedItemEntityId = null;
        flag.droppedLocation = null;
        flag.droppedRemainingSeconds = 0;
        flag.status = FlagStatus.CARRIED;
        flag.carrierId = player.getUniqueId();
        flag.carrierName = player.getName();
        flag.carrierTeamName = playerTeam.getName();
        flag.pickedUpInsideOwnBase = false;

        player.getInventory().addItem(createFlagItem(flag));
        if (player.isGliding()) {
            player.setGliding(false);
        }
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 60, 0, false, false, true));

        Team victimTeam = teamManager.getTeamByName(flag.getTeamKey());
        spawnOrUpdateBaseHologram(flag, victimTeam);
        NamedTextColor victimColor = (victimTeam != null && victimTeam.getColor() != null) ? victimTeam.getColor() : NamedTextColor.RED;
        int dist = getFlagDistanceBlocks(flag);

        if (isOwnerTeam) {
            Bukkit.broadcast(Component.text("🛡 DEVOLVENDO BANDEIRA! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                    .append(playerTeam.getFormattedTag())
                    .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" pegou a bandeira caída de ", NamedTextColor.WHITE))
                    .append(Component.text(flag.getTeamName(), victimColor, TextDecoration.BOLD))
                    .append(Component.text(" (" + dist + "m da base) e está levando de volta ao pedestal!", NamedTextColor.WHITE)));
        } else {
            Bukkit.broadcast(Component.text("🚩 BANDEIRA PEGA! ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(playerTeam.getFormattedTag())
                    .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" pegou a bandeira caída de ", NamedTextColor.WHITE))
                    .append(Component.text(flag.getTeamName(), victimColor, TextDecoration.BOLD))
                    .append(Component.text(" (" + dist + "/" + (int) CAPTURE_ESCAPE_DISTANCE + "m) e está fugindo!", NamedTextColor.WHITE)));
        }

        updateBossBar();
        updateAllPlayerCompasses();
        checkCarrierReachedBase(player, player.getLocation());
    }

    public void returnFlagToBase(TeamFlag flag, String reasonMessage) {
        if (flag == null || flag.getStatus() == FlagStatus.CAPTURED) {
            return;
        }
        removeDroppedFlagEntity(flag);
        Team team = teamManager.getTeamByName(flag.getTeamKey());
        placeFlagAtBase(flag, team, false);

        NamedTextColor color = (team != null && team.getColor() != null) ? team.getColor() : NamedTextColor.GREEN;
        Bukkit.broadcast(Component.text("🛡 BANDEIRA RECUPERADA! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                .append(Component.text(reasonMessage, color)));
        updateBossBar();
        updateAllPlayerCompasses();
        if (shouldAutoFinishEvent()) {
            finishEventWithRewards();
        }
    }

    /**
     * Valida se a entidade Item no chao corresponde a bandeira oficialmente dropada no CTF ativo
     * (bloqueia reuso de bandeiras antigas ou duplicadas).
     */
    public boolean isActiveDroppedFlagEntity(UUID entityId, String flagTeamKey) {
        if (!active || entityId == null || flagTeamKey == null) {
            return false;
        }
        TeamFlag flag = flagsByTeamKey.get(flagTeamKey.toLowerCase(Locale.ROOT));
        return flag != null
                && flag.status == FlagStatus.DROPPED
                && flag.droppedItemEntityId != null
                && flag.droppedItemEntityId.equals(entityId);
    }

    public void removeFlagItemFromPlayer(Player player, String flagTeamKey) {
        if (player == null) {
            return;
        }
        java.util.function.Predicate<ItemStack> matcher = item -> {
            if (!isCtfFlagItem(item)) {
                return false;
            }
            String key = getFlagTeamKeyFromItem(item);
            return flagTeamKey == null || (key != null && key.equalsIgnoreCase(flagTeamKey));
        };
        PlayerInventory inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (matcher.test(inv.getItem(i))) {
                inv.setItem(i, null);
            }
        }
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(inv, matcher);
        ItemStack cursor = player.getItemOnCursor();
        if (matcher.test(cursor)) {
            player.setItemOnCursor(null);
        } else if (EventItemProtectionUtil.stripMatchingFromBundleStack(cursor, matcher)) {
            player.setItemOnCursor(cursor);
        }
    }

    public void removeAllFlagItemsFromPlayer(Player player) {
        removeFlagItemFromPlayer(player, null);
    }

    private void spawnVictoryFirework(Location loc, NamedTextColor teamColor) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        Firework fw = world.spawn(loc.clone().add(0, 1, 0), Firework.class);
        FireworkMeta meta = fw.getFireworkMeta();
        meta.addEffect(FireworkEffect.builder()
                .withColor(mapNamedColorToBukkitColor(teamColor))
                .withFade(Color.YELLOW)
                .with(FireworkEffect.Type.BALL_LARGE)
                .trail(true)
                .flicker(true)
                .build());
        meta.setPower(1);
        fw.setFireworkMeta(meta);
    }

    public static Material mapColorToBanner(NamedTextColor color) {
        if (color == NamedTextColor.RED || color == NamedTextColor.DARK_RED) {
            return Material.RED_BANNER;
        } else if (color == NamedTextColor.BLUE || color == NamedTextColor.DARK_BLUE) {
            return Material.BLUE_BANNER;
        } else if (color == NamedTextColor.AQUA) {
            return Material.LIGHT_BLUE_BANNER;
        } else if (color == NamedTextColor.DARK_AQUA) {
            return Material.CYAN_BANNER;
        } else if (color == NamedTextColor.GREEN) {
            return Material.LIME_BANNER;
        } else if (color == NamedTextColor.DARK_GREEN) {
            return Material.GREEN_BANNER;
        } else if (color == NamedTextColor.YELLOW) {
            return Material.YELLOW_BANNER;
        } else if (color == NamedTextColor.GOLD) {
            return Material.ORANGE_BANNER;
        } else if (color == NamedTextColor.LIGHT_PURPLE) {
            return Material.MAGENTA_BANNER;
        } else if (color == NamedTextColor.DARK_PURPLE) {
            return Material.PURPLE_BANNER;
        } else if (color == NamedTextColor.GRAY) {
            return Material.LIGHT_GRAY_BANNER;
        } else if (color == NamedTextColor.DARK_GRAY) {
            return Material.GRAY_BANNER;
        } else if (color == NamedTextColor.BLACK) {
            return Material.BLACK_BANNER;
        }
        return Material.WHITE_BANNER;
    }

    public static Material mapColorToWool(NamedTextColor color) {
        if (color == NamedTextColor.RED || color == NamedTextColor.DARK_RED) {
            return Material.RED_WOOL;
        } else if (color == NamedTextColor.BLUE || color == NamedTextColor.DARK_BLUE) {
            return Material.BLUE_WOOL;
        } else if (color == NamedTextColor.AQUA) {
            return Material.LIGHT_BLUE_WOOL;
        } else if (color == NamedTextColor.DARK_AQUA) {
            return Material.CYAN_WOOL;
        } else if (color == NamedTextColor.GREEN) {
            return Material.LIME_WOOL;
        } else if (color == NamedTextColor.DARK_GREEN) {
            return Material.GREEN_WOOL;
        } else if (color == NamedTextColor.YELLOW) {
            return Material.YELLOW_WOOL;
        } else if (color == NamedTextColor.GOLD) {
            return Material.ORANGE_WOOL;
        } else if (color == NamedTextColor.LIGHT_PURPLE) {
            return Material.MAGENTA_WOOL;
        } else if (color == NamedTextColor.DARK_PURPLE) {
            return Material.PURPLE_WOOL;
        } else if (color == NamedTextColor.GRAY) {
            return Material.LIGHT_GRAY_WOOL;
        } else if (color == NamedTextColor.DARK_GRAY) {
            return Material.GRAY_WOOL;
        } else if (color == NamedTextColor.BLACK) {
            return Material.BLACK_WOOL;
        }
        return Material.WHITE_WOOL;
    }

    public static Color mapNamedColorToBukkitColor(NamedTextColor color) {
        if (color == null) {
            return Color.WHITE;
        }
        return Color.fromRGB(color.value());
    }
}
