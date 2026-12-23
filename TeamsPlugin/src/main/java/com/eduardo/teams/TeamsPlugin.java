package com.eduardo.teams;

import com.eduardo.teams.airdrop.AirDropCommand;
import com.eduardo.teams.airdrop.AirDropListener;
import com.eduardo.teams.airdrop.AirDropManager;
import com.eduardo.teams.airdrop.AirDropStormCommand;
import com.eduardo.teams.aura.AuraCommand;
import com.eduardo.teams.aura.AuraGui;
import com.eduardo.teams.aura.AuraListener;
import com.eduardo.teams.aura.AuraManager;
import com.eduardo.teams.bankheist.BankHeistCommand;
import com.eduardo.teams.bankheist.BankHeistListener;
import com.eduardo.teams.bankheist.BankHeistManager;
import com.eduardo.teams.battleroyale.BattleRoyaleCommand;
import com.eduardo.teams.battleroyale.BattleRoyaleListener;
import com.eduardo.teams.battleroyale.BattleRoyaleManager;
import com.eduardo.teams.bifrost.BifrostListener;
import com.eduardo.teams.bifrost.BifrostManager;
import com.eduardo.teams.bloodmoon.BloodMoonCommand;
import com.eduardo.teams.bloodmoon.BloodMoonListener;
import com.eduardo.teams.bloodmoon.BloodMoonManager;
import com.eduardo.teams.boatrace.BoatRaceCommand;
import com.eduardo.teams.boatrace.BoatRaceListener;
import com.eduardo.teams.boatrace.BoatRaceManager;
import com.eduardo.teams.cobblegen.CobbleGenListener;
import com.eduardo.teams.cobblegen.CobbleGenManager;
import com.eduardo.teams.horserace.HorseRaceCommand;
import com.eduardo.teams.horserace.HorseRaceListener;
import com.eduardo.teams.horserace.HorseRaceManager;
import com.eduardo.teams.skyhunt.SkyHuntCommand;
import com.eduardo.teams.skyhunt.SkyHuntListener;
import com.eduardo.teams.skyhunt.SkyHuntManager;
import com.eduardo.teams.spidernest.SpiderNestCommand;
import com.eduardo.teams.spidernest.SpiderNestListener;
import com.eduardo.teams.spidernest.SpiderNestManager;
import com.eduardo.teams.base.BaseCommand;
import com.eduardo.teams.base.BaseListener;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.board.PlacarCommand;
import com.eduardo.teams.board.RankCommand;
import com.eduardo.teams.board.WallBoardListener;
import com.eduardo.teams.board.WallBoardManager;
import com.eduardo.teams.command.BountyCommand;
import com.eduardo.teams.command.LeaderCommand;
import com.eduardo.teams.command.TeamCommand;
import com.eduardo.teams.compass.EventCompassListener;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.convoy.ConvoyCommand;
import com.eduardo.teams.convoy.ConvoyListener;
import com.eduardo.teams.convoy.ConvoyManager;
import com.eduardo.teams.ctf.CtfCommand;
import com.eduardo.teams.ctf.CtfListener;
import com.eduardo.teams.ctf.CtfManager;
import com.eduardo.teams.dimension.DimensionLockCommand;
import com.eduardo.teams.dimension.DimensionLockListener;
import com.eduardo.teams.dimension.DimensionLockManager;
import com.eduardo.teams.doom.DoomCommand;
import com.eduardo.teams.doom.DoomListener;
import com.eduardo.teams.doom.DoomManager;
import com.eduardo.teams.easteregg.DoomWatcherManager;
import com.eduardo.teams.endcollision.EndOverworldCollisionCommand;
import com.eduardo.teams.endcollision.EndOverworldCollisionListener;
import com.eduardo.teams.endcollision.EndOverworldCollisionManager;
import com.eduardo.teams.incursion.ImpactCommand;
import com.eduardo.teams.incursion.IncursionCommand;
import com.eduardo.teams.incursion.IncursionListener;
import com.eduardo.teams.incursion.IncursionManager;
import com.eduardo.teams.silent.SilentEventListener;
import com.eduardo.teams.silent.SilentEventManager;
import com.eduardo.teams.endstorm.EndStormCommand;
import com.eduardo.teams.endstorm.EndStormListener;
import com.eduardo.teams.endstorm.EndStormManager;
import com.eduardo.teams.netherstorm.NetherStormCommand;
import com.eduardo.teams.netherstorm.NetherStormListener;
import com.eduardo.teams.netherstorm.NetherStormManager;
import com.eduardo.teams.gui.TeamGui;
import com.eduardo.teams.horn.TrackerHornListener;
import com.eduardo.teams.horn.TrackerHornManager;
import com.eduardo.teams.hunt.HuntCommand;
import com.eduardo.teams.hunt.HuntListener;
import com.eduardo.teams.hunt.HuntManager;
import com.eduardo.teams.kit.KitCommand;
import com.eduardo.teams.kit.KitGui;
import com.eduardo.teams.kit.KitListener;
import com.eduardo.teams.kit.KitManager;
import com.eduardo.teams.koth.KothCommand;
import com.eduardo.teams.koth.KothListener;
import com.eduardo.teams.koth.KothManager;
import com.eduardo.teams.listener.CombatListener;
import com.eduardo.teams.listener.GuiListener;
import com.eduardo.teams.listener.KeepGearListener;
import com.eduardo.teams.listener.PlayerChatAndJoinListener;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.meteor.MeteorShowerCommand;
import com.eduardo.teams.meteor.MeteorShowerListener;
import com.eduardo.teams.meteor.MeteorShowerManager;
import com.eduardo.teams.pvp.PvpCommand;
import com.eduardo.teams.pvp.PvpManager;
import com.eduardo.teams.quest.QuestCommand;
import com.eduardo.teams.quest.QuestGui;
import com.eduardo.teams.quest.QuestListener;
import com.eduardo.teams.quest.QuestManager;
import com.eduardo.teams.relic.RelicCommand;
import com.eduardo.teams.relic.RelicListener;
import com.eduardo.teams.relic.RelicManager;
import com.eduardo.teams.sabotage.SabotageCommand;
import com.eduardo.teams.sabotage.SabotageListener;
import com.eduardo.teams.sabotage.SabotageManager;
import com.eduardo.teams.schedule.AutoEventCommand;
import com.eduardo.teams.schedule.AutoEventScheduler;
import com.eduardo.teams.voice.TeamVoicechatIntegration;
import com.eduardo.teams.zone.ZoneCommand;
import com.eduardo.teams.zone.ZoneListener;
import com.eduardo.teams.zone.ZoneManager;
import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public final class TeamsPlugin extends JavaPlugin {

    private TeamManager teamManager;
    private WallBoardManager wallBoardManager;
    private TrackerHornManager trackerHornManager;
    private BifrostManager bifrostManager;
    private CobbleGenManager cobbleGenManager;
    private AirDropManager airDropManager;
    private HuntManager huntManager;
    private QuestManager questManager;
    private RelicManager relicManager;
    private EventCompassManager compassManager;
    private KothManager kothManager;
    private DoomManager doomManager;
    private DimensionLockManager dimensionLockManager;
    private KitManager kitManager;
    private AuraManager auraManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;
    private CtfManager ctfManager;
    private DoomWatcherManager doomWatcherManager;
    private SilentEventManager silentEventManager;
    private IncursionManager incursionManager;
    private EndOverworldCollisionManager endCollisionManager;
    private EndStormManager endStormManager;
    private NetherStormManager netherStormManager;
    private BattleRoyaleManager battleRoyaleManager;
    private ConvoyManager convoyManager;
    private MeteorShowerManager meteorShowerManager;
    private SabotageManager sabotageManager;
    private BloodMoonManager bloodMoonManager;
    private HorseRaceManager horseRaceManager;
    private BoatRaceManager boatRaceManager;
    private BankHeistManager bankHeistManager;
    private SpiderNestManager spiderNestManager;
    private SkyHuntManager skyHuntManager;
    private AutoEventScheduler autoEventScheduler;
    private PvpManager pvpManager;
    private CombatListener combatListener;

    @Override
    public void onEnable() {
        this.teamManager = new TeamManager(this);
        this.compassManager = new EventCompassManager(this);
        TeamGui teamGui = new TeamGui(this, this.teamManager);
        TeamCommand teamCommand = new TeamCommand(this.teamManager, teamGui);

        this.questManager = new QuestManager(this, this.teamManager);
        QuestGui questGui = new QuestGui(this.questManager, this.teamManager);
        teamGui.setQuestGui(questGui);
        QuestCommand questCommand = new QuestCommand(this.questManager, questGui);

        this.relicManager = new RelicManager(this, this.teamManager);
        this.relicManager.setCompassManager(this.compassManager);
        RelicCommand relicCommand = new RelicCommand(this.relicManager);

        this.wallBoardManager = new WallBoardManager(this, this.teamManager);
        PlacarCommand placarCommand = new PlacarCommand(this, this.wallBoardManager);

        this.trackerHornManager = new TrackerHornManager(this);
        this.trackerHornManager.registerRecipe();

        this.cobbleGenManager = new CobbleGenManager(this);

        this.bifrostManager = new BifrostManager(this, this.teamManager);

        this.airDropManager = new AirDropManager(this, this.trackerHornManager);
        this.airDropManager.setBifrostManager(this.bifrostManager);
        this.airDropManager.setCompassManager(this.compassManager);
        AirDropCommand airDropCommand = new AirDropCommand(this.airDropManager);

        this.huntManager = new HuntManager(this, this.teamManager);
        this.huntManager.setQuestManager(this.questManager);
        this.huntManager.setCompassManager(this.compassManager);
        HuntCommand huntCommand = new HuntCommand(this.huntManager);

        this.kothManager = new KothManager(this, this.teamManager);
        this.kothManager.setCompassManager(this.compassManager);
        KothCommand kothCommand = new KothCommand(this.kothManager);

        this.doomManager = new DoomManager(this, this.teamManager);
        this.doomManager.setCompassManager(this.compassManager);
        DoomCommand doomCommand = new DoomCommand(this.doomManager);

        this.dimensionLockManager = new DimensionLockManager(this);
        DimensionLockCommand openCmdExecutor = new DimensionLockCommand(this.dimensionLockManager, true);
        DimensionLockCommand closeCmdExecutor = new DimensionLockCommand(this.dimensionLockManager, false);

        this.kitManager = new KitManager(this);
        KitGui kitGui = new KitGui(this, this.kitManager);
        KitCommand kitCommand = new KitCommand(this.kitManager, kitGui);

        this.auraManager = new AuraManager(this);
        AuraGui auraGui = new AuraGui(this, this.auraManager);
        AuraCommand auraCommand = new AuraCommand(this.auraManager, auraGui);

        this.zoneManager = new ZoneManager(this);
        ZoneCommand protegerCommand = new ZoneCommand(this.zoneManager, false);
        ZoneCommand safezoneCommand = new ZoneCommand(this.zoneManager, true);

        this.baseManager = new BaseManager(this);
        this.teamManager.setBaseManager(this.baseManager);
        this.airDropManager.setZoneManager(this.zoneManager);
        this.airDropManager.setBaseManager(this.baseManager);
        BaseCommand baseCommand = new BaseCommand(this.baseManager, this.teamManager);

        this.ctfManager = new CtfManager(this, this.teamManager, this.baseManager);
        this.doomWatcherManager = new DoomWatcherManager(this);
        this.silentEventManager = new SilentEventManager(this, this.teamManager, this.baseManager, this.zoneManager);
        this.incursionManager = new IncursionManager(this, this.teamManager);
        this.incursionManager.setBaseManager(this.baseManager);
        this.incursionManager.setZoneManager(this.zoneManager);
        this.incursionManager.setCompassManager(this.compassManager);
        this.endCollisionManager = new EndOverworldCollisionManager(this);
        this.endCollisionManager.setBaseManager(this.baseManager);
        this.endCollisionManager.setZoneManager(this.zoneManager);
        this.ctfManager.setCompassManager(this.compassManager);
        baseCommand.setCtfManager(this.ctfManager);
        CtfCommand ctfCommand = new CtfCommand(this.ctfManager);

        this.endStormManager = new EndStormManager(this, this.teamManager);
        this.endStormManager.setCompassManager(this.compassManager);
        EndStormCommand endStormCommand = new EndStormCommand(this.endStormManager);

        this.netherStormManager = new NetherStormManager(this, this.teamManager);
        this.netherStormManager.setCompassManager(this.compassManager);
        NetherStormCommand netherStormCommand = new NetherStormCommand(this.netherStormManager);

        this.battleRoyaleManager = new BattleRoyaleManager(this, this.teamManager);
        this.battleRoyaleManager.setCompassManager(this.compassManager);
        this.battleRoyaleManager.setHuntManager(this.huntManager);
        BattleRoyaleCommand battleRoyaleCommand = new BattleRoyaleCommand(this.battleRoyaleManager);

        this.pvpManager = new PvpManager(this);
        PvpCommand pvpCommand = new PvpCommand(this.pvpManager);

        PluginCommand cmd = getCommand("team");
        if (cmd != null) {
            cmd.setExecutor(placarCommand.wrapTeamExecutor(teamCommand));
            cmd.setTabCompleter(placarCommand.wrapTeamTabCompleter(teamCommand));
        } else {
            getLogger().severe("Comando 'team' nao foi encontrado no plugin.yml!");
        }

        PluginCommand placarCmd = getCommand("placar");
        if (placarCmd != null) {
            placarCmd.setExecutor(placarCommand);
            placarCmd.setTabCompleter(placarCommand);
        }

        PluginCommand berranteCmd = getCommand("berrante");
        if (berranteCmd != null) {
            berranteCmd.setExecutor((sender, command, label, args) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar este comando.", NamedTextColor.RED));
                    return true;
                }
                if (!player.isOp() && !player.hasPermission("teams.admin")) {
                    player.sendMessage(Component.text("Voce nao tem permissao! Crafte o Berrante Localizador na bancada de trabalho.", NamedTextColor.RED));
                    return true;
                }
                player.getInventory().addItem(this.trackerHornManager.createHornItem(TrackerHornManager.MAX_USES));
                player.sendMessage(Component.text("Voce recebeu um Berrante Localizador (10/10)!", NamedTextColor.GREEN));
                return true;
            });
        }

        PluginCommand bifrostCmd = getCommand("bifrost");
        if (bifrostCmd != null) {
            bifrostCmd.setExecutor((sender, command, label, args) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar este comando.", NamedTextColor.RED));
                    return true;
                }
                if (!player.isOp() && !player.hasPermission("teams.admin")) {
                    player.sendMessage(Component.text("⚡ Você não tem permissão! O Bifrost só pode ser encontrado em AirDrops!", NamedTextColor.RED));
                    return true;
                }
                player.getInventory().addItem(this.bifrostManager.createBifrostItem());
                player.sendMessage(Component.text("⚡ Você recebeu o Machado Bifrost! (Shift + Botão Direito para salvar posição, segure Botão Direito por 10s para teleportar)", NamedTextColor.AQUA));
                return true;
            });
        }

        PluginCommand geradorCmd = getCommand("gerador");
        if (geradorCmd != null) {
            geradorCmd.setExecutor((sender, command, label, args) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Apenas jogadores podem usar este comando.", NamedTextColor.RED));
                    return true;
                }
                if (!player.isOp() && !player.hasPermission("teams.admin")) {
                    player.sendMessage(Component.text("⚙ Você não tem permissão! Crafte na bancada (7 Pedregulhos ou Deepslate + 1 Balde de Água + 1 Balde de Lava).", NamedTextColor.RED));
                    return true;
                }
                CobbleGenManager.GeneratorType type = (args.length > 0 && args[0].equalsIgnoreCase("deepslate"))
                        ? CobbleGenManager.GeneratorType.DEEPSLATE
                        : CobbleGenManager.GeneratorType.COBBLE;
                player.getInventory().addItem(this.cobbleGenManager.createGeneratorItem(type));
                player.sendMessage(Component.text("⚙ Você recebeu: " + type.getDisplayName() + " (1 a cada " + type.getIntervalSeconds() + "s)! Coloque em cima de um Funil.", NamedTextColor.GREEN));
                return true;
            });
            geradorCmd.setTabCompleter((sender, command, alias, args) -> {
                if ((!sender.isOp() && !sender.hasPermission("teams.admin")) || args.length != 1) {
                    return java.util.List.of();
                }
                String p = args[0].toLowerCase(java.util.Locale.ROOT);
                return java.util.List.of("cobble", "deepslate").stream().filter(s -> s.startsWith(p)).toList();
            });
        }

        PluginCommand airdropCmd = getCommand("airdrop");
        if (airdropCmd != null) {
            airdropCmd.setExecutor(airDropCommand);
            airdropCmd.setTabCompleter(airDropCommand);
        }

        AirDropStormCommand airDropStormCommand = new AirDropStormCommand(this.airDropManager);
        PluginCommand airdropsCmd = getCommand("airdrops");
        if (airdropsCmd != null) {
            airdropsCmd.setExecutor(airDropStormCommand);
            airdropsCmd.setTabCompleter(airDropStormCommand);
        }

        PluginCommand cacadaCmd = getCommand("cacada");
        if (cacadaCmd != null) {
            cacadaCmd.setExecutor(huntCommand);
            cacadaCmd.setTabCompleter(huntCommand);
        }

        PluginCommand questCmd = getCommand("quest");
        if (questCmd != null) {
            questCmd.setExecutor(questCommand);
            questCmd.setTabCompleter(questCommand);
        }

        PluginCommand reliquiaCmd = getCommand("reliquia");
        if (reliquiaCmd != null) {
            reliquiaCmd.setExecutor(relicCommand);
            reliquiaCmd.setTabCompleter(relicCommand);
        }

        PluginCommand dominioCmd = getCommand("dominio");
        if (dominioCmd != null) {
            dominioCmd.setExecutor(kothCommand);
            dominioCmd.setTabCompleter(kothCommand);
        }

        for (String doomCmdName : new String[]{"doom", "doom2", "doom3"}) {
            PluginCommand doomCmd = getCommand(doomCmdName);
            if (doomCmd != null) {
                doomCmd.setExecutor(doomCommand);
                doomCmd.setTabCompleter(doomCommand);
            }
        }

        PluginCommand openCmd = getCommand("open");
        if (openCmd != null) {
            openCmd.setExecutor(openCmdExecutor);
            openCmd.setTabCompleter(openCmdExecutor);
        }

        PluginCommand closeCmd = getCommand("close");
        if (closeCmd != null) {
            closeCmd.setExecutor(closeCmdExecutor);
            closeCmd.setTabCompleter(closeCmdExecutor);
        }

        LeaderCommand leaderCommand = new LeaderCommand(this.teamManager);
        PluginCommand leaderCmd = getCommand("leader");
        if (leaderCmd != null) {
            leaderCmd.setExecutor(leaderCommand);
            leaderCmd.setTabCompleter(leaderCommand);
        }

        PluginCommand kitCmd = getCommand("kit");
        if (kitCmd != null) {
            kitCmd.setExecutor(kitCommand);
            kitCmd.setTabCompleter(kitCommand);
        }

        PluginCommand auraCmd = getCommand("aura");
        if (auraCmd != null) {
            auraCmd.setExecutor(auraCommand);
            auraCmd.setTabCompleter(auraCommand);
        }

        PluginCommand protegerCmd = getCommand("proteger");
        if (protegerCmd != null) {
            protegerCmd.setExecutor(protegerCommand);
            protegerCmd.setTabCompleter(protegerCommand);
        }

        PluginCommand safezoneCmd = getCommand("safezone");
        if (safezoneCmd != null) {
            safezoneCmd.setExecutor(safezoneCommand);
            safezoneCmd.setTabCompleter(safezoneCommand);
        }

        PluginCommand baseCmd = getCommand("base");
        if (baseCmd != null) {
            baseCmd.setExecutor(baseCommand);
            baseCmd.setTabCompleter(baseCommand);
        }

        PluginCommand ctfCmd = getCommand("capturetheflag");
        if (ctfCmd != null) {
            ctfCmd.setExecutor(ctfCommand);
            ctfCmd.setTabCompleter(ctfCommand);
        }

        PluginCommand endStormCmd = getCommand("tempestadeend");
        if (endStormCmd != null) {
            endStormCmd.setExecutor(endStormCommand);
            endStormCmd.setTabCompleter(endStormCommand);
        }

        PluginCommand netherStormCmd = getCommand("tempestadenether");
        if (netherStormCmd != null) {
            netherStormCmd.setExecutor(netherStormCommand);
            netherStormCmd.setTabCompleter(netherStormCommand);
        }

        PluginCommand brCmd = getCommand("battleroyale");
        if (brCmd != null) {
            brCmd.setExecutor(battleRoyaleCommand);
            brCmd.setTabCompleter(battleRoyaleCommand);
        }

        PluginCommand pvpCmd = getCommand("pvp");
        if (pvpCmd != null) {
            pvpCmd.setExecutor(pvpCommand);
            pvpCmd.setTabCompleter(pvpCommand);
        }

        RankCommand rankCommand = new RankCommand(this.wallBoardManager, this.teamManager);
        PluginCommand rankCmd = getCommand("rank");
        if (rankCmd != null) {
            rankCmd.setExecutor(rankCommand);
            rankCmd.setTabCompleter(rankCommand);
        }

        BountyCommand bountyCommand = new BountyCommand(this.teamManager);
        PluginCommand recompensasCmd = getCommand("recompensas");
        if (recompensasCmd != null) {
            recompensasCmd.setExecutor(bountyCommand);
            recompensasCmd.setTabCompleter(bountyCommand);
        }

        this.convoyManager = new ConvoyManager(this, this.teamManager, this.trackerHornManager);
        this.convoyManager.setCompassManager(this.compassManager);
        this.convoyManager.setZoneManager(this.zoneManager);
        this.convoyManager.setBaseManager(this.baseManager);
        ConvoyCommand convoyCommand = new ConvoyCommand(this.convoyManager);
        PluginCommand convoyCmd = getCommand("comboio");
        if (convoyCmd != null) {
            convoyCmd.setExecutor(convoyCommand);
            convoyCmd.setTabCompleter(convoyCommand);
        }

        this.meteorShowerManager = new MeteorShowerManager(this, this.teamManager);
        this.meteorShowerManager.setCompassManager(this.compassManager);
        this.meteorShowerManager.setZoneManager(this.zoneManager);
        this.meteorShowerManager.setBaseManager(this.baseManager);
        MeteorShowerCommand meteorCommand = new MeteorShowerCommand(this.meteorShowerManager);
        PluginCommand meteorCmd = getCommand("meteoros");
        if (meteorCmd != null) {
            meteorCmd.setExecutor(meteorCommand);
            meteorCmd.setTabCompleter(meteorCommand);
        }

        this.sabotageManager = new SabotageManager(this, this.teamManager);
        this.sabotageManager.setCompassManager(this.compassManager);
        this.sabotageManager.setZoneManager(this.zoneManager);
        this.sabotageManager.setBaseManager(this.baseManager);
        SabotageCommand sabotageCommand = new SabotageCommand(this.sabotageManager);
        PluginCommand sabotageCmd = getCommand("sabotagem");
        if (sabotageCmd != null) {
            sabotageCmd.setExecutor(sabotageCommand);
            sabotageCmd.setTabCompleter(sabotageCommand);
        }

        this.bloodMoonManager = new BloodMoonManager(this, this.teamManager);
        this.bloodMoonManager.setCompassManager(this.compassManager);
        this.bloodMoonManager.setZoneManager(this.zoneManager);
        this.bloodMoonManager.setBaseManager(this.baseManager);
        BloodMoonCommand bloodMoonCommand = new BloodMoonCommand(this.bloodMoonManager);
        PluginCommand bloodMoonCmd = getCommand("luadesangue");
        if (bloodMoonCmd != null) {
            bloodMoonCmd.setExecutor(bloodMoonCommand);
            bloodMoonCmd.setTabCompleter(bloodMoonCommand);
        }

        this.horseRaceManager = new HorseRaceManager(this, this.teamManager);
        this.horseRaceManager.setCompassManager(this.compassManager);
        this.horseRaceManager.setZoneManager(this.zoneManager);
        this.horseRaceManager.setBaseManager(this.baseManager);
        HorseRaceCommand horseRaceCommand = new HorseRaceCommand(this.horseRaceManager);
        PluginCommand horseRaceCmd = getCommand("corrida");
        if (horseRaceCmd != null) {
            horseRaceCmd.setExecutor(horseRaceCommand);
            horseRaceCmd.setTabCompleter(horseRaceCommand);
        }

        this.boatRaceManager = new BoatRaceManager(this, this.teamManager);
        this.boatRaceManager.setCompassManager(this.compassManager);
        this.boatRaceManager.setZoneManager(this.zoneManager);
        this.boatRaceManager.setBaseManager(this.baseManager);
        BoatRaceCommand boatRaceCommand = new BoatRaceCommand(this.boatRaceManager);
        PluginCommand barcosCmd = getCommand("barcos");
        if (barcosCmd != null) {
            barcosCmd.setExecutor(boatRaceCommand);
            barcosCmd.setTabCompleter(boatRaceCommand);
        }

        this.bankHeistManager = new BankHeistManager(this, this.teamManager);
        this.bankHeistManager.setCompassManager(this.compassManager);
        this.bankHeistManager.setZoneManager(this.zoneManager);
        this.bankHeistManager.setBaseManager(this.baseManager);
        BankHeistCommand bankHeistCommand = new BankHeistCommand(this.bankHeistManager);
        PluginCommand bancoCmd = getCommand("banco");
        if (bancoCmd != null) {
            bancoCmd.setExecutor(bankHeistCommand);
            bancoCmd.setTabCompleter(bankHeistCommand);
        }

        this.spiderNestManager = new SpiderNestManager(this, this.teamManager);
        this.spiderNestManager.setCompassManager(this.compassManager);
        this.spiderNestManager.setZoneManager(this.zoneManager);
        this.spiderNestManager.setBaseManager(this.baseManager);
        SpiderNestCommand spiderNestCommand = new SpiderNestCommand(this.spiderNestManager);
        PluginCommand aranhaCmd = getCommand("aranha");
        if (aranhaCmd != null) {
            aranhaCmd.setExecutor(spiderNestCommand);
            aranhaCmd.setTabCompleter(spiderNestCommand);
        }

        this.skyHuntManager = new SkyHuntManager(this, this.teamManager);
        this.skyHuntManager.setCompassManager(this.compassManager);
        this.skyHuntManager.setZoneManager(this.zoneManager);
        this.skyHuntManager.setBaseManager(this.baseManager);
        SkyHuntCommand skyHuntCommand = new SkyHuntCommand(this.skyHuntManager);
        PluginCommand alvosCmd = getCommand("alvos");
        if (alvosCmd != null) {
            alvosCmd.setExecutor(skyHuntCommand);
            alvosCmd.setTabCompleter(skyHuntCommand);
        }

        this.autoEventScheduler = new AutoEventScheduler(this, this.teamManager);
        AutoEventCommand autoEventCommand = new AutoEventCommand(this.autoEventScheduler);
        PluginCommand eventosCmd = getCommand("eventos");
        if (eventosCmd != null) {
            eventosCmd.setExecutor(autoEventCommand);
            eventosCmd.setTabCompleter(autoEventCommand);
        }

        PluginCommand destinoCmd = getCommand("destino");
        if (destinoCmd != null) {
            destinoCmd.setExecutor((sender, command, label, args) -> {
                if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
                    sender.sendMessage("§cApenas administradores podem usar este comando.");
                    return true;
                }
                Player target = null;
                if (args.length >= 1) {
                    target = Bukkit.getPlayerExact(args[0]);
                    if (target == null) {
                        sender.sendMessage("§cJogador \"" + args[0] + "\" não encontrado ou offline.");
                        return true;
                    }
                } else if (sender instanceof Player p) {
                    target = p;
                }
                boolean ok = (target != null)
                        ? this.doomWatcherManager.spawnNearPlayer(target)
                        : this.doomWatcherManager.trySpawnRandomWatcher();
                if (ok) {
                    sender.sendMessage("§2👁 Observador do Destino invocado silenciosamente" + (target != null ? " perto de §e" + target.getName() : "") + "§2.");
                } else {
                    sender.sendMessage("§cNão foi possível encontrar um local escondido adequado agora. Tente novamente em campo aberto.");
                }
                return true;
            });
        }

        IncursionCommand incursionCommand = new IncursionCommand(this.incursionManager);
        PluginCommand incursaoCmd = getCommand("incursao");
        if (incursaoCmd != null) {
            incursaoCmd.setExecutor(incursionCommand);
            incursaoCmd.setTabCompleter(incursionCommand);
        }

        ImpactCommand impactCommand = new ImpactCommand(this.incursionManager);
        PluginCommand impactoCmd = getCommand("impacto");
        if (impactoCmd != null) {
            impactoCmd.setExecutor(impactCommand);
            impactoCmd.setTabCompleter(impactCommand);
        }

        EndOverworldCollisionCommand endColCmd = new EndOverworldCollisionCommand(this.endCollisionManager);
        PluginCommand colisaoEndCmd = getCommand("colisaoend");
        if (colisaoEndCmd != null) {
            colisaoEndCmd.setExecutor(endColCmd);
            colisaoEndCmd.setTabCompleter(endColCmd);
        }

        com.eduardo.teams.disc.CustomDiscManager customDiscManager = new com.eduardo.teams.disc.CustomDiscManager(this);
        getServer().getPluginManager().registerEvents(new com.eduardo.teams.disc.CustomDiscListener(this, customDiscManager), this);
        com.eduardo.teams.disc.DiscoCommand discoCommand = new com.eduardo.teams.disc.DiscoCommand(customDiscManager);
        PluginCommand discoCmd = getCommand("disco");
        if (discoCmd != null) {
            discoCmd.setExecutor(discoCommand);
            discoCmd.setTabCompleter(discoCommand);
        }

        PluginCommand silenciosoCmd = getCommand("silencioso");
        if (silenciosoCmd != null) {
            silenciosoCmd.setExecutor((sender, command, label, args) -> {
                if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
                    sender.sendMessage("§cApenas administradores podem usar este comando.");
                    return true;
                }
                Player target = null;
                SilentEventManager.SilentType type = null;
                if (args.length >= 1) {
                    SilentEventManager.SilentType parsedFirst = SilentEventManager.parseType(args[0]);
                    if (parsedFirst != null) {
                        type = parsedFirst;
                        if (sender instanceof Player p) {
                            target = p;
                        }
                    } else {
                        target = Bukkit.getPlayerExact(args[0]);
                        if (target == null) {
                            sender.sendMessage("§cJogador ou tipo inválido! Use: /silencioso [jogador] [airdrop|meteoro|tesouro]");
                            return true;
                        }
                        if (args.length >= 2) {
                            type = SilentEventManager.parseType(args[1]);
                        }
                    }
                } else if (sender instanceof Player p) {
                    target = p;
                }

                boolean ok = (target != null)
                        ? this.silentEventManager.spawnNearPlayer(target, type)
                        : this.silentEventManager.trySpawnRandomSilentEvent();
                if (ok) {
                    sender.sendMessage("§a✔ Evento Silencioso spawnado" + (target != null ? " perto de §e" + target.getName() : "") + "§a (sem anúncio global).");
                } else {
                    sender.sendMessage("§cNão foi possível encontrar um local seguro no Overworld (fora de bases/safezones) perto do alvo agora.");
                }
                return true;
            });
            silenciosoCmd.setTabCompleter((sender, command, alias, args) -> {
                if (!sender.isOp() && !sender.hasPermission("teams.admin")) {
                    return java.util.Collections.emptyList();
                }
                java.util.List<String> opts = new java.util.ArrayList<>();
                if (args.length == 1) {
                    opts.add("airdrop");
                    opts.add("meteoro");
                    opts.add("tesouro");
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        opts.add(p.getName());
                    }
                } else if (args.length == 2) {
                    opts.add("airdrop");
                    opts.add("meteoro");
                    opts.add("tesouro");
                }
                String prefix = args[args.length - 1].toLowerCase(java.util.Locale.ROOT);
                opts.removeIf(s -> !s.toLowerCase(java.util.Locale.ROOT).startsWith(prefix));
                return opts;
            });
        }

        TrackerHornListener hornListener = new TrackerHornListener(this.trackerHornManager, this.teamManager);
        hornListener.setQuestManager(this.questManager);

        AirDropListener airDropListener = new AirDropListener(this.airDropManager, this.teamManager);
        airDropListener.setQuestManager(this.questManager);

        this.combatListener = new CombatListener(this, this.teamManager);
        this.combatListener.setPvpManager(this.pvpManager);

        PluginManager pm = Bukkit.getPluginManager();
        pm.registerEvents(new GuiListener(this.teamManager, teamGui, teamCommand), this);
        pm.registerEvents(this.combatListener, this);
        pm.registerEvents(new KeepGearListener(this), this);
        pm.registerEvents(new PlayerChatAndJoinListener(this, this.teamManager, teamCommand), this);
        pm.registerEvents(new WallBoardListener(this, this.wallBoardManager), this);
        pm.registerEvents(hornListener, this);
        pm.registerEvents(new CobbleGenListener(this.cobbleGenManager), this);
        pm.registerEvents(new BifrostListener(this.bifrostManager, this.teamManager), this);
        pm.registerEvents(airDropListener, this);
        pm.registerEvents(new HuntListener(this, this.huntManager), this);
        pm.registerEvents(new QuestListener(this.questManager, this.teamManager, questGui, teamGui), this);
        pm.registerEvents(new RelicListener(this, this.relicManager), this);
        pm.registerEvents(new KothListener(this.kothManager), this);
        pm.registerEvents(new DoomListener(this.doomManager, this.teamManager), this);
        pm.registerEvents(new DimensionLockListener(this.dimensionLockManager), this);
        pm.registerEvents(new KitListener(this.kitManager, kitGui), this);
        pm.registerEvents(new AuraListener(this.auraManager, auraGui, this.teamManager), this);
        ZoneListener zoneListener = new ZoneListener(this.zoneManager);
        zoneListener.setBattleRoyaleManager(this.battleRoyaleManager);
        pm.registerEvents(zoneListener, this);
        pm.registerEvents(new BaseListener(this, this.baseManager, this.teamManager), this);
        pm.registerEvents(new CtfListener(this.ctfManager), this);
        pm.registerEvents(new EndStormListener(this.endStormManager), this);
        pm.registerEvents(new NetherStormListener(this.netherStormManager), this);
        pm.registerEvents(new BattleRoyaleListener(this, this.battleRoyaleManager), this);
        pm.registerEvents(new ConvoyListener(this.convoyManager), this);
        pm.registerEvents(new MeteorShowerListener(this.meteorShowerManager), this);
        pm.registerEvents(new SabotageListener(this, this.sabotageManager), this);
        pm.registerEvents(new BloodMoonListener(this.bloodMoonManager), this);
        pm.registerEvents(new HorseRaceListener(this.horseRaceManager), this);
        pm.registerEvents(new BoatRaceListener(this.boatRaceManager), this);
        pm.registerEvents(new BankHeistListener(this.bankHeistManager), this);
        pm.registerEvents(new SpiderNestListener(this.spiderNestManager), this);
        pm.registerEvents(new SkyHuntListener(this.skyHuntManager), this);
        pm.registerEvents(new SilentEventListener(this.silentEventManager), this);
        pm.registerEvents(new IncursionListener(this.incursionManager), this);
        pm.registerEvents(new EndOverworldCollisionListener(this.endCollisionManager), this);
        pm.registerEvents(new EventCompassListener(this.compassManager, null), this);

        BukkitVoicechatService vcService = getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (vcService != null) {
            TeamVoicechatIntegration vcIntegration = new TeamVoicechatIntegration(this, this.teamManager);
            this.voicechatIntegration = vcIntegration;
            this.teamManager.setVoicechatIntegration(vcIntegration);
            if (this.incursionManager != null) {
                this.incursionManager.setVoicechatIntegration(vcIntegration);
            }
            vcService.registerPlugin(vcIntegration);
            getLogger().info("Integracao com Simple Voice Chat registrada com sucesso!");
        } else {
            getLogger().info("Simple Voice Chat nao detectado (integracao de voz desativada).");
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            this.teamManager.updatePlayerDisplay(player);
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (this.wallBoardManager != null) {
                this.wallBoardManager.refreshAllBoards();
            }
        }, 20L);

        getLogger().info("TeamsPlugin v" + getPluginMeta().getVersion() + " ativado com sucesso (com Placares de Parede)!");
    }

    public boolean isBattleRoyaleActive() {
        return this.battleRoyaleManager != null && this.battleRoyaleManager.isActive();
    }

    public static TeamsPlugin instance() {
        return JavaPlugin.getPlugin(TeamsPlugin.class);
    }

    public TeamManager getTeamManager() { return this.teamManager; }
    public BaseManager getBaseManager() { return this.baseManager; }
    public AirDropManager getAirDropManager() { return this.airDropManager; }
    public HuntManager getHuntManager() { return this.huntManager; }
    public RelicManager getRelicManager() { return this.relicManager; }
    public CtfManager getCtfManager() { return this.ctfManager; }
    public DoomManager getDoomManager() { return this.doomManager; }
    public BattleRoyaleManager getBattleRoyaleManager() { return this.battleRoyaleManager; }
    public ConvoyManager getConvoyManager() { return this.convoyManager; }
    public MeteorShowerManager getMeteorShowerManager() { return this.meteorShowerManager; }
    public SabotageManager getSabotageManager() { return this.sabotageManager; }
    public BloodMoonManager getBloodMoonManager() { return this.bloodMoonManager; }
    public HorseRaceManager getHorseRaceManager() { return this.horseRaceManager; }
    public BoatRaceManager getBoatRaceManager() { return this.boatRaceManager; }
    public BankHeistManager getBankHeistManager() { return this.bankHeistManager; }
    public SpiderNestManager getSpiderNestManager() { return this.spiderNestManager; }
    public SkyHuntManager getSkyHuntManager() { return this.skyHuntManager; }
    public DimensionLockManager getDimensionLockManager() { return this.dimensionLockManager; }
    public BifrostManager getBifrostManager() { return this.bifrostManager; }

    private TeamVoicechatIntegration voicechatIntegration;

    public TeamVoicechatIntegration getVoicechatIntegration() {
        return this.voicechatIntegration;
    }

    @Override
    public void onDisable() {
        if (this.voicechatIntegration != null) {
            this.voicechatIntegration.stopAllJukeboxMusic();
        }
        if (this.autoEventScheduler != null) {
            this.autoEventScheduler.shutdown();
        }
        if (this.combatListener != null) {
            this.combatListener.shutdown();
        }
        if (this.ctfManager != null) {
            this.ctfManager.shutdown();
        }
        if (this.doomWatcherManager != null) {
            this.doomWatcherManager.shutdown();
        }
        if (this.silentEventManager != null) {
            this.silentEventManager.shutdown();
        }
        if (this.incursionManager != null) {
            this.incursionManager.shutdown();
        }
        if (this.endCollisionManager != null) {
            this.endCollisionManager.shutdown();
        }
        if (this.endStormManager != null) {
            this.endStormManager.shutdown();
        }
        if (this.netherStormManager != null) {
            this.netherStormManager.shutdown();
        }
        if (this.battleRoyaleManager != null) {
            this.battleRoyaleManager.shutdown();
        }
        if (this.convoyManager != null) {
            this.convoyManager.shutdown();
        }
        if (this.meteorShowerManager != null) {
            this.meteorShowerManager.shutdown();
        }
        if (this.sabotageManager != null) {
            this.sabotageManager.shutdown();
        }
        if (this.bloodMoonManager != null) {
            this.bloodMoonManager.shutdown();
        }
        if (this.horseRaceManager != null) {
            this.horseRaceManager.shutdown();
        }
        if (this.boatRaceManager != null) {
            this.boatRaceManager.shutdown();
        }
        if (this.bankHeistManager != null) {
            this.bankHeistManager.shutdown();
        }
        if (this.spiderNestManager != null) {
            this.spiderNestManager.shutdown();
        }
        if (this.skyHuntManager != null) {
            this.skyHuntManager.shutdown();
        }
        if (this.doomManager != null) {
            this.doomManager.shutdown();
        }
        if (this.kothManager != null) {
            this.kothManager.shutdown();
        }
        if (this.compassManager != null) {
            this.compassManager.removeAllEventCompassesFromOnlinePlayers();
        }
        if (this.relicManager != null) {
            this.relicManager.shutdown();
        }
        if (this.questManager != null) {
            this.questManager.shutdown();
        }
        if (this.huntManager != null) {
            this.huntManager.shutdown();
        }
        if (this.airDropManager != null) {
            this.airDropManager.shutdown();
        }
        if (this.trackerHornManager != null) {
            this.trackerHornManager.unregisterRecipe();
        }
        if (this.cobbleGenManager != null) {
            this.cobbleGenManager.shutdown();
        }
        if (this.bifrostManager != null) {
            this.bifrostManager.shutdown();
        }
        if (this.wallBoardManager != null) {
            this.wallBoardManager.shutdown();
        }
        if (this.teamManager != null) {
            this.teamManager.saveTeams();
        }
        if (this.kitManager != null) {
            this.kitManager.saveData();
        }
        if (this.auraManager != null) {
            this.auraManager.shutdown();
        }
        if (this.zoneManager != null) {
            this.zoneManager.saveZones();
        }
        if (this.baseManager != null) {
            this.baseManager.shutdown();
        }
        if (this.pvpManager != null) {
            this.pvpManager.saveState();
        }
        getLogger().info("TeamsPlugin desativado e dados salvos.");
    }
}
