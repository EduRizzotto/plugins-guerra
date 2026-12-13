package com.eduardo.teams.bankheist;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.XaeroWaypointUtil;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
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
import org.bukkit.block.Chest;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Evento Roubo ao Banco (/banco):
 * - Gera um Banco Central Monumental (25x14x27) em quartzo, ardosia e ouro com cupula iluminada e Cofre Blindado.
 * - Existem 4 Travas de Seguranca (blocos de Redstone nas 4 alas do banco); quebrar cada trava da +5 pts e aciona guardas!
 * - Ao quebrar as 4 travas, a porta blindada do cofre explode e libera 3 Baus do Tesouro (com minerios 3x) + o Tesouro Principal (+45 pts).
 * - Apos roubar o Tesouro Principal, inicia contagem de 45s de saque/fuga antes do Banco desaparecer e restaurar 100% do terreno.
 */
public class BankHeistManager {

    public static final int EVENT_DURATION_SECONDS = 12 * 60; // 12 minutos
    public static final int POST_STEAL_LOOT_SECONDS = 45;
    public static final int HALF_X = 12;
    public static final int HALF_Z = 13;
    public static final int MIN_SPAWN_RADIUS = 180;
    public static final int MAX_SPAWN_RADIUS = 850;

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey bankHoloKey;
    private final NamespacedKey bankGuardKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private World world;
    private Location bankCenter;
    private int secondsRemaining = 0;
    private int compassTickCounter = 0;

    private int locksBroken = 0;
    private boolean vaultOpened = false;
    private boolean mainTreasureStolen = false;

    private final Map<Location, Integer> activeLockBlocks = new HashMap<>();
    private final Map<Integer, UUID> lockHolograms = new HashMap<>();
    private final List<Location> vaultDoorBlocks = new ArrayList<>();
    private final Set<Location> vaultChestLocations = new HashSet<>();
    private Location mainTreasureLocation;
    private UUID vaultHologramId;
    private UUID entranceHologramId;

    private final Set<UUID> spawnedGuards = new HashSet<>();
    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedBlocks = new HashSet<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public BankHeistManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.bankHoloKey = new NamespacedKey(plugin, "bank_hologram");
        this.bankGuardKey = new NamespacedKey(plugin, "bank_guard");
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

    public boolean isVaultOpened() {
        return vaultOpened;
    }

    public boolean isLockBlock(Block block) {
        return active && block != null && activeLockBlocks.containsKey(normalizeBlockLocation(block.getLocation()));
    }

    public boolean isMainTreasureBlock(Block block) {
        return active && block != null && mainTreasureLocation != null
                && normalizeBlockLocation(block.getLocation()).equals(mainTreasureLocation);
    }

    public boolean isVaultChest(Block block) {
        return active && block != null && vaultChestLocations.contains(normalizeBlockLocation(block.getLocation()));
    }

    public boolean isProtectedStructureBlock(Block block) {
        if (!active || block == null) {
            return false;
        }
        Location norm = normalizeBlockLocation(block.getLocation());
        return protectedBlocks.contains(norm) && !activeLockBlocks.containsKey(norm);
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Construindo o Banco Central...";
        }
        if (!active) {
            return "Nenhum evento Roubo ao Banco ativo no momento.";
        }
        String state = mainTreasureStolen ? "Cofre saqueado (encerrando)" : (vaultOpened ? "COFRE ABERTO!" : "Travas quebradas: " + locksBroken + "/4");
        return state + " | Local: " + formatCoords(bankCenter) + " | Tempo: " + formatTime(secondsRemaining);
    }

    public boolean startEvent(Location optionalCenter) {
        World overworld = (optionalCenter != null
                && optionalCenter.getWorld() != null
                && optionalCenter.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalCenter.getWorld()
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

        if (optionalCenter != null) {
            Location fixed = new Location(overworld,
                    optionalCenter.getBlockX(),
                    findSafeSurfaceY(overworld, optionalCenter.getBlockX(), optionalCenter.getBlockZ()),
                    optionalCenter.getBlockZ());
            preloadAndActivateBank(overworld, fixed);
        } else {
            findSafeLocationAsync(overworld, 0, chosen -> {
                if (!plugin.isEnabled()) {
                    this.startingAsync = false;
                    return;
                }
                preloadAndActivateBank(overworld, chosen);
            });
        }
        return true;
    }

    private void preloadAndActivateBank(World w, Location center) {
        List<CompletableFuture<?>> futures = new ArrayList<>();
        int cx = center.getBlockX();
        int cz = center.getBlockZ();
        for (int chunkX = (cx - HALF_X - 2) >> 4; chunkX <= (cx + HALF_X + 2) >> 4; chunkX++) {
            for (int chunkZ = (cz - HALF_Z - 2) >> 4; chunkZ <= (cz + HALF_Z + 2) >> 4; chunkZ++) {
                futures.add(w.getChunkAtAsync(chunkX, chunkZ));
            }
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    activateBankAt(w, center);
                })
        );
    }

    private void activateBankAt(World w, Location center) {
        this.world = w;
        this.bankCenter = normalizeBlockLocation(center);
        this.secondsRemaining = EVENT_DURATION_SECONDS;
        this.compassTickCounter = 0;
        this.locksBroken = 0;
        this.vaultOpened = false;
        this.mainTreasureStolen = false;

        this.activeLockBlocks.clear();
        this.lockHolograms.clear();
        this.vaultDoorBlocks.clear();
        this.vaultChestLocations.clear();
        this.spawnedGuards.clear();
        this.originalBlocks.clear();
        this.protectedBlocks.clear();
        this.active = true;

        buildGrandBankStructure();
        spawnInitialGuards();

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
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏦 ROUBO AO BANCO CENTRAL INICIADO!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 📍 Localização: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(this.bankCenter), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" 🔓 Quebre as 4 Travas de Segurança (+", NamedTextColor.WHITE)
                .append(Component.text(TeamManager.POINTS_BANK_LOCK + " pts", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" cada) para explodir o Cofre Blindado!", NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.text(" 💰 Tesouro Principal do Cofre: +", NamedTextColor.GOLD)
                .append(Component.text(TeamManager.POINTS_BANK_VAULT + " pts", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" + 3 Baús recheados de ouro e diamantes (3x)!", NamedTextColor.GOLD)));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Banco-Central", "BC", this.bankCenter, XaeroWaypointUtil.COLOR_GOLD);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 0.9f, 0.95f);
        }

        if (compassManager != null) {
            compassManager.giveOrUpdateAllPlayers(CompassEventType.BANK_HEIST, this.bankCenter, "Banco Central (Travas 0/4)");
        }
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    public boolean handleLockBroken(Player player, Block block) {
        if (!active || player == null || block == null) {
            return false;
        }
        Location norm = normalizeBlockLocation(block.getLocation());
        Integer lockNum = activeLockBlocks.get(norm);
        if (lockNum == null) {
            return false;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendActionBar(Component.text("🏦 Você precisa pertencer a um time (/team) para invadir o Banco!", NamedTextColor.RED));
            return false;
        }

        activeLockBlocks.remove(norm);
        locksBroken++;

        // Muda o bloco da trava para Esmeralda (desativada) e protege
        block.setType(Material.EMERALD_BLOCK, false);
        protectedBlocks.add(norm);
        removeHologram(lockHolograms.remove(lockNum));

        teamManager.awardTeamPoints(team, TeamManager.POINTS_BANK_LOCK,
                "Quebrou a Trava #" + lockNum + " do Banco Central (" + player.getName() + ")");

        world.playSound(norm, Sound.BLOCK_BELL_USE, SoundCategory.BLOCKS, 2.5f, 1.3f);
        world.spawnParticle(Particle.ELECTRIC_SPARK, norm.clone().add(0.5, 0.5, 0.5), 25, 0.4, 0.4, 0.4, 0.08);

        Bukkit.broadcast(Component.text("🚨 [ROUBO AO BANCO] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(team.getFormattedTag())
                .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" desativou a Trava #" + lockNum + " (" + locksBroken + "/4)!", NamedTextColor.WHITE)));

        if (locksBroken == 2) {
            spawnReinforcementGuards();
        }
        if (locksBroken >= 4 && !vaultOpened) {
            openArmoredVault();
        }
        updateBossBar();
        return true;
    }

    private void openArmoredVault() {
        this.vaultOpened = true;
        Location doorCenter = bankCenter.clone().add(0.5, 3.0, 6.5);
        world.strikeLightningEffect(doorCenter);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, doorCenter, 3, 1.5, 1.5, 0.5, 0.0);
        world.playSound(doorCenter, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 3.0f, 0.65f);

        for (Location dLoc : vaultDoorBlocks) {
            dLoc.getBlock().setType(Material.AIR, false);
        }

        // Spawna 2 Golems de Ferro guardioes dentro da camara
        Location g1 = bankCenter.clone().add(-3.0, 1.2, 9.0);
        Location g2 = bankCenter.clone().add(3.0, 1.2, 9.0);
        spawnGuard(g1, EntityType.IRON_GOLEM, "🛡 Guardião Blindado do Cofre");
        spawnGuard(g2, EntityType.IRON_GOLEM, "🛡 Guardião Blindado do Cofre");

        updateVaultHologram();

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("🔓 [ROUBO AO BANCO] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                .append(Component.text("AS 4 TRAVAS FORAM QUEBRADAS! A PORTA DO COFRE BLINDADO SE ABRIU!", NamedTextColor.GOLD, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_BREAK_BLOCK, SoundCategory.MASTER, 0.7f, 0.8f);
        }
    }

    public void handleMainTreasureClaim(Player player) {
        if (!active || player == null || mainTreasureStolen) {
            return;
        }
        if (!vaultOpened) {
            player.sendActionBar(Component.text("🔒 Quebre as 4 Travas de Segurança primeiro para abrir o Cofre!", NamedTextColor.RED));
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendActionBar(Component.text("🏦 Você precisa pertencer a um time (/team) para roubar o Cofre!", NamedTextColor.RED));
            return;
        }

        this.mainTreasureStolen = true;
        if (mainTreasureLocation != null) {
            mainTreasureLocation.getBlock().setType(Material.AIR, false);
            world.spawnParticle(Particle.TOTEM_OF_UNDYING, mainTreasureLocation.clone().add(0.5, 0.8, 0.5), 60, 1.0, 1.0, 1.0, 0.15);
            world.playSound(mainTreasureLocation, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 2.0f, 1.15f);
        }

        teamManager.awardTeamPoints(team, TeamManager.POINTS_BANK_VAULT,
                "Roubou o Tesouro Principal do Banco Central (" + player.getName() + ")");

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 💰 COFRE CENTRAL ROUBADO!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏆 ", NamedTextColor.GRAY)
                .append(team.getFormattedTag())
                .append(Component.text(" " + player.getName(), NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" saqueou o Tesouro Principal e garantiu ", NamedTextColor.YELLOW))
                .append(Component.text("+" + TeamManager.POINTS_BANK_VAULT + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" ⏳ O Banco fechará em " + POST_STEAL_LOOT_SECONDS + "s — aproveitem para saquear os 3 baús!", NamedTextColor.AQUA));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER, 0.9f, 1.1f);
        }

        if (secondsRemaining > POST_STEAL_LOOT_SECONDS) {
            secondsRemaining = POST_STEAL_LOOT_SECONDS;
        }
        updateVaultHologram();
        updateBossBar();
    }

    private void tickSecond() {
        if (!active) {
            return;
        }
        secondsRemaining--;

        if (isChunkLoaded(bankCenter) && bankCenter.getChunk().isEntitiesLoaded()) {
            for (Location lockLoc : activeLockBlocks.keySet()) {
                world.spawnParticle(Particle.FLAME, lockLoc.clone().add(0.5, 0.7, 0.5), 3, 0.25, 0.25, 0.25, 0.01);
            }
            if (vaultOpened && !mainTreasureStolen && mainTreasureLocation != null) {
                world.spawnParticle(Particle.HAPPY_VILLAGER, mainTreasureLocation.clone().add(0.5, 0.8, 0.5), 6, 0.4, 0.4, 0.4, 0.02);
            }
            updateGuardTargets();
        }

        updateBossBar();

        compassTickCounter++;
        if (compassTickCounter >= 3) {
            compassTickCounter = 0;
            if (compassManager != null) {
                String lbl = mainTreasureStolen ? "Banco (Saqueando)" : (vaultOpened ? "COFRE ABERTO!" : "Banco (Travas " + locksBroken + "/4)");
                compassManager.giveOrUpdateAllPlayers(CompassEventType.BANK_HEIST, bankCenter, lbl);
            }
        }

        if (secondsRemaining <= 0) {
            Bukkit.broadcast(Component.text("🏦 [Roubo ao Banco] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("O Banco Central foi encerrado e o terreno restaurado!", NamedTextColor.GREEN)));
            stopEvent(false);
        }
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

        if (world != null && bankCenter != null) {
            int cx = bankCenter.getBlockX() >> 4;
            int cz = bankCenter.getBlockZ() >> 4;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    org.bukkit.Chunk ch = world.getChunkAt(cx + dx, cz + dz);
                    if (!ch.isLoaded()) {
                        ch.load();
                    }
                    for (Entity ent : ch.getEntities()) {
                        if (isBankGuard(ent) || spawnedGuards.contains(ent.getUniqueId())
                                || lockHolograms.containsValue(ent.getUniqueId())
                                || ent.getUniqueId().equals(vaultHologramId)
                                || ent.getUniqueId().equals(entranceHologramId)) {
                            ent.remove();
                        }
                    }
                }
            }
        }

        for (UUID gId : spawnedGuards) {
            Entity e = Bukkit.getEntity(gId);
            if (e != null && e.isValid()) {
                e.remove();
            }
        }
        spawnedGuards.clear();

        for (UUID hId : lockHolograms.values()) {
            removeHologram(hId);
        }
        lockHolograms.clear();
        removeHologram(vaultHologramId);
        removeHologram(entranceHologramId);
        vaultHologramId = null;
        entranceHologramId = null;

        // Limpa baus antes de restaurar para nao dropar itens no chao
        for (Location cLoc : vaultChestLocations) {
            if (cLoc.getWorld() != null && cLoc.getBlock().getState() instanceof Chest ch) {
                ch.getBlockInventory().clear();
            }
        }
        vaultChestLocations.clear();

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.BANK_HEIST);
        }

        restoreAllBlocksSafely();
        activeLockBlocks.clear();
        vaultDoorBlocks.clear();
        mainTreasureLocation = null;

        if (announceCancel) {
            Bukkit.broadcast(Component.text("🏦 [Roubo ao Banco] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("O evento Roubo ao Banco foi encerrado por um administrador.", NamedTextColor.YELLOW)));
        }
    }

    public void shutdown() {
        stopEvent(false);
    }

    public void handlePlayerJoin(Player player) {
        if (!active || player == null) {
            return;
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
    }

    public boolean isBankGuard(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(bankGuardKey, PersistentDataType.BYTE);
    }

    public void cleanupOrphansInChunk(org.bukkit.Chunk chunk) {
        if (chunk == null || active) {
            return;
        }
        for (Entity e : chunk.getEntities()) {
            if (isBankGuard(e)) {
                e.remove();
            }
        }
    }

    // =========================================================================
    // CONSTRUCAO DO BANCO CENTRAL MONUMENTAL (25 x 14 x 27)
    // =========================================================================

    private void buildGrandBankStructure() {
        int cx = bankCenter.getBlockX();
        int cy = bankCenter.getBlockY();
        int cz = bankCenter.getBlockZ();

        // 1. Fundacao de nivelamento + piso nobre + limpeza interna ate altura 14
        for (int dx = -HALF_X; dx <= HALF_X; dx++) {
            for (int dz = -HALF_Z; dz <= HALF_Z; dz++) {
                // Fundacao solida ate 3 blocos abaixo caso esteja em terreno irregular
                for (int down = -1; down >= -3; down--) {
                    Block below = world.getBlockAt(cx + dx, cy + down, cz + dz);
                    if (below.getType().isAir() || below.isLiquid()) {
                        setBankBlock(cx + dx, cy + down, cz + dz, Material.POLISHED_DEEPSLATE);
                    }
                }
                // Piso do Banco
                Material floorMat;
                if (Math.abs(dx) <= 1 && dz >= -12 && dz <= 5) {
                    floorMat = Material.RED_WOOL; // Tapete vermelho central
                } else if (dz >= 7 && Math.abs(dx) <= 5) {
                    floorMat = ((dx + dz) % 2 == 0) ? Material.POLISHED_BLACKSTONE : Material.GOLD_BLOCK; // Piso do Cofre
                } else {
                    floorMat = ((dx + dz) % 2 == 0) ? Material.SMOOTH_QUARTZ : Material.POLISHED_ANDESITE;
                }
                setBankBlock(cx + dx, cy, cz + dz, floorMat);

                // Limpa o interior
                for (int dy = 1; dy <= 14; dy++) {
                    Block b = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!b.getType().isAir()) {
                        setBankBlock(cx + dx, cy + dy, cz + dz, Material.AIR);
                    }
                }
            }
        }

        // 2. Paredes externas monumentais (altura 9) com colunas de quartzo e detalhes de ouro
        for (int dy = 1; dy <= 9; dy++) {
            for (int dx = -HALF_X; dx <= HALF_X; dx++) {
                for (int dz = -HALF_Z; dz <= HALF_Z; dz++) {
                    boolean onWallX = Math.abs(dx) == HALF_X;
                    boolean onWallZ = Math.abs(dz) == HALF_Z;
                    if (!onWallX && !onWallZ) {
                        continue;
                    }
                    // Entrada principal grandiosa na frente (dz == -HALF_Z, dx = -3..3, dy = 1..5)
                    if (dz == -HALF_Z && Math.abs(dx) <= 3 && dy <= 5) {
                        continue;
                    }
                    // Duas entradas laterais (dx == +-HALF_X, dz = -2..2, dy = 1..4)
                    if (onWallX && Math.abs(dz) <= 2 && dy <= 4) {
                        continue;
                    }
                    // Janelas envidracadas altas na fachada e laterais
                    boolean isWindow = (dy >= 4 && dy <= 7) && ((onWallX && Math.abs(dz) % 4 == 0) || (onWallZ && Math.abs(dx) % 4 == 0 && dz < 0));
                    Material wallMat;
                    if (dy == 1 || dy == 9) {
                        wallMat = Material.POLISHED_DEEPSLATE;
                    } else if (dy == 8) {
                        wallMat = Material.GOLD_BLOCK; // Friso dourado monumental
                    } else if (isWindow) {
                        wallMat = Material.YELLOW_STAINED_GLASS;
                    } else if ((onWallX && Math.abs(dz) % 4 == 2) || (onWallZ && Math.abs(dx) % 4 == 2)) {
                        wallMat = Material.QUARTZ_PILLAR;
                    } else {
                        wallMat = Material.SMOOTH_QUARTZ;
                    }
                    setBankBlock(cx + dx, cy + dy, cz + dz, wallMat);
                }
            }
        }

        // 3. Teto + Cupula Central Iluminada (dy = 10..13)
        for (int dx = -HALF_X; dx <= HALF_X; dx++) {
            for (int dz = -HALF_Z; dz <= HALF_Z; dz++) {
                double distCenter = Math.hypot(dx, dz + 2);
                if (distCenter <= 6.5) {
                    int domeY = 10 + (int) Math.round(3.0 * (1.0 - (distCenter / 6.5) * (distCenter / 6.5)));
                    Material domeMat = (distCenter <= 2.2) ? Material.SEA_LANTERN
                            : ((Math.abs(dx) == Math.abs(dz + 2)) ? Material.GOLD_BLOCK : Material.LIGHT_BLUE_STAINED_GLASS);
                    setBankBlock(cx + dx, cy + domeY, cz + dz, domeMat);
                } else {
                    Material roofMat = (Math.abs(dx) == HALF_X || Math.abs(dz) == HALF_Z) ? Material.GOLD_BLOCK : Material.POLISHED_DEEPSLATE;
                    setBankBlock(cx + dx, cy + 10, cz + dz, roofMat);
                }
            }
        }

        // 4. Colunas internas monumentais no salao principal
        int[][] innerCols = {{-6, -7}, {6, -7}, {-6, 0}, {6, 0}};
        for (int[] col : innerCols) {
            for (int dy = 1; dy <= 9; dy++) {
                Material m = (dy == 1 || dy == 9) ? Material.GOLD_BLOCK : ((dy == 5) ? Material.SEA_LANTERN : Material.QUARTZ_PILLAR);
                setBankBlock(cx + col[0], cy + dy, cz + col[1], m);
            }
        }

        // 5. Camara do Cofre Blindado (dz = 6..12, dx = -6..6, dy = 1..7)
        for (int dy = 1; dy <= 7; dy++) {
            for (int dx = -6; dx <= 6; dx++) {
                for (int dz = 6; dz <= 12; dz++) {
                    boolean isFront = (dz == 6);
                    boolean isSide = (Math.abs(dx) == 6);
                    boolean isBack = (dz == 12);
                    boolean isCeiling = (dy == 7);
                    if (!isFront && !isSide && !isBack && !isCeiling) {
                        continue;
                    }
                    // Porta blindada central (dx = -2..2, dy = 1..4, dz = 6) -> abre ao quebrar as 4 travas!
                    if (isFront && Math.abs(dx) <= 2 && dy <= 4) {
                        Material doorMat = (Math.abs(dx) == 2 || dy == 4) ? Material.IRON_BLOCK : Material.IRON_BARS;
                        Location dLoc = setBankBlock(cx + dx, cy + dy, cz + dz, doorMat);
                        if (dLoc != null) {
                            vaultDoorBlocks.add(dLoc);
                        }
                    } else {
                        Material vaultMat = ((dx + dy + dz) % 3 == 0) ? Material.OBSIDIAN : Material.IRON_BLOCK;
                        setBankBlock(cx + dx, cy + dy, cz + dz, vaultMat);
                    }
                }
            }
        }

        // Iluminacao e pilhas decorativas de ouro dentro do Cofre
        setBankBlock(cx - 4, cy + 1, cz + 11, Material.GOLD_BLOCK);
        setBankBlock(cx - 4, cy + 2, cz + 11, Material.GOLD_BLOCK);
        setBankBlock(cx + 4, cy + 1, cz + 11, Material.GOLD_BLOCK);
        setBankBlock(cx + 4, cy + 2, cz + 11, Material.GOLD_BLOCK);
        setBankBlock(cx, cy + 6, cz + 9, Material.SEA_LANTERN);

        // 6. 3 Baus do Cofre (com minerios 3x, sem triplicar Netherite!)
        int[][] chestCoords = {{-3, 1, 10}, {3, 1, 10}, {0, 1, 11}};
        for (int[] cc : chestCoords) {
            Location cLoc = setBankBlock(cx + cc[0], cy + cc[1], cz + cc[2], Material.CHEST);
            if (cLoc != null) {
                vaultChestLocations.add(cLoc);
                if (cLoc.getBlock().getState() instanceof Chest ch) {
                    ch.customName(Component.text("💰 Baú do Cofre Central", NamedTextColor.GOLD, TextDecoration.BOLD));
                    ch.update();
                    fillVaultChestLoot(ch.getBlockInventory());
                }
            }
        }

        // 7. Tesouro Principal no pedestal central do Cofre (0, 2, 9)
        setBankBlock(cx, cy + 1, cz + 9, Material.POLISHED_BLACKSTONE);
        this.mainTreasureLocation = setBankBlock(cx, cy + 2, cz + 9, Material.RAW_GOLD_BLOCK);

        // 8. As 4 Travas de Seguranca (nas 4 alas do banco)
        int[][] lockCoords = {
                {-9, 2, -8},
                {9, 2, -8},
                {-9, 2, 3},
                {9, 2, 3}
        };
        for (int i = 0; i < lockCoords.length; i++) {
            int lx = cx + lockCoords[i][0];
            int ly = cy + lockCoords[i][1];
            int lz = cz + lockCoords[i][2];
            setBankBlock(lx, ly - 1, lz, Material.IRON_BLOCK);
            Location lockLoc = setBankBlock(lx, ly, lz, Material.REDSTONE_BLOCK);
            if (lockLoc != null) {
                int lockNum = i + 1;
                activeLockBlocks.put(lockLoc, lockNum);
                spawnLockHologram(lockLoc, lockNum);
            }
        }

        // Holograma na entrada e no Cofre
        TextDisplay entHolo = world.spawn(new Location(world, cx + 0.5, cy + 6.8, cz - HALF_Z - 0.5), TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setSeeThrough(true);
            td.setPersistent(false);
            td.setBackgroundColor(Color.fromARGB(170, 45, 30, 5));
            td.getPersistentDataContainer().set(bankHoloKey, PersistentDataType.BYTE, (byte) 1);
            td.text(Component.text("🏦 BANCO CENTRAL", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Quebre as 4 Travas de Redstone para abrir o Cofre!", NamedTextColor.YELLOW)));
        });
        this.entranceHologramId = entHolo.getUniqueId();
        updateVaultHologram();
    }

    private void spawnInitialGuards() {
        spawnGuard(bankCenter.clone().add(-4.5, 1.2, -4.5), EntityType.VINDICATOR, "🛡 Segurança do Banco");
        spawnGuard(bankCenter.clone().add(4.5, 1.2, -4.5), EntityType.VINDICATOR, "🛡 Segurança do Banco");
        spawnGuard(bankCenter.clone().add(0.5, 1.2, 2.5), EntityType.PILLAGER, "🛡 Guarda Armado do Banco");
    }

    private void spawnReinforcementGuards() {
        spawnGuard(bankCenter.clone().add(-5.5, 1.2, 1.5), EntityType.VINDICATOR, "🛡 Reforço do Banco");
        spawnGuard(bankCenter.clone().add(5.5, 1.2, 1.5), EntityType.PILLAGER, "🛡 Reforço do Banco");
    }

    private void spawnGuard(Location loc, EntityType type, String name) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        Entity e = loc.getWorld().spawnEntity(loc, type);
        if (e instanceof LivingEntity living) {
            living.customName(Component.text(name, NamedTextColor.GOLD, TextDecoration.BOLD));
            living.setCustomNameVisible(true);
            living.setPersistent(false);
            living.getPersistentDataContainer().set(bankGuardKey, PersistentDataType.BYTE, (byte) 1);
            if (living instanceof IronGolem golem) {
                golem.setPlayerCreated(false);
                Player nearest = findNearestSurvivalPlayer(loc, 24.0);
                if (nearest != null) {
                    golem.setTarget(nearest);
                }
            }
            spawnedGuards.add(living.getUniqueId());
        }
    }

    private void updateGuardTargets() {
        spawnedGuards.removeIf(id -> {
            Entity e = Bukkit.getEntity(id);
            return e == null || !e.isValid() || e.isDead();
        });
        for (UUID gId : spawnedGuards) {
            Entity e = Bukkit.getEntity(gId);
            if (e instanceof Mob mob && mob.isValid() && !mob.isDead()) {
                LivingEntity currentTarget = mob.getTarget();
                boolean needsTarget = currentTarget == null
                        || currentTarget.isDead()
                        || !(currentTarget instanceof Player p && p.isOnline() && p.getGameMode() == GameMode.SURVIVAL)
                        || !currentTarget.getWorld().equals(mob.getWorld())
                        || currentTarget.getLocation().distanceSquared(mob.getLocation()) > 24.0 * 24.0;
                if (needsTarget) {
                    Player nearest = findNearestSurvivalPlayer(mob.getLocation(), 24.0);
                    if (nearest != null) {
                        mob.setTarget(nearest);
                    }
                }
            }
        }
    }

    private Player findNearestSurvivalPlayer(Location from, double maxRadius) {
        if (from == null || from.getWorld() == null) {
            return null;
        }
        double bestSq = maxRadius * maxRadius;
        Player best = null;
        for (Player p : from.getWorld().getPlayers()) {
            if (!p.isOnline() || p.isDead() || p.getGameMode() != GameMode.SURVIVAL) {
                continue;
            }
            double dSq = p.getLocation().distanceSquared(from);
            if (dSq < bestSq) {
                bestSq = dSq;
                best = p;
            }
        }
        return best;
    }

    private void fillVaultChestLoot(Inventory inv) {
        inv.clear();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < inv.getSize(); i++) {
            slots.add(i);
        }
        Collections.shuffle(slots, rng);

        List<ItemStack> items = new ArrayList<>();
        // Minerios triplicados (3x), mantendo Netherite/Detrito sem triplicar
        items.add(new ItemStack(Material.GOLD_INGOT, rng.nextInt(24, 49)));     // 24-48 Ouros (3x)
        items.add(new ItemStack(Material.IRON_INGOT, rng.nextInt(24, 49)));     // 24-48 Ferros (3x)
        items.add(new ItemStack(Material.DIAMOND, rng.nextInt(9, 19)));         // 9-18 Diamantes (3x)
        items.add(new ItemStack(Material.GOLDEN_APPLE, rng.nextInt(2, 5)));
        items.add(new ItemStack(Material.EXPERIENCE_BOTTLE, rng.nextInt(12, 25)));

        if (rng.nextDouble() < 0.35) {
            items.add(new ItemStack(Material.ANCIENT_DEBRIS, 1)); // 1x sem triplicar
        }

        ItemStack potion = new ItemStack(Material.SPLASH_POTION, 1);
        if (potion.getItemMeta() instanceof PotionMeta pm) {
            pm.setBasePotionType(rng.nextBoolean() ? PotionType.STRONG_HEALING : PotionType.STRONG_SWIFTNESS);
            potion.setItemMeta(pm);
        }
        items.add(potion);

        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK, 1);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta esm) {
            Enchantment[] pool = {Enchantment.PROTECTION, Enchantment.SHARPNESS, Enchantment.UNBREAKING, Enchantment.POWER};
            Enchantment chosen = pool[rng.nextInt(pool.length)];
            esm.addStoredEnchant(chosen, Math.min(chosen.getMaxLevel(), rng.nextInt(2, 4)), true);
            book.setItemMeta(esm);
        }
        items.add(book);

        for (int i = 0; i < items.size() && i < slots.size(); i++) {
            inv.setItem(slots.get(i), items.get(i));
        }
    }

    private void spawnLockHologram(Location lockLoc, int lockNum) {
        TextDisplay td = world.spawn(lockLoc.clone().add(0.5, 1.55, 0.5), TextDisplay.class, h -> {
            h.setBillboard(Display.Billboard.CENTER);
            h.setShadowed(true);
            h.setSeeThrough(true);
            h.setPersistent(false);
            h.setBackgroundColor(Color.fromARGB(170, 50, 10, 10));
            h.getPersistentDataContainer().set(bankHoloKey, PersistentDataType.BYTE, (byte) 1);
            h.text(Component.text("🔒 TRAVA DE SEGURANÇA #" + lockNum, NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Quebre para destrancar o Cofre (+" + TeamManager.POINTS_BANK_LOCK + " pts)", NamedTextColor.YELLOW)));
        });
        lockHolograms.put(lockNum, td.getUniqueId());
    }

    private void updateVaultHologram() {
        if (mainTreasureLocation == null || !isChunkLoaded(mainTreasureLocation)) {
            return;
        }
        TextDisplay holo = null;
        if (vaultHologramId != null && Bukkit.getEntity(vaultHologramId) instanceof TextDisplay td && td.isValid()) {
            holo = td;
        }
        if (holo == null) {
            holo = world.spawn(mainTreasureLocation.clone().add(0.5, 1.8, 0.5), TextDisplay.class, td -> {
                td.setBillboard(Display.Billboard.CENTER);
                td.setShadowed(true);
                td.setSeeThrough(true);
                td.setPersistent(false);
                td.setBackgroundColor(Color.fromARGB(170, 50, 35, 5));
                td.getPersistentDataContainer().set(bankHoloKey, PersistentDataType.BYTE, (byte) 1);
            });
            vaultHologramId = holo.getUniqueId();
        }
        if (mainTreasureStolen) {
            holo.text(Component.text("✔ TESOURO PRINCIPAL ROUBADO!", NamedTextColor.GREEN, TextDecoration.BOLD));
        } else if (vaultOpened) {
            holo.text(Component.text("💰 TESOURO PRINCIPAL DO COFRE", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Clique DIREITO ou QUEBRE para roubar (+" + TeamManager.POINTS_BANK_VAULT + " pts)!", NamedTextColor.YELLOW)));
        } else {
            holo.text(Component.text("🔒 COFRE BLINDADO TRANCADO", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Travas quebradas: " + locksBroken + "/4", NamedTextColor.YELLOW)));
        }
    }

    private Location setBankBlock(int x, int y, int z, Material mat) {
        Block b = world.getBlockAt(x, y, z);
        if (!canModifyBlock(b)) {
            return null;
        }
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedBlocks.add(norm);
        b.setType(mat, false);
        return norm;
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
        List<Player> nearbyPlayers = new ArrayList<>();
        if (world != null && bankCenter != null) {
            for (Player p : world.getPlayers()) {
                Location pl = p.getLocation();
                if (Math.abs(pl.getBlockX() - bankCenter.getBlockX()) <= HALF_X + 3
                        && Math.abs(pl.getBlockZ() - bankCenter.getBlockZ()) <= HALF_Z + 3) {
                    nearbyPlayers.add(p);
                }
            }
        }
        for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
            Location loc = entry.getKey();
            if (loc.getWorld() != null) {
                if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
                    loc.getWorld().getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).load();
                }
                loc.getBlock().setBlockData(entry.getValue(), false);
            }
        }
        for (Player p : nearbyPlayers) {
            if (p.isOnline() && !p.isDead() && world.equals(p.getWorld())) {
                int safeY = world.getHighestBlockYAt(p.getLocation().getBlockX(), p.getLocation().getBlockZ()) + 1;
                p.setFallDistance(0f);
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4, false, false, false));
                p.teleport(new Location(world, p.getLocation().getX(), safeY + 0.5, p.getLocation().getZ(), p.getLocation().getYaw(), p.getLocation().getPitch()));
            }
        }
        originalBlocks.clear();
        protectedBlocks.clear();
    }

    private void updateBossBar() {
        if (bossBar == null) {
            return;
        }
        bossBar.name(buildBossBarTitle());
        bossBar.color(vaultOpened ? BossBar.Color.GREEN : BossBar.Color.YELLOW);
        bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) secondsRemaining / EVENT_DURATION_SECONDS)));
    }

    private Component buildBossBarTitle() {
        String state = mainTreasureStolen ? "Saque Final" : (vaultOpened ? "🔓 COFRE ABERTO!" : "🔒 Travas: " + locksBroken + "/4");
        return Component.text("🏦 ROUBO AO BANCO ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("| " + state + " ", vaultOpened ? NamedTextColor.GREEN : NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text("| ⏳ " + formatTime(secondsRemaining), NamedTextColor.WHITE));
    }

    private void findSafeLocationAsync(World w, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) {
            return;
        }
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int x = spawn.getBlockX() + 260;
        int z = spawn.getBlockZ() - 220;

        if (attempt < 25) {
            for (int tries = 0; tries < 30; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(MIN_SPAWN_RADIUS, MAX_SPAWN_RADIUS);
                int candX = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int candZ = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
                if (!isLocationUnsafe(w, candX, candZ)) {
                    x = candX;
                    z = candZ;
                    break;
                }
            }
        }
        final int fx = x, fz = z;
        w.getChunkAtAsync(fx >> 4, fz >> 4).thenAccept(chunk -> {
            if (!plugin.isEnabled()) {
                return;
            }
            int y = findSafeSurfaceY(w, fx, fz);
            Block ground = w.getBlockAt(fx, y, fz);
            if ((ground.isLiquid() || !ground.getType().isSolid() || hasNearbyTileEntities(w, fx, y, fz)) && attempt < 25) {
                findSafeLocationAsync(w, attempt + 1, callback);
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
                    if (Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + HALF_X + 18
                            && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + HALF_Z + 18) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasNearbyTileEntities(World w, int cx, int cy, int cz) {
        for (int dx = -HALF_X; dx <= HALF_X; dx += 4) {
            for (int dz = -HALF_Z; dz <= HALF_Z; dz += 4) {
                for (int dy = -1; dy <= 5; dy += 2) {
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
        if (dir.lengthSquared() < 0.001) dir = new Vector(0, 0, 1);
        else dir.normalize().multiply(18.0);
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
        if (id != null) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
    }

    private boolean isChunkLoaded(Location loc) {
        return loc != null && loc.getWorld() != null && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
    }

    private static Location normalizeBlockLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        return new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) return w;
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    public static String formatCoords(Location loc) {
        return loc == null ? "Desconhecido" : "X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ();
    }

    private static String formatTime(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        return String.format("%02d:%02d", safe / 60, safe % 60);
    }
}
