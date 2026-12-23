package com.eduardo.teams.voice;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VolumeCategory;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.audiochannel.LocationalAudioChannel;
import de.maxhenkel.voicechat.api.audiochannel.StaticAudioChannel;
import de.maxhenkel.voicechat.api.events.CreateGroupEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.mp3.Mp3Decoder;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoderMode;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Integracao com o Simple Voice Chat.
 * Cria um grupo persistente ("Team Group: <Nome> [<TAG>]") visivel para todos na tecla V -> Group,
 * mas que permite a entrada apenas de membros daquele time.
 */
public class TeamVoicechatIntegration implements VoicechatPlugin {

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;

    private static final String INCURSION_MUSIC_CATEGORY = "incursion_music";
    private static final String CUSTOM_DISCS_CATEGORY = "custom_discs";

    private volatile VoicechatServerApi serverApi;
    private volatile short[] incursionEndPcm;
    private final Map<String, short[]> customDiscTracks = new ConcurrentHashMap<>();
    private final Map<String, AudioPlayer> activeJukeboxPlayers = new ConcurrentHashMap<>();
    private final Map<UUID, AudioPlayer> activeIncursionPlayers = new ConcurrentHashMap<>();
    // teamKey (lowercase) -> Group
    private final Map<String, Group> teamGroups = new ConcurrentHashMap<>();
    // group UUID -> teamKey (lowercase)
    private final Map<UUID, String> groupToTeamKey = new ConcurrentHashMap<>();

    public TeamVoicechatIntegration(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
    }

    @Override
    public String getPluginId() {
        return "teams_voicechat";
    }

    @Override
    public void initialize(VoicechatApi api) {
        plugin.getLogger().info("Simple Voice Chat API inicializada com o TeamsPlugin!");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, this::onVoicechatServerStarted);
        registration.registerEvent(CreateGroupEvent.class, this::onCreateGroup);
        registration.registerEvent(JoinGroupEvent.class, this::onJoinGroup);
    }

    private void onVoicechatServerStarted(VoicechatServerStartedEvent event) {
        this.serverApi = event.getVoicechat();
        registerIncursionVolumeCategory();
        registerCustomDiscsVolumeCategory();
        loadIncursionMusicAsync();
        loadCustomDiscTrackAsync("paradisus", "disc_paradisus.opus");
        loadCustomDiscTrackAsync("styx", "disc_styx.opus");
        loadCustomDiscTrackAsync("doomsday", "disc_doomsday.opus");
        syncAllTeams();
        plugin.getLogger().info("Grupos de voz dos times sincronizados no Simple Voice Chat!");
    }

    private void registerCustomDiscsVolumeCategory() {
        if (serverApi == null) return;
        try {
            VolumeCategory cat = serverApi.volumeCategoryBuilder()
                    .setId(CUSTOM_DISCS_CATEGORY)
                    .setName("Discos Customizados")
                    .setDescription("Músicas dos discos customizados em Jukeboxes")
                    .build();
            serverApi.registerVolumeCategory(cat);
        } catch (Exception e) {
            plugin.getLogger().warning("[VoiceChat] Nao foi possivel registrar categoria de volume de Discos: " + e.getMessage());
        }
    }

    public void loadCustomDiscTrackAsync(String trackId, String resourceName) {
        VoicechatServerApi api = this.serverApi;
        if (api == null) return;
        String key = trackId.toLowerCase(Locale.ROOT);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                File customFile = new File(plugin.getDataFolder(), resourceName);
                InputStream in = customFile.exists()
                        ? new FileInputStream(customFile)
                        : plugin.getResource(resourceName);
                if (in == null) {
                    plugin.getLogger().warning("[VoiceChat] Recurso de disco nao encontrado: " + resourceName);
                    return;
                }
                try (InputStream stream = new BufferedInputStream(in)) {
                    short[] decoded = decodeVco1OpusStream(api, stream);
                    if (decoded != null && decoded.length > 0) {
                        customDiscTracks.put(key, decoded);
                        plugin.getLogger().info("[VoiceChat] Disco customizado '" + key + "' carregado (" + (decoded.length / 48000) + "s)!");
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().warning("[VoiceChat] Erro ao carregar disco '" + key + "': " + e.getMessage());
            }
        });
    }

    private void registerIncursionVolumeCategory() {
        if (serverApi == null) return;
        try {
            VolumeCategory cat = serverApi.volumeCategoryBuilder()
                    .setId(INCURSION_MUSIC_CATEGORY)
                    .setName("Incursão")
                    .setDescription("Música da Incursão do End")
                    .build();
            serverApi.registerVolumeCategory(cat);
        } catch (Exception e) {
            plugin.getLogger().warning("[VoiceChat] Nao foi possivel registrar categoria de volume da Incursao: " + e.getMessage());
        }
    }

    private void loadIncursionMusicAsync() {
        VoicechatServerApi api = this.serverApi;
        if (api == null) return;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                // 1. Custom WAV em plugins/TeamsPlugin/incursion_end.wav
                File customWav = new File(plugin.getDataFolder(), "incursion_end.wav");
                if (customWav.exists()) {
                    try (InputStream stream = new BufferedInputStream(new FileInputStream(customWav))) {
                        short[] decoded = decodeWavStream(stream);
                        if (decoded != null && decoded.length > 0) {
                            this.incursionEndPcm = decoded;
                            plugin.getLogger().info("[VoiceChat] Musica customizada (WAV) da Incursao do End carregada (" + (decoded.length / 48000) + "s)!");
                            return;
                        }
                    }
                }

                // 2. Opus pre-codificado (custom em plugins/TeamsPlugin/incursion_end.opus ou embutido no JAR)
                File customOpus = new File(plugin.getDataFolder(), "incursion_end.opus");
                InputStream opusIn = customOpus.exists()
                        ? new FileInputStream(customOpus)
                        : plugin.getResource("incursion_end.opus");
                if (opusIn != null) {
                    try (InputStream stream = new BufferedInputStream(opusIn)) {
                        short[] decoded = decodeVco1OpusStream(api, stream);
                        if (decoded != null && decoded.length > 0) {
                            this.incursionEndPcm = decoded;
                            plugin.getLogger().info("[VoiceChat] Musica da Incursao do End (Opus) carregada (" + (decoded.length / 48000) + "s)!");
                            return;
                        }
                    }
                }

                // 3. Fallback MP3 (caso uma versao futura do Simple Voice Chat forneca Mp3Decoder)
                File customMp3 = new File(plugin.getDataFolder(), "incursion_end.mp3");
                InputStream mp3In = customMp3.exists()
                        ? new FileInputStream(customMp3)
                        : plugin.getResource("incursion_end.mp3");
                if (mp3In != null) {
                    try (InputStream stream = mp3In) {
                        Mp3Decoder decoder = api.createMp3Decoder(stream);
                        if (decoder != null) {
                            short[] decoded = decoder.decode();
                            if (decoded != null && decoded.length > 0) {
                                this.incursionEndPcm = decoded;
                                plugin.getLogger().info("[VoiceChat] Musica da Incursao do End (MP3) carregada (" + (decoded.length / 48000) + "s)!");
                                return;
                            }
                        }
                    }
                }

                plugin.getLogger().warning("[VoiceChat] Nenhuma fonte de audio valida encontrada para a Incursao do End.");
            } catch (Exception e) {
                plugin.getLogger().warning("[VoiceChat] Erro ao carregar musica da Incursao do End: " + e.getMessage());
            }
        });
    }

    private short[] decodeVco1OpusStream(VoicechatServerApi api, InputStream rawStream) throws Exception {
        DataInputStream in = new DataInputStream(rawStream);
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!"VCO1".equals(new String(magic, StandardCharsets.US_ASCII))) {
            throw new IllegalArgumentException("Cabecalho invalido em incursion_end.opus");
        }
        int frameCount = in.readInt();
        if (frameCount <= 0 || frameCount > 500_000) {
            throw new IllegalArgumentException("Numero de frames invalido: " + frameCount);
        }

        OpusDecoder decoder = api.createDecoder();
        if (decoder == null) {
            throw new IllegalStateException("OpusDecoder indisponivel no Simple Voice Chat");
        }
        try {
            short[] result = new short[frameCount * 960];
            int cursor = 0;
            for (int i = 0; i < frameCount; i++) {
                int len = in.readUnsignedShort();
                byte[] pkt = new byte[len];
                in.readFully(pkt);
                short[] frame = decoder.decode(pkt);
                if (frame != null && frame.length > 0) {
                    if (cursor + frame.length > result.length) {
                        short[] expanded = new short[Math.max(result.length * 2, cursor + frame.length)];
                        System.arraycopy(result, 0, expanded, 0, cursor);
                        result = expanded;
                    }
                    System.arraycopy(frame, 0, result, cursor, frame.length);
                    cursor += frame.length;
                }
            }
            if (cursor == result.length) {
                return result;
            }
            short[] trimmed = new short[cursor];
            System.arraycopy(result, 0, trimmed, 0, cursor);
            return trimmed;
        } finally {
            if (!decoder.isClosed()) {
                decoder.close();
            }
        }
    }

    private short[] decodeWavStream(InputStream rawStream) throws Exception {
        try (AudioInputStream source = AudioSystem.getAudioInputStream(rawStream)) {
            AudioFormat targetFormat = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    48000.0f,
                    16,
                    1,
                    2,
                    48000.0f,
                    false
            );
            try (AudioInputStream pcmStream = AudioSystem.getAudioInputStream(targetFormat, source)) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int read;
                while ((read = pcmStream.read(buf)) != -1) {
                    baos.write(buf, 0, read);
                }
                byte[] bytes = baos.toByteArray();
                short[] samples = new short[bytes.length / 2];
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
                return samples;
            }
        }
    }

    public boolean isIncursionMusicReady() {
        short[] samples = this.incursionEndPcm;
        return this.serverApi != null && samples != null && samples.length > 0;
    }

    public boolean isPlayerConnectedToVoicechat(UUID playerId) {
        VoicechatServerApi api = this.serverApi;
        if (api == null || playerId == null) return false;
        VoicechatConnection conn = api.getConnectionOf(playerId);
        return conn != null && conn.isConnected();
    }

    /**
     * Toca a musica da Incursao do End UMA vez completa no canal privado (StaticAudioChannel) do jogador.
     * Retorna true se iniciou com sucesso (ou ja estava tocando).
     */
    public boolean playIncursionEndMusicToPlayer(Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        VoicechatServerApi api = this.serverApi;
        short[] samples = this.incursionEndPcm;
        if (api == null || samples == null || samples.length == 0) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        if (activeIncursionPlayers.containsKey(playerId)) {
            return true;
        }
        VoicechatConnection connection = api.getConnectionOf(playerId);
        if (connection == null || !connection.isConnected()) {
            return false;
        }

        StaticAudioChannel channel = api.createStaticAudioChannel(
                UUID.randomUUID(),
                api.fromServerLevel(player.getWorld()),
                connection
        );
        if (channel == null) {
            return false;
        }
        channel.setCategory(INCURSION_MUSIC_CATEGORY);
        OpusEncoder encoder = api.createEncoder(OpusEncoderMode.AUDIO);
        AudioPlayer audioPlayer = api.createAudioPlayer(channel, encoder, samples);
        audioPlayer.setOnStopped(() -> {
            activeIncursionPlayers.remove(playerId);
            if (encoder != null && !encoder.isClosed()) {
                encoder.close();
            }
        });
        activeIncursionPlayers.put(playerId, audioPlayer);
        audioPlayer.startPlaying();
        return true;
    }

    public void stopAllIncursionMusic() {
        for (AudioPlayer ap : new ArrayList<>(activeIncursionPlayers.values())) {
            try {
                ap.stopPlaying();
            } catch (Exception ignored) {
            }
        }
        activeIncursionPlayers.clear();
    }

    private String jukeboxKey(Location loc) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }

    public boolean isCustomDiscReady(String trackId) {
        short[] samples = customDiscTracks.get(trackId.toLowerCase(Locale.ROOT));
        return this.serverApi != null && samples != null && samples.length > 0;
    }

    /**
     * Toca uma faixa de disco customizado em uma Jukebox via LocationalAudioChannel (raio de 65 blocos).
     */
    public boolean playJukeboxTrack(String trackId, Location blockLoc, Runnable onStoppedCallback) {
        if (blockLoc == null || blockLoc.getWorld() == null) {
            return false;
        }
        VoicechatServerApi api = this.serverApi;
        short[] samples = customDiscTracks.get(trackId.toLowerCase(Locale.ROOT));
        if (api == null || samples == null || samples.length == 0) {
            return false;
        }
        stopJukeboxAt(blockLoc);

        String key = jukeboxKey(blockLoc);
        LocationalAudioChannel channel = api.createLocationalAudioChannel(
                UUID.randomUUID(),
                api.fromServerLevel(blockLoc.getWorld()),
                api.createPosition(blockLoc.getBlockX() + 0.5, blockLoc.getBlockY() + 0.5, blockLoc.getBlockZ() + 0.5)
        );
        if (channel == null) {
            return false;
        }
        channel.setDistance(65.0f);
        channel.setCategory(CUSTOM_DISCS_CATEGORY);

        OpusEncoder encoder = api.createEncoder(OpusEncoderMode.AUDIO);
        AudioPlayer audioPlayer = api.createAudioPlayer(channel, encoder, samples);
        audioPlayer.setOnStopped(() -> {
            activeJukeboxPlayers.remove(key, audioPlayer);
            if (encoder != null && !encoder.isClosed()) {
                encoder.close();
            }
            if (onStoppedCallback != null) {
                Bukkit.getScheduler().runTask(plugin, onStoppedCallback);
            }
        });
        activeJukeboxPlayers.put(key, audioPlayer);
        audioPlayer.startPlaying();
        return true;
    }

    public void stopJukeboxAt(Location blockLoc) {
        if (blockLoc == null || blockLoc.getWorld() == null) {
            return;
        }
        AudioPlayer existing = activeJukeboxPlayers.remove(jukeboxKey(blockLoc));
        if (existing != null) {
            try {
                existing.stopPlaying();
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isJukeboxPlayingAt(Location blockLoc) {
        if (blockLoc == null || blockLoc.getWorld() == null) {
            return false;
        }
        AudioPlayer ap = activeJukeboxPlayers.get(jukeboxKey(blockLoc));
        return ap != null && ap.isPlaying();
    }

    public void stopAllJukeboxMusic() {
        for (AudioPlayer ap : new ArrayList<>(activeJukeboxPlayers.values())) {
            try {
                ap.stopPlaying();
            } catch (Exception ignored) {
            }
        }
        activeJukeboxPlayers.clear();
    }

    /**
     * Sincroniza todos os times registrados criando seus respectivos grupos persistentes no Voice Chat.
     */
    public void syncAllTeams() {
        if (serverApi == null) {
            return;
        }
        for (Team team : teamManager.getAllTeams()) {
            ensureTeamGroup(team);
        }
    }

    /**
     * Cria (ou retorna) o grupo persistente do time no Simple Voice Chat.
     */
    public Group ensureTeamGroup(Team team) {
        if (serverApi == null || team == null) {
            return null;
        }
        String key = team.getName().toLowerCase(Locale.ROOT);
        Group existing = teamGroups.get(key);
        if (existing != null) {
            return existing;
        }

        Group group = serverApi.groupBuilder()
                .setName(formatGroupName(team))
                .setPersistent(true)
                .setHidden(false)
                .setType(Group.Type.OPEN)
                .build();

        teamGroups.put(key, group);
        groupToTeamKey.put(group.getId(), key);
        return group;
    }

    /**
     * Atualiza o grupo de voz do time (ex: quando a tag muda), mantendo membros conectados no novo grupo.
     */
    public void refreshTeamGroup(Team team) {
        if (serverApi == null || team == null) {
            return;
        }
        String key = team.getName().toLowerCase(Locale.ROOT);
        Group oldGroup = teamGroups.remove(key);

        List<VoicechatConnection> connectedMembers = new ArrayList<>();
        if (oldGroup != null) {
            groupToTeamKey.remove(oldGroup.getId());
            for (UUID memberId : team.getMembers()) {
                VoicechatConnection conn = serverApi.getConnectionOf(memberId);
                if (conn != null && conn.getGroup() != null && conn.getGroup().getId().equals(oldGroup.getId())) {
                    connectedMembers.add(conn);
                    conn.setGroup(null);
                }
            }
            serverApi.removeGroup(oldGroup.getId());
        }

        Group newGroup = ensureTeamGroup(team);
        if (newGroup != null) {
            for (VoicechatConnection conn : connectedMembers) {
                conn.setGroup(newGroup);
            }
        }
    }

    /**
     * Remove o grupo de voz quando o time e desfeito.
     */
    public void removeTeamGroup(Team team) {
        if (serverApi == null || team == null) {
            return;
        }
        String key = team.getName().toLowerCase(Locale.ROOT);
        Group group = teamGroups.remove(key);
        if (group == null) {
            return;
        }
        groupToTeamKey.remove(group.getId());

        for (UUID memberId : team.getMembers()) {
            VoicechatConnection conn = serverApi.getConnectionOf(memberId);
            if (conn != null && conn.getGroup() != null && conn.getGroup().getId().equals(group.getId())) {
                conn.setGroup(null);
            }
        }
        serverApi.removeGroup(group.getId());
    }

    /**
     * Desconecta um jogador do grupo de voz do time caso ele saia ou seja expulso.
     */
    public void disconnectFromTeamGroup(Team team, UUID playerId) {
        if (serverApi == null || team == null || playerId == null) {
            return;
        }
        String key = team.getName().toLowerCase(Locale.ROOT);
        Group group = teamGroups.get(key);
        if (group == null) {
            return;
        }
        VoicechatConnection conn = serverApi.getConnectionOf(playerId);
        if (conn != null && conn.getGroup() != null && conn.getGroup().getId().equals(group.getId())) {
            conn.setGroup(null);
        }
    }

    /**
     * Coloca o jogador diretamente no grupo de voz do time dele (ex: pelo comando ou GUI).
     */
    public void joinOwnTeamGroup(Player player) {
        if (serverApi == null) {
            player.sendMessage(Component.text("O Simple Voice Chat nao esta ativo no servidor.", NamedTextColor.RED));
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendMessage(Component.text("Voce precisa fazer parte de um time para entrar no Team Group.", NamedTextColor.RED));
            return;
        }
        VoicechatConnection conn = serverApi.getConnectionOf(player.getUniqueId());
        if (conn == null || !conn.isConnected()) {
            player.sendMessage(Component.text("Seu cliente nao esta conectado ao Simple Voice Chat (instale o mod no cliente).", NamedTextColor.RED));
            return;
        }
        Group group = ensureTeamGroup(team);
        if (group != null) {
            conn.setGroup(group);
            player.sendMessage(
                    Component.text("Voce entrou no canal de voz ", NamedTextColor.GREEN)
                            .append(Component.text(formatGroupName(team), NamedTextColor.GOLD))
            );
        }
    }

    /**
     * Impede a criacao de grupos fechados (NORMAL ou ISOLATED), forcando todos os grupos a serem OPEN (Abertos).
     */
    private void onCreateGroup(CreateGroupEvent event) {
        Group group = event.getGroup();
        if (group == null || group.getType() == Group.Type.OPEN) {
            return;
        }

        // Bloqueia a criacao do grupo fechado/isolado
        event.cancel();

        VoicechatConnection conn = event.getConnection();
        if (conn == null || conn.getPlayer() == null || serverApi == null) {
            return;
        }

        UUID playerId = conn.getPlayer().getUuid();

        if (!group.hasPassword()) {
            // Recria automaticamente o grupo no modo OPEN e coloca o jogador nele
            Group openGroup = serverApi.groupBuilder()
                    .setName(group.getName())
                    .setPersistent(group.isPersistent())
                    .setHidden(group.isHidden())
                    .setType(Group.Type.OPEN)
                    .build();
            conn.setGroup(openGroup);

            Bukkit.getScheduler().runTask(plugin, () -> {
                Player bukkitPlayer = Bukkit.getPlayer(playerId);
                if (bukkitPlayer != null && bukkitPlayer.isOnline()) {
                    bukkitPlayer.sendMessage(
                            Component.text("Grupos fechados estao desativados! Seu grupo ", NamedTextColor.YELLOW)
                                    .append(Component.text(group.getName(), NamedTextColor.GOLD))
                                    .append(Component.text(" foi criado automaticamente no modo Aberto (Open).", NamedTextColor.YELLOW))
                    );
                    bukkitPlayer.sendActionBar(
                            Component.text("Grupo convertido para o modo Aberto (Open)!", NamedTextColor.GREEN)
                    );
                }
            });
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player bukkitPlayer = Bukkit.getPlayer(playerId);
                if (bukkitPlayer != null && bukkitPlayer.isOnline()) {
                    bukkitPlayer.sendMessage(
                            Component.text("Grupos fechados/isolados nao sao permitidos! Selecione o tipo ", NamedTextColor.RED)
                                    .append(Component.text("Open (Aberto)", NamedTextColor.GOLD))
                                    .append(Component.text(" ao criar seu grupo.", NamedTextColor.RED))
                    );
                    bukkitPlayer.sendActionBar(
                            Component.text("Apenas grupos Abertos (Open) sao permitidos!", NamedTextColor.RED)
                    );
                }
            });
        }
    }

    /**
     * Intercepta quando qualquer jogador clica para entrar em um grupo na interface do Voice Chat (V -> Group).
     */
    private void onJoinGroup(JoinGroupEvent event) {
        Group group = event.getGroup();
        VoicechatConnection conn = event.getConnection();
        if (group == null || conn == null || conn.getPlayer() == null) {
            return;
        }

        if (group.getType() != Group.Type.OPEN) {
            event.cancel();
            return;
        }

        String teamKey = groupToTeamKey.get(group.getId());
        if (teamKey == null) {
            // Grupo comum criado manualmente por jogadores, permite normalmente
            return;
        }

        UUID playerId = conn.getPlayer().getUuid();
        Team targetTeam = teamManager.getTeamByName(teamKey);

        if (targetTeam == null || !targetTeam.isMember(playerId)) {
            // Bloqueia a entrada de quem nao pertence ao time
            event.cancel();

            Bukkit.getScheduler().runTask(plugin, () -> {
                Player bukkitPlayer = Bukkit.getPlayer(playerId);
                if (bukkitPlayer != null && bukkitPlayer.isOnline()) {
                    String teamDisplay = targetTeam != null ? targetTeam.getName() : teamKey;
                    bukkitPlayer.sendMessage(
                            Component.text("Acesso negado! Apenas membros do time ", NamedTextColor.RED)
                                    .append(Component.text(teamDisplay, NamedTextColor.GOLD))
                                    .append(Component.text(" podem entrar neste Team Group.", NamedTextColor.RED))
                    );
                    bukkitPlayer.sendActionBar(
                            Component.text("Apenas membros do time " + teamDisplay + " podem entrar neste grupo!", NamedTextColor.RED)
                    );
                }
            });
            return;
        }

        Bukkit.getScheduler().runTask(plugin, () -> {
            Player bukkitPlayer = Bukkit.getPlayer(playerId);
            if (bukkitPlayer != null && bukkitPlayer.isOnline()) {
                bukkitPlayer.sendActionBar(
                        Component.text("Conectado ao " + formatGroupName(targetTeam), NamedTextColor.GREEN)
                );
            }
        });
    }

    private String formatGroupName(Team team) {
        return "Team Group: " + team.getName() + " [" + team.getTag() + "]";
    }
}
