package com.eduardo.teams.disc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Comando /disco <nome> [jogador] para entregar discos de musica customizados.
 */
public class DiscoCommand implements CommandExecutor, TabCompleter {

    private final CustomDiscManager discManager;

    public DiscoCommand(CustomDiscManager discManager) {
        this.discManager = discManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("teams.admin") && !sender.isOp()) {
            sender.sendMessage(Component.text("Você não tem permissão para usar este comando.", NamedTextColor.RED));
            return true;
        }

        if (args.length < 1) {
            sender.sendMessage(Component.text("Uso: /disco <nome> [jogador]", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("Discos disponíveis: " + String.join(", ", discManager.getRegisteredIds()), NamedTextColor.GRAY));
            return true;
        }

        String discId = args[0].toLowerCase(Locale.ROOT);
        CustomDiscManager.CustomDiscInfo info = discManager.getDiscInfo(discId);
        if (info == null) {
            sender.sendMessage(Component.text("Disco '" + discId + "' não encontrado. Disponíveis: "
                    + String.join(", ", discManager.getRegisteredIds()), NamedTextColor.RED));
            return true;
        }

        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(Component.text("Jogador '" + args[1] + "' não encontrado.", NamedTextColor.RED));
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage(Component.text("Especifique um jogador: /disco " + discId + " <jogador>", NamedTextColor.RED));
            return true;
        }

        ItemStack discItem = discManager.createDiscItem(discId);
        if (discItem == null) {
            sender.sendMessage(Component.text("Erro ao criar o item do disco.", NamedTextColor.RED));
            return true;
        }

        var leftover = target.getInventory().addItem(discItem);
        if (!leftover.isEmpty()) {
            leftover.values().forEach(item -> target.getWorld().dropItemNaturally(target.getLocation(), item));
        }

        target.sendMessage(Component.text("♫ Você recebeu o disco de música: " + info.displayName() + "!", NamedTextColor.LIGHT_PURPLE));
        if (!target.equals(sender)) {
            sender.sendMessage(Component.text("♫ Disco '" + info.displayName() + "' entregue para " + target.getName() + ".", NamedTextColor.GREEN));
        }
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String id : discManager.getRegisteredIds()) {
                if (id.startsWith(prefix)) {
                    completions.add(id);
                }
            }
        } else if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    completions.add(p.getName());
                }
            }
        }
        return completions;
    }
}
