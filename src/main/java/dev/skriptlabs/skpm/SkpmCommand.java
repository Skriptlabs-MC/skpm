package dev.skriptlabs.skpm;

import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.List;

public class SkpmCommand implements CommandExecutor, TabCompleter {

    private final SkpmPlugin plugin;

    public SkpmCommand(SkpmPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (args.length == 0) {
            sender.sendMessage("§bSkriptLabs SKPM §7- Package Manager");
            sender.sendMessage("§7/skpm list §8- List packages");
            sender.sendMessage("§7/skpm repo §8- Show repository info");
            return true;
        }

        if (args[0].equalsIgnoreCase("repo")) {
            sender.sendMessage("§bSkriptLabs Official Repository");
            sender.sendMessage("§7URL: §f" + plugin.getConfig().getString("repo-url"));
            sender.sendMessage("§7Status: §aOnline (probably)");
            return true;
        }

        sender.sendMessage("§cUnknown subcommand.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("list", "repo");
        }
        return Collections.emptyList();
    }
}