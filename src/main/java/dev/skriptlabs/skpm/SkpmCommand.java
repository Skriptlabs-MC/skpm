package dev.skriptlabs.skpm;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;

public class SkpmCommand implements CommandExecutor, TabCompleter {

    private final SkpmPlugin plugin;

    public SkpmCommand(SkpmPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (args.length == 0) {
            sender.sendMessage("§bSkriptLabs SKPM");
            sender.sendMessage("§7- Package Manager");
            sender.sendMessage("");
            sender.sendMessage("§f/skpm list §7- List packages");
            sender.sendMessage("§f/skpm repo §7- Show repository info");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "list":
                sender.sendMessage("§aListing packages...");
                // ileride buraya index.json fetch koyarsın
                return true;

            case "repo":
                sender.sendMessage("§aRepository: https://raw.githubusercontent.com/SkriptLabs-MC/skpm-skripts/main/index.json");
                return true;

            default:
                sender.sendMessage("§cUnknown subcommand.");
                return true;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return Arrays.asList("list", "repo");
        }
        return List.of();
    }
}