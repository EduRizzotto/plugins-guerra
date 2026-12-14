package com.eduardo.teams.bifrost;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.battleroyale.BattleRoyaleManager;
import com.eduardo.teams.ctf.CtfManager;
import com.eduardo.teams.dimension.DimensionLockManager;
import com.eduardo.teams.boatrace.BoatRaceManager;
import com.eduardo.teams.horserace.HorseRaceManager;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.relic.RelicManager;
import com.eduardo.teams.sabotage.SabotageManager;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Gerencia o machado lendario "Bifrost" (obtido apenas com chance rara em AirDrops):
 * - Shift + Botao Direito: salva a posicao atual diretamente no machado.
 * - Segurar Botao Direito por 10 segundos (fora de PvP): canaliza a ponte arco-iris e teleporta para o destino salvo.
 * - Entrar em combate PvP ou soltar o botao direito cancela a canalizacao imediatamente.
 */
public class BifrostManager {

    public static final int MAX_USES = 3;
    public static final int CHANNEL_DURATION_SECONDS = 10;
    public static final int CHANNEL_DURATION_TICKS = CHANNEL_DURATION_SECONDS * 20; // 200 ticks = 10s
    private static final float CONSUMABLE_SECONDS = 10.5f;

    private static final class ChannelSession {
        private final EquipmentSlot hand;
        private final Location destination;
        private final long startTimeMs;
        private int lastAnnouncedSecond = -1;
        private int ticksElapsed = 0;

        private ChannelSession(EquipmentSlot hand, Location destination, long startTimeMs) {
            this.hand = hand;
            this.destination = destination;
            this.startTimeMs = startTimeMs;
        }
    }

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final NamespacedKey bifrostKey;
    private final NamespacedKey usesKey;
    private final NamespacedKey worldKey;
    private final NamespacedKey xKey;
    private final NamespacedKey yKey;
    private final NamespacedKey zKey;
    private final NamespacedKey yawKey;
    private final NamespacedKey pitchKey;

    private final Map<UUID, ChannelSession> activeChannels = new HashMap<>();
    private BukkitTask channelTask;

    public BifrostManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.bifrostKey = new NamespacedKey(plugin, "bifrost_axe");
        this.usesKey = new NamespacedKey(plugin, "bifrost_uses");
        this.worldKey = new NamespacedKey(plugin, "bifrost_world");
        this.xKey = new NamespacedKey(plugin, "bifrost_x");
        this.yKey = new NamespacedKey(plugin, "bifrost_y");
        this.zKey = new NamespacedKey(plugin, "bifrost_z");
        this.yawKey = new NamespacedKey(plugin, "bifrost_yaw");
        this.pitchKey = new NamespacedKey(plugin, "bifrost_pitch");
        startChannelTask();
    }

    public void shutdown() {
        if (channelTask != null) {
            channelTask.cancel();
            channelTask = null;
        }
        for (UUID uuid : new ArrayList<>(activeChannels.keySet())) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                p.clearActiveItem();
            }
        }
        activeChannels.clear();
    }

    /**
     * Cria um novo Machado de Ferro Encantado "Bifrost" pronto para uso.
     */
    public ItemStack createBifrostItem() {
        ItemStack item = new ItemStack(Material.IRON_AXE, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.addEnchant(Enchantment.UNBREAKING, 3, true);
            meta.addEnchant(Enchantment.SHARPNESS, 2, true);
            meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);

            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            pdc.set(bifrostKey, PersistentDataType.BYTE, (byte) 1);
            pdc.set(usesKey, PersistentDataType.INTEGER, MAX_USES);

            applyDisplayAndLore(meta, null, MAX_USES);
            item.setItemMeta(meta);
        }
        applyConsumableComponent(item);
        return item;
    }

    /**
     * Aplica o componente nativo de uso continuo (10.5s) com animacao de tridente (erguer o machado para o ceu),
     * permitindo detectar com 100% de precisao quando o jogador esta segurando ou soltou o botao direito!
     */
    public void applyConsumableComponent(ItemStack item) {
        if (item == null || item.getType() != Material.IRON_AXE) {
            return;
        }
        ItemUseAnimation anim;
        try {
            anim = ItemUseAnimation.valueOf("TRIDENT");
        } catch (IllegalArgumentException ignored) {
            anim = ItemUseAnimation.SPEAR;
        }
        Consumable consumable = Consumable.consumable()
                .consumeSeconds(CONSUMABLE_SECONDS)
                .animation(anim)
                .sound(Key.key("minecraft", "intentionally_empty"))
                .hasConsumeParticles(false)
                .build();
        item.setData(DataComponentTypes.CONSUMABLE, consumable);
    }

    public boolean isBifrost(ItemStack item) {
        if (item == null || item.getType() != Material.IRON_AXE || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(bifrostKey, PersistentDataType.BYTE);
    }

    public int getUsesLeft(ItemStack item) {
        if (!isBifrost(item)) {
            return 0;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return MAX_USES;
        }
        Integer uses = meta.getPersistentDataContainer().get(usesKey, PersistentDataType.INTEGER);
        return uses != null ? Math.max(0, uses) : MAX_USES;
    }

    /**
     * Salva a localizacao atual do jogador no machado Bifrost.
     */
    public void saveLocationToBifrost(Player player, ItemStack item, Location loc) {
        if (player == null || !isBifrost(item) || loc == null || loc.getWorld() == null) {
            return;
        }

        com.eduardo.teams.base.BaseManager baseManager = plugin.getBaseManager();
        if (baseManager != null) {
            com.eduardo.teams.base.BaseManager.TeamBase base = baseManager.getBaseAt(loc);
            if (base != null) {
                com.eduardo.teams.model.Team playerTeam = teamManager.getPlayerTeam(player.getUniqueId());
                boolean isEnemyBase = (playerTeam == null || !base.getTeamKey().equalsIgnoreCase(playerTeam.getName()));
                if (isEnemyBase) {
                    player.sendMessage(Component.text("⚡ [Bifrost] ", NamedTextColor.RED, TextDecoration.BOLD)
                            .append(Component.text("Você não pode salvar um ponto de teleporte dentro da base inimiga de ", NamedTextColor.RED).decoration(TextDecoration.BOLD, false))
                            .append(Component.text(base.getTeamDisplayName(), NamedTextColor.GOLD, TextDecoration.BOLD))
                            .append(Component.text("!", NamedTextColor.RED).decoration(TextDecoration.BOLD, false)));
                    player.playSound(loc, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.9f, 0.7f);
                    return;
                }
            }
        }

        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(worldKey, PersistentDataType.STRING, loc.getWorld().getName());
        pdc.set(xKey, PersistentDataType.DOUBLE, loc.getX());
        pdc.set(yKey, PersistentDataType.DOUBLE, loc.getY());
        pdc.set(zKey, PersistentDataType.DOUBLE, loc.getZ());
        pdc.set(yawKey, PersistentDataType.FLOAT, loc.getYaw());
        pdc.set(pitchKey, PersistentDataType.FLOAT, loc.getPitch());

        applyDisplayAndLore(meta, loc, getUsesLeft(item));
        item.setItemMeta(meta);
        applyConsumableComponent(item);

        String dimName = formatDimension(loc.getWorld());
        player.sendMessage(Component.text("⚡ [Bifrost] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(Component.text("Posição salva com sucesso: ", NamedTextColor.GREEN).decoration(TextDecoration.BOLD, false))
                .append(Component.text("X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ() + " (" + dimName + ")", NamedTextColor.GOLD, TextDecoration.BOLD)));
        player.playSound(loc, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 1.0f, 1.4f);
        spawnRainbowRing(loc, 0.9, 18, 0.4);
    }

    /**
     * Le a localizacao salva no PDC do machado Bifrost (ou null se ainda nao houver destino).
     */
    public Location getSavedLocation(ItemStack item) {
        if (!isBifrost(item)) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String worldName = pdc.get(worldKey, PersistentDataType.STRING);
        Double x = pdc.get(xKey, PersistentDataType.DOUBLE);
        Double y = pdc.get(yKey, PersistentDataType.DOUBLE);
        Double z = pdc.get(zKey, PersistentDataType.DOUBLE);
        Float yaw = pdc.get(yawKey, PersistentDataType.FLOAT);
        Float pitch = pdc.get(pitchKey, PersistentDataType.FLOAT);

        if (worldName == null || x == null || y == null || z == null) {
            return null;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return null;
        }
        return new Location(world, x, y, z, yaw != null ? yaw : 0.0f, pitch != null ? pitch : 0.0f);
    }

    public boolean isChanneling(UUID playerId) {
        return playerId != null && activeChannels.containsKey(playerId);
    }

    /**
     * Verifica se o jogador pode iniciar ou concluir o teleporte da Bifrost.
     * Retorna uma mensagem de erro ou null se estiver tudo liberado.
     */
    public String validateTeleportAllowed(Player player, Location destination) {
        if (player == null) {
            return "Jogador inválido.";
        }
        if (destination == null || destination.getWorld() == null) {
            return "Nenhum destino salvo! Use Shift + Botão Direito para salvar sua posição primeiro.";
        }
        int combatSec = teamManager.getCombatRemainingSeconds(player.getUniqueId());
        if (combatSec > 0) {
            return "Você está em combate PvP (" + combatSec + "s)! A Bifrost não funciona em combate.";
        }

        // Bloqueia se o destino estiver em uma dimensao bloqueada (/close nether ou /close end)
        DimensionLockManager dimLock = plugin.getDimensionLockManager();
        if (dimLock != null && dimLock.isEnvironmentBlocked(destination.getWorld().getEnvironment())) {
            return "A dimensão do destino salvo está bloqueada no momento!";
        }

        // Bloqueia se estiver carregando itens objetivos de eventos competitivos
        CtfManager ctf = plugin.getCtfManager();
        if (ctf != null && ctf.isActive() && destination.getWorld().getEnvironment() == World.Environment.NETHER) {
            return "O Nether está bloqueado durante o evento Capture The Flag!";
        }
        if (ctf != null && ctf.isCarryingFlag(player.getUniqueId())) {
            return "Você não pode usar a Bifrost enquanto carrega uma Bandeira do Capture The Flag!";
        }
        RelicManager relic = plugin.getRelicManager();
        if (relic != null && relic.isCarrier(player.getUniqueId())) {
            return "Você não pode usar a Bifrost enquanto carrega a Relíquia da Guerra!";
        }
        SabotageManager sabotage = plugin.getSabotageManager();
        if (sabotage != null && sabotage.isCarrier(player.getUniqueId())) {
            return "Você não pode usar a Bifrost enquanto carrega a Bomba da Sabotagem!";
        }
        HorseRaceManager horseRace = plugin.getHorseRaceManager();
        if (horseRace != null && horseRace.isParticipant(player.getUniqueId())) {
            return "Você não pode usar a Bifrost durante a Corrida de Cavalos!";
        }
        BoatRaceManager boatRace = plugin.getBoatRaceManager();
        if (boatRace != null && boatRace.isParticipant(player.getUniqueId())) {
            return "Você não pode usar a Bifrost durante a Corrida de Barcos!";
        }

        // Durante o Battle Royale, impede teleportar para fora da zona segura (ou outra dimensao)
        BattleRoyaleManager br = plugin.getBattleRoyaleManager();
        if (br != null && br.isActive()) {
            World arenaWorld = br.getArenaWorld();
            if (arenaWorld == null || !arenaWorld.equals(destination.getWorld())
                    || !arenaWorld.getWorldBorder().isInside(destination)) {
                return "O destino da Bifrost está fora da Zona Segura do Battle Royale!";
            }
        }

        return null;
    }

    public boolean startChanneling(Player player, EquipmentSlot hand, ItemStack item) {
        if (player == null || !isBifrost(item)) {
            return false;
        }
        // Garante que o componente Consumable esteja presente mesmo em itens antigos
        if (!item.hasData(DataComponentTypes.CONSUMABLE)) {
            applyConsumableComponent(item);
        }

        Location dest = getSavedLocation(item);
        String error = validateTeleportAllowed(player, dest);
        if (error != null) {
            player.sendMessage(Component.text("⚡ [Bifrost] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text(error, NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.9f, 0.7f);
            return false;
        }

        ChannelSession session = new ChannelSession(hand, dest, System.currentTimeMillis());
        activeChannels.put(player.getUniqueId(), session);
        player.playSound(player.getLocation(), Sound.BLOCK_BEACON_AMBIENT, SoundCategory.PLAYERS, 0.9f, 1.1f);
        return true;
    }

    public void cancelChanneling(Player player, String reason, boolean showSound) {
        if (player == null) {
            return;
        }
        ChannelSession removed = activeChannels.remove(player.getUniqueId());
        if (removed == null) {
            return;
        }
        if (player.isOnline()) {
            player.clearActiveItem();
            if (reason != null && !reason.isBlank()) {
                player.sendActionBar(Component.text("✖ " + reason, NamedTextColor.RED, TextDecoration.BOLD));
                player.sendMessage(Component.text("⚡ [Bifrost] ", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.text(reason, NamedTextColor.RED).decoration(TextDecoration.BOLD, false)));
            }
            if (showSound) {
                player.playSound(player.getLocation(), Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 0.8f, 0.8f);
            }
        }
    }

    private void startChannelTask() {
        // Roda a cada 2 ticks (0.1s) para barra suave, particulas arco-iris e deteccao imediata de soltar/PvP
        this.channelTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickChannels, 2L, 2L);
    }

    private void tickChannels() {
        if (activeChannels.isEmpty()) {
            return;
        }

        for (UUID uuid : new ArrayList<>(activeChannels.keySet())) {
            ChannelSession session = activeChannels.get(uuid);
            if (session == null) {
                continue;
            }
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline() || player.isDead()) {
                activeChannels.remove(uuid);
                continue;
            }

            session.ticksElapsed += 2;

            // 1. Verifica se entrou em combate PvP durante a canalizacao
            if (teamManager.getCombatRemainingSeconds(uuid) > 0) {
                cancelChanneling(player, "Canalização cancelada! Você entrou em combate PvP!", true);
                continue;
            }

            // 2. Verifica se ainda esta segurando o botao direito com a Bifrost na mao
            // Damos uma tolerancia de 4 ticks (0.2s) logo no inicio para o cliente confirmar o estado handRaised
            if (session.ticksElapsed >= 6) {
                if (!player.hasActiveItem() || !isBifrost(player.getActiveItem())) {
                    cancelChanneling(player, "Canalização cancelada (você soltou o botão direito).", false);
                    continue;
                }
            } else {
                ItemStack inHand = player.getInventory().getItem(session.hand);
                if (!isBifrost(inHand)) {
                    cancelChanneling(player, "Canalização cancelada (você trocou de item).", false);
                    continue;
                }
            }

            // 3. Revalida restricoes de destino/eventos
            String blockError = validateTeleportAllowed(player, session.destination);
            if (blockError != null) {
                cancelChanneling(player, blockError, true);
                continue;
            }

            long elapsedMs = System.currentTimeMillis() - session.startTimeMs;
            int usedTicks = Math.max(session.ticksElapsed, player.getActiveItemUsedTime());

            // 4. Completou os 10 segundos!
            if (elapsedMs >= CHANNEL_DURATION_SECONDS * 1000L || usedTicks >= CHANNEL_DURATION_TICKS) {
                activeChannels.remove(uuid);
                executeBifrostTeleport(player, session.hand, session.destination);
                continue;
            }

            // 5. Atualiza barra visual na ActionBar + efeitos sonoros e particulas arco-iris da Bifrost
            double progress = Math.min(1.0, (double) elapsedMs / (CHANNEL_DURATION_SECONDS * 1000.0));
            double remainingSec = Math.max(0.0, (CHANNEL_DURATION_SECONDS * 1000L - elapsedMs) / 1000.0);

            int filled = (int) Math.round(progress * 10.0);
            StringBuilder bar = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                bar.append(i < filled ? "■" : "□");
            }

            player.sendActionBar(
                    Component.text("⚡ Canalizando Bifrost ", NamedTextColor.AQUA, TextDecoration.BOLD)
                            .append(Component.text("[" + bar + "] ", NamedTextColor.GOLD, TextDecoration.BOLD))
                            .append(Component.text(String.format("%.1fs", remainingSec), NamedTextColor.YELLOW, TextDecoration.BOLD))
            );

            // Som crescente a cada segundo
            int secFloor = (int) (elapsedMs / 1000L);
            if (secFloor != session.lastAnnouncedSecond) {
                session.lastAnnouncedSecond = secFloor;
                float pitch = 0.65f + (secFloor * 0.12f);
                player.getWorld().playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, SoundCategory.PLAYERS, 0.8f, Math.min(2.0f, pitch));
            }

            // Vortice arco-iris subindo ao redor do jogador (fica mais intenso perto do fim)
            double height = 0.2 + (progress * 2.2);
            spawnRainbowRing(player.getLocation(), 1.15 - (progress * 0.35), 8, height);
            player.getWorld().spawnParticle(Particle.END_ROD, player.getLocation().add(0, height, 0), 2, 0.25, 0.2, 0.25, 0.02);
        }
    }

    private void executeBifrostTeleport(Player player, EquipmentSlot hand, Location destination) {
        if (player == null || !player.isOnline() || destination == null || destination.getWorld() == null) {
            return;
        }
        player.clearActiveItem();

        Location origin = player.getLocation().clone();
        World originWorld = origin.getWorld();
        World destWorld = destination.getWorld();

        // Efeito epico de partida (Raio visual inofensivo + pilar arco-iris pro ceu)
        if (originWorld != null) {
            originWorld.strikeLightningEffect(origin);
            originWorld.playSound(origin, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 1.3f, 0.85f);
            originWorld.playSound(origin, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.2f, 1.2f);
            spawnBifrostBeam(origin);
        }

        // Carrega o chunk de destino de forma assincrona para evitar lag e teleporta
        int cx = destination.getBlockX() >> 4;
        int cz = destination.getBlockZ() >> 4;
        destWorld.getChunkAtAsync(cx, cz).thenAccept(chunk -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead()) {
                return;
            }
            // Checagem final de combate antes do teleporte efetivo
            if (teamManager.getCombatRemainingSeconds(player.getUniqueId()) > 0) {
                player.sendMessage(Component.text("⚔ [Bifrost] Teleporte cancelado pois você entrou em combate PvP!", NamedTextColor.RED));
                return;
            }

            player.teleport(destination);
            destWorld.strikeLightningEffect(destination);
            destWorld.playSound(destination, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 1.3f, 1.0f);
            destWorld.playSound(destination, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.2f, 1.3f);
            spawnBifrostBeam(destination);

            Title title = Title.title(
                    Component.text("⚡ BIFROST", NamedTextColor.AQUA, TextDecoration.BOLD),
                    Component.text("Teleporte concluído para " + destination.getBlockX() + ", " + destination.getBlockY() + ", " + destination.getBlockZ(), NamedTextColor.GOLD),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(400))
            );
            player.showTitle(title);
            consumeOneUse(player, hand, destination);
        }));
    }

    private void consumeOneUse(Player player, EquipmentSlot hand, Location savedLoc) {
        ItemStack item = player.getInventory().getItem(hand);
        if (!isBifrost(item)) {
            return;
        }
        int remaining = getUsesLeft(item) - 1;
        if (remaining <= 0) {
            player.getInventory().setItem(hand, null);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 1.0f, 0.9f);
            player.sendMessage(Component.text("⚡ [Bifrost] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("Teleporte concluído! A energia da sua Bifrost se esgotou após 3 usos.", NamedTextColor.RED).decoration(TextDecoration.BOLD, false)));
        } else {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, remaining);
                applyDisplayAndLore(meta, savedLoc, remaining);
                item.setItemMeta(meta);
                applyConsumableComponent(item);
            }
            player.sendMessage(Component.text("⚡ [Bifrost] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("Você atravessou a Ponte Bifrost! Usos restantes: ", NamedTextColor.GREEN).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(remaining + "/" + MAX_USES, NamedTextColor.GOLD, TextDecoration.BOLD)));
        }
    }

    private void spawnRainbowRing(Location center, double radius, int points, double yOffset) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        long now = System.currentTimeMillis();
        double baseAngle = (now % 3600L) / 180.0;
        for (int i = 0; i < points; i++) {
            double angle = baseAngle + (2.0 * Math.PI * i / points);
            double x = center.getX() + Math.cos(angle) * radius;
            double z = center.getZ() + Math.sin(angle) * radius;
            float hue = (float) (((double) i / points + (now % 2000L) / 2000.0) % 1.0);
            int rgb = java.awt.Color.HSBtoRGB(hue, 0.95f, 1.0f);
            Color color = Color.fromRGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
            world.spawnParticle(Particle.DUST, x, center.getY() + yOffset, z, 1, 0, 0, 0, 0, new Particle.DustOptions(color, 1.3f));
        }
    }

    private void spawnBifrostBeam(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        // Pilar arco-iris vertical de 18 blocos de altura
        for (int y = 0; y <= 18; y++) {
            float hue = (y % 12) / 12.0f;
            int rgb = java.awt.Color.HSBtoRGB(hue, 0.95f, 1.0f);
            Color color = Color.fromRGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
            Particle.DustOptions dust = new Particle.DustOptions(color, 2.0f);
            for (int k = 0; k < 6; k++) {
                double angle = (2.0 * Math.PI * k / 6.0) + (y * 0.35);
                double x = loc.getX() + Math.cos(angle) * 0.9;
                double z = loc.getZ() + Math.sin(angle) * 0.9;
                world.spawnParticle(Particle.DUST, x, loc.getY() + y * 0.7, z, 1, 0.05, 0.05, 0.05, 0, dust);
            }
        }
    }

    private void applyDisplayAndLore(ItemMeta meta, Location savedLoc, int usesLeft) {
        meta.displayName(
                Component.text("⚡ Bifrost", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .decoration(TextDecoration.ITALIC, false)
        );

        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Relíquia rara exclusiva de AirDrops.", NamedTextColor.LIGHT_PURPLE)
                .decoration(TextDecoration.ITALIC, false));
        lore.add(Component.text("⚡ Usos restantes: ", NamedTextColor.GRAY)
                .append(Component.text(usesLeft + "/" + MAX_USES, usesLeft > 1 ? NamedTextColor.GREEN : NamedTextColor.RED, TextDecoration.BOLD))
                .decoration(TextDecoration.ITALIC, false));
        lore.add(Component.empty());

        if (savedLoc != null && savedLoc.getWorld() != null) {
            String dim = formatDimension(savedLoc.getWorld());
            lore.add(Component.text("📍 Destino salvo: ", NamedTextColor.GRAY)
                    .append(Component.text("X: " + savedLoc.getBlockX() + ", Y: " + savedLoc.getBlockY() + ", Z: " + savedLoc.getBlockZ() + " (" + dim + ")", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .decoration(TextDecoration.ITALIC, false));
        } else {
            lore.add(Component.text("📍 Destino salvo: ", NamedTextColor.GRAY)
                    .append(Component.text("Nenhum (marque com Shift + Clique Direito)", NamedTextColor.RED))
                    .decoration(TextDecoration.ITALIC, false));
        }

        lore.add(Component.empty());
        lore.add(Component.text("• ", NamedTextColor.DARK_GRAY)
                .append(Component.text("Shift + Botão Direito: ", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text("Salvar posição atual", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                .decoration(TextDecoration.ITALIC, false));
        lore.add(Component.text("• ", NamedTextColor.DARK_GRAY)
                .append(Component.text("Segurar Botão Direito (10s): ", NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text("Teleportar ao destino", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                .decoration(TextDecoration.ITALIC, false));
        lore.add(Component.text("• ", NamedTextColor.DARK_GRAY)
                .append(Component.text("Cancela imediatamente se entrar em combate PvP!", NamedTextColor.RED))
                .decoration(TextDecoration.ITALIC, false));

        meta.lore(lore);
    }

    private String formatDimension(World world) {
        if (world == null) {
            return "Mundo";
        }
        return switch (world.getEnvironment()) {
            case NORMAL -> "Overworld";
            case NETHER -> "Nether";
            case THE_END -> "The End";
            default -> world.getName();
        };
    }
}
