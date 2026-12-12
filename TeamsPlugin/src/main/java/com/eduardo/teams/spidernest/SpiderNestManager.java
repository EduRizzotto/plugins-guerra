package com.eduardo.teams.spidernest;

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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Spider;
import org.bukkit.entity.TextDisplay;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Evento Ninho da Aranha Rainha (/aranha):
 * - Gera um Mega Ninho sombrio (raio 13, 27x14x27) com 8 arcos gigantes de obsidiana/ardosia, casulos pendurados,
 *   ovos brilhantes e teias ao redor.
 * - No centro spawna a ARANHA RAINHA (escala 2.6x, 600 HP) que solta teias temporarias e invoca filhotes a cada fase!
 * - Recompensas por dano acumulado por time + finalizador:
 *   1o em dano: +40 pts | 2o em dano: +20 pts | Ultimo golpe: +15 pts | Filhote: +1 pt.
 * - Restaura todas as teias e o ninho com seguranca ao final (com 20s para coletar o loot do Boss).
 */
public class SpiderNestManager {

    public static final int EVENT_DURATION_SECONDS = 12 * 60; // 12 minutos
    public static final int NEST_RADIUS = 13;
    public static final double QUEEN_MAX_HP = 600.0;
    public static final int MIN_SPAWN_RADIUS = 180;
    public static final int MAX_SPAWN_RADIUS = 850;
    private static final int MAX_MINION_POINTS_EVENT = 20;

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey queenKey;
    private final NamespacedKey minionKey;
    private final NamespacedKey nestHoloKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private boolean queenDefeated = false;
    private World world;
    private Location nestCenter;
    private int secondsRemaining = 0;
    private int abilityTimer = 0;
    private int compassTickCounter = 0;
    private int minionPointsAwarded = 0;

    private UUID queenEntityId;
    private UUID hologramId;
    private final Set<UUID> minionIds = new HashSet<>();
    private final Set<Integer> triggeredPhases = new HashSet<>();
    private final Map<String, Double> damageByTeam = new HashMap<>();

    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedSolidBlocks = new HashSet<>();
    private final Set<Location> breakableWebBlocks = new HashSet<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public SpiderNestManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.queenKey = new NamespacedKey(plugin, "spider_queen_boss");
        this.minionKey = new NamespacedKey(plugin, "spider_queen_minion");
        this.nestHoloKey = new NamespacedKey(plugin, "spider_nest_hologram");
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

    public boolean isSpiderQueen(Entity e) {
        return e != null && e.getPersistentDataContainer().has(queenKey, PersistentDataType.BYTE);
    }

    public boolean isSpiderMinion(Entity e) {
        return e != null && e.getPersistentDataContainer().has(minionKey, PersistentDataType.BYTE);
    }

    public boolean isProtectedSolidBlock(Block b) {
        return active && b != null && protectedSolidBlocks.contains(normalizeBlockLocation(b.getLocation()));
    }

    public boolean isBreakableNestWeb(Block b) {
        return active && b != null && breakableWebBlocks.contains(normalizeBlockLocation(b.getLocation()));
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Construindo o Ninho da Aranha Rainha...";
        }
        if (!active) {
            return "Nenhum Ninho da Aranha Rainha ativo no momento.";
        }
        int hp = (int) Math.ceil(getQueenCurrentHp());
        return (queenDefeated ? "Aranha Rainha derrotada (saque)" : "Aranha Rainha: " + hp + "/" + (int) QUEEN_MAX_HP + " HP")
                + " | Local: " + formatCoords(nestCenter) + " | Tempo: " + formatTime(secondsRemaining);
    }

    public boolean startEvent(Location optionalCenter) {
        World overworld = (optionalCenter != null
                && optionalCenter.getWorld() != null
                && optionalCenter.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalCenter.getWorld()
                : getDefaultOverworld();

        if (overworld == null) return false;
        if (active) stopEvent(false);
        if (startingAsync) return false;

        this.startingAsync = true;
        this.world = overworld;

        if (optionalCenter != null) {
            Location fixed = new Location(overworld,
                    optionalCenter.getBlockX(),
                    findSafeSurfaceY(overworld, optionalCenter.getBlockX(), optionalCenter.getBlockZ()),
                    optionalCenter.getBlockZ());
            preloadAndActivateNest(overworld, fixed);
        } else {
            findSafeLocationAsync(overworld, 0, chosen -> {
                if (!plugin.isEnabled()) {
                    this.startingAsync = false;
                    return;
                }
                preloadAndActivateNest(overworld, chosen);
            });
        }
        return true;
    }

    private void preloadAndActivateNest(World w, Location center) {
        List<CompletableFuture<?>> futures = new ArrayList<>();
        int cx = center.getBlockX();
        int cz = center.getBlockZ();
        for (int chunkX = (cx - NEST_RADIUS - 2) >> 4; chunkX <= (cx + NEST_RADIUS + 2) >> 4; chunkX++) {
            for (int chunkZ = (cz - NEST_RADIUS - 2) >> 4; chunkZ <= (cz + NEST_RADIUS + 2) >> 4; chunkZ++) {
                futures.add(w.getChunkAtAsync(chunkX, chunkZ));
            }
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) return;
                    activateNestAt(w, center);
                })
        );
    }

    private void activateNestAt(World w, Location center) {
        this.world = w;
        this.nestCenter = normalizeBlockLocation(center);
        this.secondsRemaining = EVENT_DURATION_SECONDS;
        this.abilityTimer = 0;
        this.compassTickCounter = 0;
        this.minionPointsAwarded = 0;
        this.queenDefeated = false;

        this.queenEntityId = null;
        this.minionIds.clear();
        this.triggeredPhases.clear();
        this.damageByTeam.clear();
        this.originalBlocks.clear();
        this.protectedSolidBlocks.clear();
        this.breakableWebBlocks.clear();
        this.active = true;

        buildGrandSpiderNest();
        spawnSpiderQueen();
        spawnNestHologram();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.PURPLE,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🕷 O NINHO DA ARANHA RAINHA SURGIU!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 📍 Localização: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(this.nestCenter), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" ⚔ Queime ou corte as teias e derrote a Aranha Rainha Gigante (600 HP)!", NamedTextColor.YELLOW));
        Bukkit.broadcast(Component.text(" 🏆 1º em dano: +" + TeamManager.POINTS_SPIDER_TOP_DAMAGE + " pts | 2º em dano: +" + TeamManager.POINTS_SPIDER_SECOND_DAMAGE + " pts | Último golpe: +" + TeamManager.POINTS_SPIDER_LAST_HIT + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Ninho-Aranha-Rainha", "AR", this.nestCenter, XaeroWaypointUtil.COLOR_DARK_RED);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_SPIDER_DEATH, SoundCategory.MASTER, 0.8f, 0.5f);
        }

        if (compassManager != null) {
            compassManager.giveOrUpdateAllPlayers(CompassEventType.SPIDER_NEST, this.nestCenter, "Ninho da Aranha Rainha");
        }
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    private void spawnSpiderQueen() {
        Location spawnLoc = nestCenter.clone().add(0.5, 1.5, 0.5);
        Spider queen = world.spawn(spawnLoc, Spider.class, s -> {
            s.customName(Component.text("🕷 ARANHA RAINHA", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
            s.setCustomNameVisible(true);
            s.setPersistent(true);
            s.setRemoveWhenFarAway(false);
            s.setGlowing(true);
            s.getPersistentDataContainer().set(queenKey, PersistentDataType.BYTE, (byte) 1);

            AttributeInstance maxHp = s.getAttribute(Attribute.MAX_HEALTH);
            if (maxHp != null) {
                maxHp.setBaseValue(QUEEN_MAX_HP);
                s.setHealth(QUEEN_MAX_HP);
            }
            AttributeInstance scale = s.getAttribute(Attribute.SCALE);
            if (scale != null) {
                scale.setBaseValue(2.6); // Aranha gigante imponente!
            }
            AttributeInstance dmg = s.getAttribute(Attribute.ATTACK_DAMAGE);
            if (dmg != null) {
                dmg.setBaseValue(9.5);
            }
            AttributeInstance speed = s.getAttribute(Attribute.MOVEMENT_SPEED);
            if (speed != null) {
                speed.setBaseValue(0.34);
            }
            AttributeInstance kb = s.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kb != null) {
                kb.setBaseValue(0.65);
            }
        });
        this.queenEntityId = queen.getUniqueId();
    }

    public void handleQueenDamaged(Player attacker, double finalDamage) {
        if (!active || queenDefeated || attacker == null || finalDamage <= 0) {
            return;
        }
        Team team = teamManager.getPlayerTeam(attacker.getUniqueId());
        if (team != null) {
            String key = team.getName().toLowerCase(Locale.ROOT);
            damageByTeam.merge(key, finalDamage, Double::sum);
        }

        // Checa fases da Rainha (75%, 50%, 25% HP)
        double hpAfter = Math.max(0.0, getQueenCurrentHp() - finalDamage);
        int pct = (int) Math.round((hpAfter / QUEEN_MAX_HP) * 100.0);
        for (int threshold : new int[]{75, 50, 25}) {
            if (pct <= threshold && triggeredPhases.add(threshold)) {
                triggerQueenPhaseAbility(threshold);
            }
        }
    }

    private void triggerQueenPhaseAbility(int hpPct) {
        Location qLoc = getQueenLocation();
        if (qLoc == null || world == null) return;

        world.playSound(qLoc, Sound.ENTITY_SPIDER_AMBIENT, SoundCategory.HOSTILE, 3.0f, 0.45f);
        world.spawnParticle(Particle.WITCH, qLoc.clone().add(0, 1.5, 0), 45, 2.5, 1.5, 2.5, 0.08);
        spawnMinionWave(5);
        castWebAndVenomBurst(qLoc);

        Bukkit.broadcast(Component.text("🕷 [Aranha Rainha] ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                .append(Component.text("A Aranha Rainha chegou a " + hpPct + "% de vida e liberou uma Ninhada Venenosa!", NamedTextColor.LIGHT_PURPLE)));
    }

    private void castWebAndVenomBurst(Location origin) {
        if (origin == null || world == null) return;
        for (Player p : world.getPlayers()) {
            if (p.getLocation().distanceSquared(origin) <= 12.0 * 12.0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 80, 0, false, true, true));
                Block feet = p.getLocation().getBlock();
                if (feet.getType().isAir() && canModifyBlock(feet)) {
                    Location norm = normalizeBlockLocation(feet.getLocation());
                    originalBlocks.computeIfAbsent(norm, k -> feet.getBlockData().clone());
                    breakableWebBlocks.add(norm);
                    feet.setType(Material.COBWEB, false);
                }
            }
        }
    }

    private void spawnMinionWave(int count) {
        if (world == null || nestCenter == null) return;
        // Limita total de filhotes vivos a 14 para manter TPS liso
        minionIds.removeIf(id -> {
            Entity e = Bukkit.getEntity(id);
            return e == null || !e.isValid() || e.isDead();
        });
        int canSpawn = Math.max(0, 14 - minionIds.size());
        int toSpawn = Math.min(count, canSpawn);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        for (int i = 0; i < toSpawn; i++) {
            double ang = rng.nextDouble(0, Math.PI * 2);
            double dist = rng.nextDouble(3.0, 8.0);
            Location loc = nestCenter.clone().add(0.5 + Math.cos(ang) * dist, 1.5, 0.5 + Math.sin(ang) * dist);
            Entity e = world.spawnEntity(loc, EntityType.CAVE_SPIDER);
            if (e instanceof LivingEntity living) {
                living.customName(Component.text("🕷 Filhote da Rainha", NamedTextColor.LIGHT_PURPLE));
                living.setCustomNameVisible(false);
                living.setPersistent(false);
                living.getPersistentDataContainer().set(minionKey, PersistentDataType.BYTE, (byte) 1);
                minionIds.add(living.getUniqueId());
            }
        }
    }

    public void handleMinionKilled(Player killer) {
        if (!active || killer == null || minionPointsAwarded >= MAX_MINION_POINTS_EVENT) {
            return;
        }
        Team team = teamManager.getPlayerTeam(killer.getUniqueId());
        if (team != null) {
            minionPointsAwarded++;
            teamManager.awardTeamPoints(team, TeamManager.POINTS_SPIDER_MINION, "Abateu Filhote da Aranha Rainha (" + killer.getName() + ")");
        }
    }

    public void handleQueenKilled(Player killer, Location deathLoc) {
        if (!active || queenDefeated) {
            return;
        }
        this.queenDefeated = true;

        Location dropSpot = (deathLoc != null && deathLoc.getWorld() != null) ? deathLoc.clone().add(0, 0.5, 0) : nestCenter.clone().add(0.5, 1.5, 0.5);
        dropQueenBossLoot(dropSpot);
        world.playSound(dropSpot, Sound.ENTITY_ENDER_DRAGON_DEATH, SoundCategory.MASTER, 1.0f, 1.3f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, dropSpot, 3, 1.5, 1.0, 1.5, 0.0);

        // Ranking de dano por time
        List<Map.Entry<String, Double>> ranked = damageByTeam.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                .toList();

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🕷 A ARANHA RAINHA FOI DERROTADA!", NamedTextColor.GOLD, TextDecoration.BOLD));

        if (!ranked.isEmpty()) {
            Team first = teamManager.getTeamByName(ranked.get(0).getKey());
            if (first != null) {
                teamManager.awardTeamPoints(first, TeamManager.POINTS_SPIDER_TOP_DAMAGE, "1º em dano na Aranha Rainha");
                Bukkit.broadcast(Component.text(" 🥇 1º em Dano: ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                        .append(first.getFormattedTag())
                        .append(Component.text(" " + first.getName() + " (" + (int) Math.round(ranked.get(0).getValue()) + " dano) → ", NamedTextColor.WHITE))
                        .append(Component.text("+" + TeamManager.POINTS_SPIDER_TOP_DAMAGE + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD)));
            }
        }
        if (ranked.size() >= 2) {
            Team second = teamManager.getTeamByName(ranked.get(1).getKey());
            if (second != null) {
                teamManager.awardTeamPoints(second, TeamManager.POINTS_SPIDER_SECOND_DAMAGE, "2º em dano na Aranha Rainha");
                Bukkit.broadcast(Component.text(" 🥈 2º em Dano: ", NamedTextColor.GRAY, TextDecoration.BOLD)
                        .append(second.getFormattedTag())
                        .append(Component.text(" " + second.getName() + " (" + (int) Math.round(ranked.get(1).getValue()) + " dano) → ", NamedTextColor.WHITE))
                        .append(Component.text("+" + TeamManager.POINTS_SPIDER_SECOND_DAMAGE + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD)));
            }
        }
        if (killer != null) {
            Team killerTeam = teamManager.getPlayerTeam(killer.getUniqueId());
            if (killerTeam != null) {
                teamManager.awardTeamPoints(killerTeam, TeamManager.POINTS_SPIDER_LAST_HIT, "Último golpe na Aranha Rainha (" + killer.getName() + ")");
                Bukkit.broadcast(Component.text(" ⚔ Golpe Final: ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(killerTeam.getFormattedTag())
                        .append(Component.text(" " + killer.getName() + " → ", NamedTextColor.WHITE))
                        .append(Component.text("+" + TeamManager.POINTS_SPIDER_LAST_HIT + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD)));
            }
        }

        Bukkit.broadcast(Component.text(" ⏳ O Ninho desaparecerá em 20 segundos — colete o loot no centro!", NamedTextColor.AQUA));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        if (secondsRemaining > 20) {
            secondsRemaining = 20;
        }
        updateBossBar();
    }

    private void dropQueenBossLoot(Location loc) {
        World w = loc.getWorld();
        if (w == null) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        // Minerios triplicados (3x), Netherite/Detrito mantido em 1x!
        w.dropItemNaturally(loc, new ItemStack(Material.DIAMOND, 18));          // 3x
        w.dropItemNaturally(loc, new ItemStack(Material.GOLD_INGOT, 30));       // 3x
        w.dropItemNaturally(loc, new ItemStack(Material.IRON_INGOT, 36));       // 3x
        w.dropItemNaturally(loc, new ItemStack(Material.GOLDEN_APPLE, 4));
        w.dropItemNaturally(loc, new ItemStack(Material.EXPERIENCE_BOTTLE, 24));
        w.dropItemNaturally(loc, new ItemStack(Material.STRING, 32));
        w.dropItemNaturally(loc, new ItemStack(Material.FERMENTED_SPIDER_EYE, 4));

        if (rng.nextDouble() < 0.30) {
            w.dropItemNaturally(loc, new ItemStack(Material.ANCIENT_DEBRIS, 1)); // 1x sem triplicar
        }

        ItemStack potion = new ItemStack(Material.SPLASH_POTION, 2);
        if (potion.getItemMeta() instanceof PotionMeta pm) {
            pm.setBasePotionType(PotionType.STRONG_HEALING);
            potion.setItemMeta(pm);
        }
        w.dropItemNaturally(loc, potion);

        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK, 1);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta esm) {
            Enchantment chosen = rng.nextBoolean() ? Enchantment.SHARPNESS : Enchantment.PROTECTION;
            esm.addStoredEnchant(chosen, 3, true);
            book.setItemMeta(esm);
        }
        w.dropItemNaturally(loc, book);
    }

    private void tickSecond() {
        if (!active) return;
        secondsRemaining--;

        if (!queenDefeated) {
            Entity q = queenEntityId != null ? Bukkit.getEntity(queenEntityId) : null;
            if (q instanceof Spider queen && queen.isValid() && !queen.isDead()) {
                // Mantem a Aranha Rainha dentro do Ninho
                if (queen.getLocation().distanceSquared(nestCenter) > 20.0 * 20.0) {
                    queen.teleport(nestCenter.clone().add(0.5, 1.5, 0.5));
                }
                int hp = (int) Math.ceil(queen.getHealth());
                queen.customName(Component.text("🕷 ARANHA RAINHA (" + hp + "/" + (int) QUEEN_MAX_HP + " HP)", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
                world.spawnParticle(Particle.WITCH, queen.getLocation().add(0, 1.2, 0), 5, 0.7, 0.5, 0.7, 0.02);

                abilityTimer++;
                if (abilityTimer >= 22) {
                    abilityTimer = 0;
                    castWebAndVenomBurst(queen.getLocation());
                }
            }
        }

        updateBossBar();

        compassTickCounter++;
        if (compassTickCounter >= 3) {
            compassTickCounter = 0;
            if (compassManager != null) {
                String lbl = queenDefeated ? "Ninho (Saque)" : "Aranha Rainha (" + (int) Math.ceil(getQueenCurrentHp()) + " HP)";
                compassManager.giveOrUpdateAllPlayers(CompassEventType.SPIDER_NEST, nestCenter, lbl);
            }
        }

        if (secondsRemaining <= 0) {
            Bukkit.broadcast(Component.text("🕷 [Ninho da Aranha Rainha] ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("O Ninho e todas as teias foram removidos do mapa!", NamedTextColor.GREEN)));
            stopEvent(false);
        }
    }

    public void stopEvent(boolean announceCancel) {
        if (!active && !startingAsync) return;
        this.active = false;
        this.startingAsync = false;

        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }

        // Carrega os chunks do ninho antes de remover entidades para garantir que a Aranha Rainha,
        // filhotes e holograma nunca fiquem presos em chunks descarregados quando ninguem foi ao evento.
        if (world != null && nestCenter != null) {
            int centerChunkX = nestCenter.getBlockX() >> 4;
            int centerChunkZ = nestCenter.getBlockZ() >> 4;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    org.bukkit.Chunk chunk = world.getChunkAt(centerChunkX + dx, centerChunkZ + dz);
                    if (!chunk.isLoaded()) {
                        chunk.load();
                    }
                    for (Entity ent : chunk.getEntities()) {
                        if (isSpiderQueen(ent) || isSpiderMinion(ent)
                                || ent.getUniqueId().equals(queenEntityId)
                                || ent.getUniqueId().equals(hologramId)
                                || minionIds.contains(ent.getUniqueId())) {
                            ent.remove();
                        }
                    }
                }
            }
        }

        if (queenEntityId != null) {
            Entity q = Bukkit.getEntity(queenEntityId);
            if (q != null && q.isValid()) q.remove();
            queenEntityId = null;
        }
        for (UUID mId : minionIds) {
            Entity e = Bukkit.getEntity(mId);
            if (e != null && e.isValid()) e.remove();
        }
        minionIds.clear();

        if (hologramId != null) {
            Entity h = Bukkit.getEntity(hologramId);
            if (h != null) h.remove();
            hologramId = null;
        }

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.SPIDER_NEST);
        }

        restoreAllBlocksSafely();
        damageByTeam.clear();
        triggeredPhases.clear();

        if (announceCancel) {
            Bukkit.broadcast(Component.text("🕷 [Ninho da Aranha Rainha] ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("O evento foi encerrado por um administrador.", NamedTextColor.YELLOW)));
        }
    }

    public void shutdown() {
        stopEvent(false);
    }

    public void handlePlayerJoin(Player player) {
        if (active && bossBar != null && player != null) {
            player.showBossBar(bossBar);
        }
    }

    /**
     * Remove aranhas rainha/filhotes orfaos ao carregar qualquer chunk caso o evento nao esteja ativo
     * (ou nao pertenca a entidade do evento ativo atual).
     */
    public void cleanupOrphansInChunk(org.bukkit.Chunk chunk) {
        if (chunk == null) {
            return;
        }
        for (Entity entity : chunk.getEntities()) {
            if (isSpiderQueen(entity)) {
                if (!active || !entity.getUniqueId().equals(queenEntityId)) {
                    entity.remove();
                }
            } else if (isSpiderMinion(entity)) {
                if (!active || !minionIds.contains(entity.getUniqueId())) {
                    entity.remove();
                }
            }
        }
    }

    // =========================================================================
    // CONSTRUCAO DO MEGA NINHO DA ARANHA RAINHA (RAIO 13, 27x14x27)
    // =========================================================================

    private void buildGrandSpiderNest() {
        int cx = nestCenter.getBlockX();
        int cy = nestCenter.getBlockY();
        int cz = nestCenter.getBlockZ();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        // 1. Bacia sombria circular (raio 13) + limpeza interna + muralha organica com 4 entradas largas
        for (int dx = -NEST_RADIUS; dx <= NEST_RADIUS; dx++) {
            for (int dz = -NEST_RADIUS; dz <= NEST_RADIUS; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > NEST_RADIUS + 0.4) continue;

                // Fundacao solida caso terreno caia
                for (int down = -1; down >= -3; down--) {
                    Block below = world.getBlockAt(cx + dx, cy + down, cz + dz);
                    if (below.getType().isAir() || below.isLiquid()) {
                        setNestSolidBlock(cx + dx, cy + down, cz + dz, Material.COBBLED_DEEPSLATE);
                    }
                }

                // Piso cavernoso sombrio com veios roxos
                Material floorMat;
                double r = rng.nextDouble();
                if (dist <= 3.5) floorMat = (r < 0.45) ? Material.CRYING_OBSIDIAN : Material.SCULK;
                else if (r < 0.35) floorMat = Material.DEEPSLATE_TILES;
                else if (r < 0.60) floorMat = Material.BLACKSTONE;
                else if (r < 0.80) floorMat = Material.MOSSY_COBBLESTONE;
                else floorMat = Material.SCULK;
                setNestSolidBlock(cx + dx, cy, cz + dz, floorMat);

                // Limpa o ar interno ate +13
                for (int dy = 1; dy <= 13; dy++) {
                    Block b = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!b.getType().isAir()) {
                        setNestAirBlock(cx + dx, cy + dy, cz + dz);
                    }
                }

                // Muralha externa organica (anel 11.5..13.4) com 4 entradas largas (N, S, L, O)
                boolean isEntrance = (Math.abs(dx) <= 2 || Math.abs(dz) <= 2);
                if (dist >= 11.2 && !isEntrance) {
                    int wallH = 6 + rng.nextInt(3);
                    for (int dy = 1; dy <= wallH; dy++) {
                        Material wm = (dy >= wallH - 1 && rng.nextDouble() < 0.3) ? Material.CRYING_OBSIDIAN
                                : (rng.nextDouble() < 0.55 ? Material.DEEPSLATE_BRICKS : Material.BLACKSTONE);
                        setNestSolidBlock(cx + dx, cy + dy, cz + dz, wm);
                    }
                }

                // Teias espalhadas no interior (quebraveis/queimaveis sem dropar teia infinita)
                if (dist >= 4.0 && dist <= 10.5 && !isEntrance && rng.nextDouble() < 0.14) {
                    setNestWebBlock(cx + dx, cy + 1, cz + dz);
                    if (rng.nextDouble() < 0.4) {
                        setNestWebBlock(cx + dx, cy + 2, cz + dz);
                    }
                }
            }
        }

        // 2. 8 Arcos Gigantes curvos ("patas/raizes negras") subindo ate +12 sobre o ninho!
        for (int leg = 0; leg < 8; leg++) {
            double angle = (leg * Math.PI / 4.0) + (Math.PI / 8.0);
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            for (int step = 0; step <= 12; step++) {
                double frac = step / 12.0; // 0 na borda (r=12.5) -> 1 perto do topo (r=3.5)
                double rCur = 12.5 - frac * 9.0;
                int ay = 1 + (int) Math.round(Math.sin(frac * Math.PI * 0.62) * 11.5);
                int ax = cx + (int) Math.round(cos * rCur);
                int az = cz + (int) Math.round(sin * rCur);
                Material archMat = (step % 3 == 0) ? Material.OBSIDIAN : Material.POLISHED_BLACKSTONE;
                setNestSolidBlock(ax, cy + ay, az, archMat);
                setNestSolidBlock(ax, cy + ay + 1, az, Material.DEEPSLATE_BRICKS);

                // Casulos pendurados de teia e ovos brilhantes no meio dos arcos!
                if (step == 7) {
                    setNestWebBlock(ax, cy + ay - 1, az);
                    setNestWebBlock(ax, cy + ay - 2, az);
                    setNestSolidBlock(ax, cy + ay - 3, az, Material.WHITE_WOOL);
                    setNestSolidBlock(ax, cy + ay - 4, az, Material.SHROOMLIGHT);
                }
            }
        }

        // 3. 4 Sacos de Ovos Brilhantes no chao (iluminando o ninho sombrio)
        int[][] eggCoords = {{-6, -6}, {6, -6}, {-6, 6}, {6, 6}};
        for (int[] ec : eggCoords) {
            setNestSolidBlock(cx + ec[0], cy + 1, cz + ec[1], Material.AMETHYST_BLOCK);
            setNestSolidBlock(cx + ec[0], cy + 2, cz + ec[1], Material.OCHRE_FROGLIGHT);
            setNestWebBlock(cx + ec[0] + 1, cy + 1, cz + ec[1]);
            setNestWebBlock(cx + ec[0], cy + 1, cz + ec[1] + 1);
        }
    }

    private void setNestSolidBlock(int x, int y, int z, Material mat) {
        Block b = world.getBlockAt(x, y, z);
        if (!canModifyBlock(b)) return;
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedSolidBlocks.add(norm);
        breakableWebBlocks.remove(norm);
        b.setType(mat, false);
    }

    private void setNestWebBlock(int x, int y, int z) {
        Block b = world.getBlockAt(x, y, z);
        if (!canModifyBlock(b)) return;
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedSolidBlocks.remove(norm);
        breakableWebBlocks.add(norm);
        b.setType(Material.COBWEB, false);
    }

    private void setNestAirBlock(int x, int y, int z) {
        Block b = world.getBlockAt(x, y, z);
        if (!canModifyBlock(b)) return;
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        b.setType(Material.AIR, false);
    }

    private void spawnNestHologram() {
        TextDisplay td = world.spawn(nestCenter.clone().add(0.5, 5.5, 0.5), TextDisplay.class, h -> {
            h.setBillboard(Display.Billboard.CENTER);
            h.setShadowed(true);
            h.setSeeThrough(true);
            h.setPersistent(false);
            h.setBackgroundColor(Color.fromARGB(170, 35, 5, 45));
            h.getPersistentDataContainer().set(nestHoloKey, PersistentDataType.BYTE, (byte) 1);
            h.text(Component.text("🕷 NINHO DA ARANHA RAINHA", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("1º Dano: +40 pts | 2º Dano: +20 pts | Finalizador: +15 pts", NamedTextColor.GOLD)));
        });
        this.hologramId = td.getUniqueId();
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
        if (originalBlocks.isEmpty()) return;
        List<Player> nearbyPlayers = new ArrayList<>();
        if (world != null && nestCenter != null) {
            for (Player p : world.getPlayers()) {
                if (p.getLocation().distanceSquared(nestCenter) <= (NEST_RADIUS + 4) * (NEST_RADIUS + 4)) {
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
        protectedSolidBlocks.clear();
        breakableWebBlocks.clear();
    }

    private double getQueenCurrentHp() {
        if (queenDefeated || queenEntityId == null) return 0.0;
        Entity e = Bukkit.getEntity(queenEntityId);
        return (e instanceof LivingEntity le && le.isValid() && !le.isDead()) ? le.getHealth() : 0.0;
    }

    private Location getQueenLocation() {
        Entity e = queenEntityId != null ? Bukkit.getEntity(queenEntityId) : null;
        return (e != null && e.isValid()) ? e.getLocation() : nestCenter;
    }

    private void updateBossBar() {
        if (bossBar == null) return;
        bossBar.name(buildBossBarTitle());
        if (queenDefeated) {
            bossBar.color(BossBar.Color.GREEN);
            bossBar.progress(0.0f);
        } else {
            bossBar.color(BossBar.Color.PURPLE);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) (getQueenCurrentHp() / QUEEN_MAX_HP))));
        }
    }

    private Component buildBossBarTitle() {
        if (queenDefeated) {
            return Component.text("🕷 ARANHA RAINHA DERROTADA! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                    .append(Component.text("| Removendo ninho em " + secondsRemaining + "s", NamedTextColor.YELLOW));
        }
        int hp = (int) Math.ceil(getQueenCurrentHp());
        return Component.text("🕷 ARANHA RAINHA ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text("[" + hp + "/" + (int) QUEEN_MAX_HP + " HP] ", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text("| ⏳ " + formatTime(secondsRemaining), NamedTextColor.WHITE));
    }

    private void findSafeLocationAsync(World w, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) return;
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int x = spawn.getBlockX() - 260;
        int z = spawn.getBlockZ() + 220;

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
            if (!plugin.isEnabled()) return;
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
        if (zoneManager != null && (zoneManager.isBuildProtected(probe) || zoneManager.isPvpBlocked(probe))) return true;
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (w.getName().equalsIgnoreCase(base.getWorldName())) {
                    if (Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + NEST_RADIUS + 18
                            && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + NEST_RADIUS + 18) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasNearbyTileEntities(World w, int cx, int cy, int cz) {
        for (int dx = -NEST_RADIUS; dx <= NEST_RADIUS; dx += 4) {
            for (int dz = -NEST_RADIUS; dz <= NEST_RADIUS; dz += 4) {
                for (int dy = -1; dy <= 4; dy += 2) {
                    if (w.getBlockAt(cx + dx, cy + dy, cz + dz).getState() instanceof TileState) return true;
                }
            }
        }
        return false;
    }

    public Location computeLocationInFrontOf(Player player) {
        World w = player.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) return null;
        Vector dir = player.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.001) dir = new Vector(0, 0, 1);
        else dir.normalize().multiply(18.0);
        int x = player.getLocation().getBlockX() + (int) Math.round(dir.getX());
        int z = player.getLocation().getBlockZ() + (int) Math.round(dir.getZ());
        return new Location(w, x, findSafeSurfaceY(w, x, z), z);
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
