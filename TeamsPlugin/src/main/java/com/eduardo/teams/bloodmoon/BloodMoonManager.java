package com.eduardo.teams.bloodmoon;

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
import org.bukkit.GameRule;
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
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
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
 * Evento Lua de Sangue (/luadesangue):
 * - Durante 10 minutos, a noite e forcada no Overworld e mobs hostis surgem com mais intensidade.
 * - Abater mobs hostis (exceto de spawners) dropa "Essencia de Sangue".
 * - 2 Altares de Entrega surgem em zonas neutras aleatorias pelo mapa.
 * - Jogadores levam suas Essencias ate um dos 2 Altares e clicam com o botao direito para converter em pontos (+3 pts cada).
 * - Essencias dropam normalmente ao morrer em PvP, permitindo emboscadas antes da entrega.
 * - Clique direito na bussola alterna entre Altar #1 e Altar #2.
 */
public class BloodMoonManager {

    public static final int EVENT_DURATION_SECONDS = 10 * 60; // 10 minutos
    public static final int MIN_SPAWN_RADIUS = 150;
    public static final int MAX_SPAWN_RADIUS = 850;
    public static final double MIN_ALTAR_DISTANCE = 250.0;
    public static final double ALTAR_INTERACT_RADIUS = 4.8;
    private static final int EXTRA_SPAWN_WAVE_INTERVAL_SECONDS = 12;
    private static final int MAX_EXTRA_MOBS_PER_WAVE = 12;
    private static final int MAX_NEARBY_HOSTILES_PER_PLAYER = 6;

    public static final class BloodAltar {
        final int index;
        final Location center;
        UUID hologramId;
        int totalDelivered = 0;

        BloodAltar(int index, Location center) {
            this.index = index;
            this.center = center;
        }
    }

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey essenceEventIdKey;
    private final NamespacedKey bloodMobKey;
    private final NamespacedKey noDropMobKey;
    private final NamespacedKey bloodHoloKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private UUID currentEventId;
    private World world;
    private int secondsRemaining = 0;
    private int spawnWaveCounter = 0;
    private int compassTickCounter = 0;

    // Estado anterior de tempo/ciclo para restaurar ao fim
    private Long previousWorldTime;
    private Boolean previousDaylightCycle;

    private final List<BloodAltar> altars = new ArrayList<>();
    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedBlocks = new HashSet<>();
    private final Map<Location, BloodAltar> altarBlockLookup = new HashMap<>();
    private final Set<UUID> spawnedBloodMobs = new HashSet<>();
    private final Map<String, Integer> essencesByTeam = new HashMap<>();
    private final Map<UUID, Integer> playerSelectedAltarIndex = new HashMap<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public BloodMoonManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.essenceEventIdKey = new NamespacedKey(plugin, "bloodmoon_essence_event_id");
        this.bloodMobKey = new NamespacedKey(plugin, "bloodmoon_mob");
        this.noDropMobKey = new NamespacedKey(plugin, "bloodmoon_no_drop");
        this.bloodHoloKey = new NamespacedKey(plugin, "bloodmoon_hologram");
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public EventCompassManager getCompassManager() {
        return compassManager;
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

    public boolean isProtectedStructureBlock(Block block) {
        return active && block != null && protectedBlocks.contains(normalizeBlockLocation(block.getLocation()));
    }

    public BloodAltar getAltarForBlock(Block block) {
        if (!active || block == null) {
            return null;
        }
        return altarBlockLookup.get(normalizeBlockLocation(block.getLocation()));
    }

    public BloodAltar findNearAltar(Location loc) {
        if (!active || loc == null || loc.getWorld() == null) {
            return null;
        }
        double rSq = ALTAR_INTERACT_RADIUS * ALTAR_INTERACT_RADIUS;
        for (BloodAltar altar : altars) {
            if (altar.center.getWorld().equals(loc.getWorld())
                    && altar.center.clone().add(0.5, 1.0, 0.5).distanceSquared(loc) <= rSq) {
                return altar;
            }
        }
        return null;
    }

    public boolean isEssenceItem(ItemStack item) {
        if (item == null || item.getType() != Material.RED_DYE || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        String storedId = meta.getPersistentDataContainer().get(essenceEventIdKey, PersistentDataType.STRING);
        return storedId != null && !storedId.isBlank();
    }

    public boolean isCurrentEventEssence(ItemStack item) {
        if (!active || currentEventId == null || !isEssenceItem(item)) {
            return false;
        }
        String storedId = item.getItemMeta().getPersistentDataContainer().get(essenceEventIdKey, PersistentDataType.STRING);
        return currentEventId.toString().equals(storedId);
    }

    public void markMobNoDrop(LivingEntity entity) {
        if (entity != null) {
            entity.getPersistentDataContainer().set(noDropMobKey, PersistentDataType.BYTE, (byte) 1);
        }
    }

    public boolean isNoDropMob(LivingEntity entity) {
        return entity != null && entity.getPersistentDataContainer().has(noDropMobKey, PersistentDataType.BYTE);
    }

    public boolean isBloodMoonMob(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(bloodMobKey, PersistentDataType.BYTE);
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Preparando os 2 Altares da Lua de Sangue...";
        }
        if (!active) {
            return "Nenhuma Lua de Sangue ativa no momento.";
        }
        StringBuilder sb = new StringBuilder("Lua de Sangue ativa | Tempo: " + formatTime(secondsRemaining));
        for (BloodAltar a : altars) {
            sb.append(" | Altar #").append(a.index).append(": ").append(formatCoords(a.center));
        }
        return sb.toString();
    }

    public boolean startEvent(Location optionalFirstAltar) {
        World overworld = (optionalFirstAltar != null
                && optionalFirstAltar.getWorld() != null
                && optionalFirstAltar.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalFirstAltar.getWorld()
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

        if (optionalFirstAltar != null) {
            Location fixedAltar1 = new Location(overworld,
                    optionalFirstAltar.getBlockX(),
                    findSafeSurfaceY(overworld, optionalFirstAltar.getBlockX(), optionalFirstAltar.getBlockZ()),
                    optionalFirstAltar.getBlockZ());
            findSafeNeutralLocationAsync(overworld, fixedAltar1, 200.0, 0, altar2Loc -> {
                this.startingAsync = false;
                if (!plugin.isEnabled()) {
                    return;
                }
                activateEventAt(overworld, fixedAltar1, altar2Loc);
            });
        } else {
            findSafeNeutralLocationAsync(overworld, null, 0.0, 0, altar1Loc -> {
                if (!plugin.isEnabled()) {
                    this.startingAsync = false;
                    return;
                }
                findSafeNeutralLocationAsync(overworld, altar1Loc, MIN_ALTAR_DISTANCE, 0, altar2Loc -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    activateEventAt(overworld, altar1Loc, altar2Loc);
                });
            });
        }
        return true;
    }

    private void activateEventAt(World w, Location altar1Loc, Location altar2Loc) {
        this.world = w;
        this.currentEventId = UUID.randomUUID();
        this.secondsRemaining = EVENT_DURATION_SECONDS;
        this.spawnWaveCounter = 0;
        this.compassTickCounter = 0;
        this.altars.clear();
        this.originalBlocks.clear();
        this.protectedBlocks.clear();
        this.altarBlockLookup.clear();
        this.spawnedBloodMobs.clear();
        this.essencesByTeam.clear();
        this.playerSelectedAltarIndex.clear();
        this.active = true;

        // Salva estado do tempo e forca meia-noite durante a Lua de Sangue
        this.previousWorldTime = w.getTime();
        this.previousDaylightCycle = w.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE);
        w.setTime(18000L);
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);

        BloodAltar a1 = new BloodAltar(1, normalizeBlockLocation(altar1Loc));
        BloodAltar a2 = new BloodAltar(2, normalizeBlockLocation(altar2Loc));
        this.altars.add(a1);
        this.altars.add(a2);

        buildBloodAltar(a1);
        buildBloodAltar(a2);
        updateAltarHologram(a1);
        updateAltarHologram(a2);

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.RED,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🩸 A LUA DE SANGUE SE ERGUEU!", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 👹 Mobs hostis surgem com mais força e dropam ", NamedTextColor.YELLOW)
                .append(Component.text("Essências de Sangue", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                .append(Component.text("!", NamedTextColor.YELLOW)));
        Bukkit.broadcast(Component.text(" 🔥 Altar #1: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(a1.center), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" 🔥 Altar #2: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(a2.center), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" ⭐ Entregue suas Essências nos Altares (+", NamedTextColor.GOLD)
                .append(Component.text(TeamManager.POINTS_BLOODMOON_ESSENCE + " pts", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" cada)! Clique DIREITO na bússola para alternar entre os altares!", NamedTextColor.GOLD)));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Altar-Sangue-1", "S1", a1.center, XaeroWaypointUtil.COLOR_DARK_RED);
        XaeroWaypointUtil.broadcastWaypoint("Altar-Sangue-2", "S2", a2.center, XaeroWaypointUtil.COLOR_RED);

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.MASTER, 0.55f, 0.7f);
        }

        updateAllCompasses();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    private void tickSecond() {
        if (!active) {
            return;
        }
        secondsRemaining--;

        if (world != null && Math.abs(world.getTime() - 18000L) > 200L) {
            world.setTime(18000L);
        }

        // Ondas extras de mobs hostis controladas (sem lag para 50+ players)
        spawnWaveCounter++;
        if (spawnWaveCounter >= EXTRA_SPAWN_WAVE_INTERVAL_SECONDS) {
            spawnWaveCounter = 0;
            spawnBloodMoonWave();
        }

        // Particulas e hologramas dos 2 altares
        for (BloodAltar altar : altars) {
            if (isChunkLoaded(altar.center)) {
                Location pLoc = altar.center.clone().add(0.5, 1.8, 0.5);
                world.spawnParticle(Particle.CRIMSON_SPORE, pLoc, 14, 0.8, 0.8, 0.8, 0.02);
                world.spawnParticle(Particle.FLAME, pLoc, 6, 0.4, 0.4, 0.4, 0.02);
            }
            updateAltarHologram(altar);
        }

        if (bossBar != null) {
            bossBar.name(buildBossBarTitle());
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) secondsRemaining / EVENT_DURATION_SECONDS)));
        }

        if (secondsRemaining == 120 || secondsRemaining == 60 || secondsRemaining == 30) {
            Bukkit.broadcast(Component.text("🩸 [Lua de Sangue] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .append(Component.text("Faltam " + formatTime(secondsRemaining) + " para o amanhecer! Entreguem suas Essências nos Altares!", NamedTextColor.YELLOW)));
        }

        compassTickCounter++;
        if (compassTickCounter >= 3) {
            compassTickCounter = 0;
            updateAllCompasses();
        }

        if (secondsRemaining <= 0) {
            finishEventWithSummary();
        }
    }

    private void spawnBloodMoonWave() {
        if (!active || world == null) {
            return;
        }
        // Limpa IDs de mobs mortos/removidos
        spawnedBloodMobs.removeIf(id -> {
            Entity e = Bukkit.getEntity(id);
            return e == null || !e.isValid() || e.isDead();
        });

        List<Player> candidates = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            if (!p.isDead() && p.getGameMode() == org.bukkit.GameMode.SURVIVAL) {
                candidates.add(p);
            }
        }
        if (candidates.isEmpty()) {
            return;
        }
        Collections.shuffle(candidates);

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int spawnedThisWave = 0;
        EntityType[] mobPool = {
                EntityType.ZOMBIE,
                EntityType.SKELETON,
                EntityType.SPIDER,
                EntityType.CREEPER,
                EntityType.HUSK,
                EntityType.STRAY,
                EntityType.WITCH
        };

        for (Player p : candidates) {
            if (spawnedThisWave >= MAX_EXTRA_MOBS_PER_WAVE) {
                break;
            }
            Location pLoc = p.getLocation();
            if (zoneManager != null && zoneManager.isPvpBlocked(pLoc)) {
                continue;
            }

            // Checa limite local de mobs hostis perto do jogador para nao pesar TPS
            int nearbyHostiles = 0;
            for (Entity nearby : world.getNearbyEntities(pLoc, 26, 12, 26)) {
                if (nearby instanceof Monster) {
                    nearbyHostiles++;
                    if (nearbyHostiles >= MAX_NEARBY_HOSTILES_PER_PLAYER) {
                        break;
                    }
                }
            }
            if (nearbyHostiles >= MAX_NEARBY_HOSTILES_PER_PLAYER) {
                continue;
            }

            // Tenta encontrar ponto seguro a 14..24 blocos do jogador em chunk ja carregado
            for (int tries = 0; tries < 5; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(14.0, 24.0);
                int sx = pLoc.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int sz = pLoc.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
                if (!world.isChunkLoaded(sx >> 4, sz >> 4)) {
                    continue;
                }
                int sy = findSafeSurfaceY(world, sx, sz);
                Location spawnLoc = new Location(world, sx + 0.5, sy + 1.0, sz + 0.5);
                if (zoneManager != null && zoneManager.isPvpBlocked(spawnLoc)) {
                    continue;
                }
                Block ground = world.getBlockAt(sx, sy, sz);
                if (ground.isLiquid() || !ground.getType().isSolid()) {
                    continue;
                }

                EntityType type = mobPool[rng.nextInt(mobPool.length)];
                Entity spawned = world.spawnEntity(spawnLoc, type);
                if (spawned instanceof LivingEntity living) {
                    living.getPersistentDataContainer().set(bloodMobKey, PersistentDataType.BYTE, (byte) 1);
                    living.customName(Component.text("🩸 Criatura da Lua de Sangue", NamedTextColor.RED));
                    living.setCustomNameVisible(false);
                    living.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 120, 0, false, false, false));
                    living.setPersistent(false);
                    spawnedBloodMobs.add(living.getUniqueId());
                    spawnedThisWave++;
                    break;
                }
            }
        }
    }

    public ItemStack createEssenceItem(int amount) {
        ItemStack stack = new ItemStack(Material.RED_DYE, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("🩸 Essência de Sangue", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text("Obtida na Lua de Sangue!", NamedTextColor.GRAY)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.empty(),
                    Component.text("• Leve a um dos 2 Altares de Sangue", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("• Clique DIREITO no Altar: +" + TeamManager.POINTS_BLOODMOON_ESSENCE + " pts por Essência!", NamedTextColor.GOLD)
                            .decoration(TextDecoration.ITALIC, false)
            ));
            meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            if (currentEventId != null) {
                meta.getPersistentDataContainer().set(essenceEventIdKey, PersistentDataType.STRING, currentEventId.toString());
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public void handleHostileMobKilled(LivingEntity mob, Player killer, List<ItemStack> drops) {
        if (!active || killer == null || mob == null || !(mob instanceof Monster)) {
            return;
        }
        if (isNoDropMob(mob)) {
            return; // Ignora mobs de mob spawners para impedir farm AFK
        }
        if (teamManager.getPlayerTeam(killer.getUniqueId()) == null) {
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        boolean isEventMob = isBloodMoonMob(mob);
        double chance = isEventMob ? 1.0 : 0.65;
        if (rng.nextDouble() <= chance) {
            int qty = (isEventMob && rng.nextDouble() < 0.25) ? 2 : 1;
            drops.add(createEssenceItem(qty));
        }
    }

    public void handleAltarDelivery(Player player, BloodAltar altar) {
        if (!active || player == null || altar == null) {
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendActionBar(Component.text("🩸 Você precisa pertencer a um time (/team) para entregar Essências!", NamedTextColor.RED));
            return;
        }

        int deliveredCount = removeAndCountCurrentEssences(player);
        if (deliveredCount <= 0) {
            player.sendActionBar(Component.text("🩸 Mate mobs hostis na Lua de Sangue para coletar Essências e entregar aqui!", NamedTextColor.YELLOW));
            return;
        }

        int pointsEarned = deliveredCount * TeamManager.POINTS_BLOODMOON_ESSENCE;
        altar.totalDelivered += deliveredCount;
        String teamKey = team.getName().toLowerCase(Locale.ROOT);
        essencesByTeam.merge(teamKey, deliveredCount, Integer::sum);

        teamManager.awardTeamPoints(team, pointsEarned,
                "Entregou " + deliveredCount + "x Essência de Sangue no Altar #" + altar.index + " (" + player.getName() + ")");

        player.playSound(altar.center, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.BLOCKS, 1.4f, 1.2f);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.9f, 1.3f);
        if (isChunkLoaded(altar.center)) {
            world.spawnParticle(Particle.TOTEM_OF_UNDYING, altar.center.clone().add(0.5, 1.8, 0.5), 25, 0.6, 0.6, 0.6, 0.12);
        }

        player.sendActionBar(Component.text("🩸 +" + pointsEarned + " pts! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("Você entregou " + deliveredCount + " Essência(s) no Altar #" + altar.index + "!", NamedTextColor.GREEN)));

        if (deliveredCount >= 5) {
            Bukkit.broadcast(Component.text("🩸 [Lua de Sangue] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .append(team.getFormattedTag())
                    .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" entregou ", NamedTextColor.WHITE))
                    .append(Component.text(deliveredCount + " Essências (+" + pointsEarned + " pts)", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(" no Altar #" + altar.index + "!", NamedTextColor.WHITE)));
        }
        updateAltarHologram(altar);
    }

    private int removeAndCountCurrentEssences(Player player) {
        int total = 0;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (isCurrentEventEssence(item)) {
                total += item.getAmount();
                inv.setItem(i, null);
            } else if (isEssenceItem(item)) {
                // Remove essencia expirada de evento antigo
                inv.setItem(i, null);
            }
        }
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(inv, this::isEssenceItem);
        return total;
    }

    public void stripExpiredEssences(Player player) {
        if (player == null) {
            return;
        }
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (isEssenceItem(item) && !isCurrentEventEssence(item)) {
                inv.setItem(i, null);
            }
        }
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(inv, item -> isEssenceItem(item) && !isCurrentEventEssence(item));
    }

    public void cyclePlayerCompassTarget(Player player) {
        if (!active || compassManager == null || player == null || altars.isEmpty()) {
            return;
        }
        Integer currentIdx = playerSelectedAltarIndex.get(player.getUniqueId());
        int nextPos = 0;
        if (currentIdx != null) {
            for (int i = 0; i < altars.size(); i++) {
                if (altars.get(i).index == currentIdx) {
                    nextPos = (i + 1) % altars.size();
                    break;
                }
            }
        }
        BloodAltar chosen = altars.get(nextPos);
        playerSelectedAltarIndex.put(player.getUniqueId(), chosen.index);
        updateCompassForPlayer(player);

        String distStr = player.getWorld().equals(chosen.center.getWorld())
                ? ((int) Math.round(player.getLocation().distance(chosen.center)) + "m")
                : "outra dimensão";
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.PLAYERS, 0.8f, 1.25f);
        player.sendActionBar(Component.text("🧭 Alvo da bússola: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("Altar de Sangue #" + chosen.index, NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text(" (" + distStr + ")", NamedTextColor.YELLOW)));
    }

    private void updateAllCompasses() {
        if (!active || compassManager == null) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            updateCompassForPlayer(p);
        }
    }

    private void updateCompassForPlayer(Player player) {
        if (!active || compassManager == null || player == null || altars.isEmpty()) {
            return;
        }
        BloodAltar target = null;
        Integer selectedIdx = playerSelectedAltarIndex.get(player.getUniqueId());
        if (selectedIdx != null) {
            for (BloodAltar a : altars) {
                if (a.index == selectedIdx) {
                    target = a;
                    break;
                }
            }
        }
        if (target == null) {
            target = findNearestAltar(player.getLocation());
            if (target != null) {
                playerSelectedAltarIndex.put(player.getUniqueId(), target.index);
            }
        }
        if (target != null) {
            compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.BLOOD_MOON, target.center, "Altar de Sangue #" + target.index);
        }
    }

    private BloodAltar findNearestAltar(Location from) {
        BloodAltar best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BloodAltar a : altars) {
            if (from != null && from.getWorld() != null && from.getWorld().equals(a.center.getWorld())) {
                double dSq = from.distanceSquared(a.center);
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    best = a;
                }
            } else if (best == null) {
                best = a;
            }
        }
        return best;
    }

    private void finishEventWithSummary() {
        Map<String, Integer> snapshot = new HashMap<>(essencesByTeam);
        stopEvent(false);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ☀ A LUA DE SANGUE CHEGOU AO FIM!", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (snapshot.isEmpty()) {
            Bukkit.broadcast(Component.text(" Nenhuma Essência de Sangue foi entregue nos Altares.", NamedTextColor.GRAY));
        } else {
            Bukkit.broadcast(Component.text(" 🏆 Ranking de entregas da Lua de Sangue:", NamedTextColor.YELLOW));
            snapshot.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                    .limit(5)
                    .forEach(entry -> {
                        Team t = teamManager.getTeamByName(entry.getKey());
                        Component tag = t != null ? t.getFormattedTag() : Component.text("[" + entry.getKey() + "]", NamedTextColor.WHITE);
                        String name = t != null ? t.getName() : entry.getKey();
                        int pts = entry.getValue() * TeamManager.POINTS_BLOODMOON_ESSENCE;
                        Bukkit.broadcast(Component.text("  • ", NamedTextColor.GRAY)
                                .append(tag)
                                .append(Component.text(" " + name + ": ", NamedTextColor.WHITE, TextDecoration.BOLD))
                                .append(Component.text(entry.getValue() + " Essências (+" + pts + " pts)", NamedTextColor.GOLD, TextDecoration.BOLD)));
                    });
        }
        Bukkit.broadcast(Component.text(" ♻ Os 2 Altares foram removidos e o ciclo do dia foi restaurado.", NamedTextColor.GREEN));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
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

        // Restaura horario e ciclo solar do Overworld
        if (world != null) {
            if (previousDaylightCycle != null) {
                world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, previousDaylightCycle);
            }
            if (previousWorldTime != null) {
                world.setTime(1000L); // Amanhece limpo ao fim da Lua de Sangue
            }
        }
        previousWorldTime = null;
        previousDaylightCycle = null;

        // Remove mobs extras da Lua de Sangue
        for (UUID mobId : spawnedBloodMobs) {
            Entity e = Bukkit.getEntity(mobId);
            if (e != null && e.isValid()) {
                e.remove();
            }
        }
        spawnedBloodMobs.clear();
        if (world != null) {
            for (Entity e : world.getEntities()) {
                if (isBloodMoonMob(e)) {
                    e.remove();
                }
            }
        }

        // Remove hologramas
        for (BloodAltar a : altars) {
            if (a.hologramId != null) {
                Entity e = Bukkit.getEntity(a.hologramId);
                if (e != null) {
                    e.remove();
                }
                a.hologramId = null;
            }
        }

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (bossBar != null) {
                p.hideBossBar(bossBar);
            }
            stripExpiredEssences(p);
        }
        bossBar = null;

        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.BLOOD_MOON);
        }

        restoreAllBlocksSafely();
        altars.clear();
        essencesByTeam.clear();
        playerSelectedAltarIndex.clear();
        currentEventId = null;

        if (announceCancel) {
            Bukkit.broadcast(Component.text("🩸 [Lua de Sangue] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .append(Component.text("A Lua de Sangue foi encerrada por um administrador.", NamedTextColor.YELLOW)));
        }
    }

    public void shutdown() {
        stopEvent(false);
    }

    public void handlePlayerJoin(Player player) {
        stripExpiredEssences(player);
        if (!active || player == null) {
            return;
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
        updateCompassForPlayer(player);
    }

    // =========================================================================
    // CONSTRUCAO E RESTAURACAO DOS 2 ALTARES
    // =========================================================================

    private void buildBloodAltar(BloodAltar altar) {
        Location center = altar.center;
        World w = center.getWorld();
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Block floor = w.getBlockAt(cx + dx, cy, cz + dz);
                boolean isCorner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                boolean isBorder = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                Material mat;
                if (isCorner) {
                    mat = Material.NETHER_WART_BLOCK;
                } else if (isBorder) {
                    mat = Material.RED_NETHER_BRICKS;
                } else if (dx == 0 && dz == 0) {
                    mat = Material.CRYING_OBSIDIAN;
                } else {
                    mat = Material.POLISHED_BLACKSTONE_BRICKS;
                }
                setAltarBlock(floor, mat, altar);

                for (int dy = 1; dy <= 3; dy++) {
                    Block above = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!above.getType().isAir()) {
                        setAltarBlock(above, Material.AIR, altar);
                    }
                }
            }
        }

        int[][] corners = {{-2, -2}, {-2, 2}, {2, -2}, {2, 2}};
        for (int[] c : corners) {
            setAltarBlock(w.getBlockAt(cx + c[0], cy + 1, cz + c[1]), Material.RED_NETHER_BRICKS, altar);
            setAltarBlock(w.getBlockAt(cx + c[0], cy + 2, cz + c[1]), Material.CRIMSON_HYPHAE, altar);
            setAltarBlock(w.getBlockAt(cx + c[0], cy + 3, cz + c[1]), Material.SHROOMLIGHT, altar);
        }

        // Pedestal central de entrega
        setAltarBlock(w.getBlockAt(cx, cy + 1, cz), Material.REDSTONE_BLOCK, altar);
    }

    private void setAltarBlock(Block b, Material mat, BloodAltar altar) {
        if (!canModifyBlock(b)) {
            return;
        }
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedBlocks.add(norm);
        altarBlockLookup.put(norm, altar);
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
        if (world != null) {
            for (Player p : world.getPlayers()) {
                Location pl = p.getLocation();
                for (BloodAltar a : altars) {
                    if (pl.distanceSquared(a.center) <= 49.0) {
                        int safeY = Math.max(pl.getBlockY(), findSafeSurfaceY(world, pl.getBlockX(), pl.getBlockZ())) + 2;
                        p.teleport(new Location(world, pl.getX(), safeY, pl.getZ(), pl.getYaw(), pl.getPitch()));
                        break;
                    }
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
        altarBlockLookup.clear();
    }

    private void updateAltarHologram(BloodAltar altar) {
        if (altar == null || !isChunkEntitiesReady(altar.center)) {
            return;
        }
        Location holoLoc = altar.center.clone().add(0.5, 2.75, 0.5);
        TextDisplay holo = null;
        if (altar.hologramId != null) {
            Entity e = Bukkit.getEntity(altar.hologramId);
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
                td.setBackgroundColor(Color.fromARGB(170, 50, 5, 10));
                td.getPersistentDataContainer().set(bloodHoloKey, PersistentDataType.BYTE, (byte) 1);
            });
            altar.hologramId = holo.getUniqueId();
        }
        holo.text(
                Component.text("🩸 ALTAR DE SANGUE #" + altar.index, NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Clique DIREITO para entregar Essências (+" + TeamManager.POINTS_BLOODMOON_ESSENCE + " pts)", NamedTextColor.YELLOW))
                        .append(Component.newline())
                        .append(Component.text("Entregues aqui: " + altar.totalDelivered, NamedTextColor.GRAY))
        );
    }

    private Component buildBossBarTitle() {
        return Component.text("🩸 LUA DE SANGUE ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("| 2 Altares Ativos ", NamedTextColor.YELLOW))
                .append(Component.text("| ⏳ " + formatTime(secondsRemaining), NamedTextColor.WHITE));
    }

    // =========================================================================
    // BUSCA ASSINCRONA DE ZONAS NEUTRAS
    // =========================================================================

    private void findSafeNeutralLocationAsync(World w, Location avoidPoint, double minDistFromAvoid, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) {
            return;
        }
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        int x = spawn.getBlockX() + (avoidPoint == null ? 220 : -220);
        int z = spawn.getBlockZ() + (avoidPoint == null ? 200 : -200);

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

    private boolean isChunkLoaded(Location loc) {
        return loc != null && loc.getWorld() != null && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
    }

    private boolean isChunkEntitiesReady(Location loc) {
        return isChunkLoaded(loc) && loc.getWorld().getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).isEntitiesLoaded();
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
