package dev.skriptlabs.skpm;

import dev.skriptlabs.skpm.PackageManager.Download;
import dev.skriptlabs.skpm.PackageManager.IndexEntry;
import dev.skriptlabs.skpm.PackageManager.PackageInfo;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.StringUtil;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.logging.Level;

public class SkpmCommand implements CommandExecutor, TabCompleter {

    /** Folder inside Skript's scripts folder that SKPM owns, so it never touches the server's own scripts. */
    static final String SCRIPT_FOLDER = "skpm";

    private interface Result<T> {
        void accept(T value) throws IOException;
    }

    private final SkpmPlugin plugin;
    private final PackageManager packages;
    private final String repoUrl;

    // Last fetched package names, for tab completion.
    private volatile Set<String> knownPackages = Set.of();
    // Only used on the main thread. Keeps installs, updates and removals from overlapping.
    private boolean busy;

    SkpmCommand(SkpmPlugin plugin, PackageManager packages, String repoUrl) {
        this.plugin = plugin;
        this.packages = packages;
        this.repoUrl = repoUrl;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (args.length == 0) {
            sender.sendMessage("§bSkriptLabs SKPM");
            sender.sendMessage("§7- Package Manager");
            sender.sendMessage("");
            sender.sendMessage("§f/skpm list §7- List packages");
            sender.sendMessage("§f/skpm search <text> §7- Search packages");
            sender.sendMessage("§f/skpm install <package> §7- Install a package");
            sender.sendMessage("§f/skpm update §7- Update installed packages");
            sender.sendMessage("§f/skpm remove <package> §7- Remove a package");
            sender.sendMessage("§f/skpm repo §7- Show repository info");
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list":
                list(sender, "");
                return true;

            case "search":
                if (args.length < 2) {
                    sender.sendMessage("§cUsage: /skpm search <text>");
                } else {
                    list(sender, String.join(" ", List.of(args).subList(1, args.length)));
                }
                return true;

            case "install":
                if (args.length != 2) {
                    sender.sendMessage("§cUsage: /skpm install <package>");
                } else if (packages.isInstalled(args[1])) {
                    sender.sendMessage("§e" + args[1] + " is already installed. Use /skpm update to update it.");
                } else if (start(sender)) {
                    install(sender, args[1]);
                }
                return true;

            case "update":
                if (start(sender)) {
                    update(sender);
                }
                return true;

            case "remove":
                if (args.length != 2) {
                    sender.sendMessage("§cUsage: /skpm remove <package>");
                } else if (start(sender)) {
                    remove(sender, args[1]);
                }
                return true;

            case "repo":
                sender.sendMessage("§aRepository: " + repoUrl);
                return true;

            default:
                sender.sendMessage("§cUnknown subcommand.");
                return true;
        }
    }

    // shortcut: prints every match at once, add pages when the repository outgrows the chat window
    private void list(CommandSender sender, String text) {
        String query = text.toLowerCase(Locale.ROOT);
        async(sender, this::fetchIndex, index -> {
            Map<String, PackageInfo> installed = packages.installed();
            int shown = 0;
            for (Map.Entry<String, IndexEntry> item : index.entrySet()) {
                IndexEntry entry = item.getValue();
                String searchable = item.getKey() + " " + entry.name + " " + entry.summary + " " + entry.tags;
                if (!searchable.toLowerCase(Locale.ROOT).contains(query)) {
                    continue;
                }
                PackageInfo local = installed.get(item.getKey());
                sender.sendMessage("§f" + item.getKey() + " §7" + entry.version + " - " + entry.summary
                        + (local == null ? "" : " §a[installed " + local.version + "]"));
                shown++;
            }
            sender.sendMessage(shown == 0 ? "§eNo packages found." : "§a" + shown + " package(s).");
        }, () -> { });
    }

    private void install(CommandSender sender, String name) {
        sender.sendMessage("§7Downloading " + name + "...");
        async(sender, () -> packages.download(name, fetchIndex()), downloads -> apply(sender, name, downloads),
                () -> busy = false);
    }

    private void update(CommandSender sender) {
        sender.sendMessage("§7Checking for updates...");
        async(sender, () -> {
            Map<String, IndexEntry> index = fetchIndex();
            Map<String, Collection<Download>> updates = new LinkedHashMap<>();
            for (Map.Entry<String, PackageInfo> local : packages.installed().entrySet()) {
                IndexEntry remote = index.get(local.getKey());
                if (remote != null && PackageManager.compareVersions(remote.version, local.getValue().version) > 0) {
                    updates.put(local.getKey(), packages.download(local.getKey(), index));
                }
            }
            return updates;
        }, updates -> {
            if (updates.isEmpty()) {
                sender.sendMessage("§aEverything is up to date.");
            }
            for (Map.Entry<String, Collection<Download>> entry : updates.entrySet()) {
                apply(sender, entry.getKey(), entry.getValue());
            }
        }, () -> busy = false);
    }

    /** Writes and loads a package with its dependencies, or nothing at all if a requirement is missing. */
    private void apply(CommandSender sender, String name, Collection<Download> downloads) throws IOException {
        List<String> missing = new ArrayList<>();
        for (Download download : downloads) {
            missing.addAll(missingRequirements(download));
        }
        if (!missing.isEmpty()) {
            sender.sendMessage("§cCannot install " + name + ":");
            missing.forEach(line -> sender.sendMessage("§c- " + line));
            return;
        }
        for (Download download : downloads) {
            Path backup = packages.install(download);
            if (!packages.isDisabled(download.name())) {
                skript("reload", download.name());
            }
            sender.sendMessage("§aInstalled " + download.name() + " " + download.info().version + ".");
            reportBackup(sender, backup);
        }
        sender.sendMessage("§7Skript reports script errors in the console.");
    }

    private void remove(CommandSender sender, String name) {
        try {
            if (!packages.isInstalled(name)) {
                sender.sendMessage("§c" + name + " is not installed.");
                return;
            }
            List<String> dependents = packages.dependents(name);
            if (!dependents.isEmpty()) {
                sender.sendMessage("§cCannot remove " + name + ", needed by: " + String.join(", ", dependents));
                return;
            }
            if (!packages.isDisabled(name)) {
                // Unloads the script. Skript cannot unload a file that is already gone.
                skript("disable", name);
            }
            Path backup = packages.remove(name);
            sender.sendMessage("§aRemoved " + name + ".");
            reportBackup(sender, backup);
        } catch (IOException e) {
            fail(sender, e);
        } finally {
            busy = false;
        }
    }

    private List<String> missingRequirements(Download download) {
        PackageInfo info = download.info();
        List<String> missing = new ArrayList<>();
        String server = Bukkit.getBukkitVersion();
        if (info.minServer != null && !PackageManager.satisfies(server, info.minServer)) {
            missing.add(download.name() + " needs server " + info.minServer + " (found " + server + ")");
        }
        Map<String, String> plugins = new LinkedHashMap<>(info.pluginDepends);
        if (info.skript != null) {
            plugins.put("Skript", info.skript);
        }
        plugins.forEach((pluginName, constraint) -> {
            Plugin found = Bukkit.getPluginManager().getPlugin(pluginName);
            String version = found == null || !found.isEnabled() ? null : found.getDescription().getVersion();
            if (version == null || !PackageManager.satisfies(version, constraint)) {
                missing.add(download.name() + " needs " + pluginName + " " + constraint
                        + " (" + (version == null ? "not installed" : "found " + version) + ")");
            }
        });
        return missing;
    }

    private void skript(String action, String name) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "skript " + action + " " + SCRIPT_FOLDER + "/" + name);
    }

    private void reportBackup(CommandSender sender, Path backup) {
        if (backup != null) {
            sender.sendMessage("§eThe script had local changes. Old version saved as " + backup + ".");
        }
    }

    private Map<String, IndexEntry> fetchIndex() throws IOException, InterruptedException {
        Map<String, IndexEntry> index = packages.fetchIndex();
        knownPackages = index.keySet();
        return index;
    }

    private boolean start(CommandSender sender) {
        if (busy) {
            sender.sendMessage("§eAnother package operation is still running.");
            return false;
        }
        busy = true;
        return true;
    }

    /** Runs {@code work} off the main thread, then {@code result} and {@code cleanup} on it. */
    private <T> void async(CommandSender sender, Callable<T> work, Result<T> result, Runnable cleanup) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            T value = null;
            Exception error = null;
            try {
                value = work.call();
            } catch (Exception e) {
                error = e;
            }
            T finalValue = value;
            Exception finalError = error;
            if (!plugin.isEnabled()) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    if (finalError != null) {
                        fail(sender, finalError);
                    } else {
                        result.accept(finalValue);
                    }
                } catch (IOException e) {
                    fail(sender, e);
                } finally {
                    cleanup.run();
                }
            });
        });
    }

    private void fail(CommandSender sender, Exception error) {
        // Some network exceptions, such as ConnectException, carry no message.
        sender.sendMessage("§cFailed: " + (error.getMessage() == null ? error.toString() : error.getMessage()));
        if (!(error instanceof IOException)) {
            plugin.getLogger().log(Level.WARNING, "Package operation failed", error);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return complete(args[0], List.of("list", "search", "install", "update", "remove", "repo"));
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("install")) {
            return complete(args[1], knownPackages);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
            try {
                return complete(args[1], packages.installed().keySet());
            } catch (IOException e) {
                return List.of();
            }
        }
        return List.of();
    }

    private static List<String> complete(String typed, Collection<String> options) {
        return StringUtil.copyPartialMatches(typed, options, new ArrayList<>());
    }
}
