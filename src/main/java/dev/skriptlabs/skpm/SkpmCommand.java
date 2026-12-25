package dev.skriptlabs.skpm;

import dev.skriptlabs.skpm.PackageManager.Download;
import dev.skriptlabs.skpm.PackageManager.IndexEntry;
import dev.skriptlabs.skpm.PackageManager.PackageInfo;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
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

    /** From this scan risk on, the repository requires a human review, so the server owner should know. */
    private static final int REVIEW_RISK = 50;

    private interface Result<T> {
        void accept(T value) throws IOException;
    }

    private final SkpmPlugin plugin;
    private final PackageManager packages;
    private final String repoUrl;
    /** Null when no website is configured. */
    private final Website website;

    // Last fetched package names, for tab completion.
    private volatile Set<String> knownPackages = Set.of();
    // Only used on the main thread. Keeps installs, updates and removals from overlapping.
    private boolean busy;

    SkpmCommand(SkpmPlugin plugin, PackageManager packages, String repoUrl, Website website) {
        this.plugin = plugin;
        this.packages = packages;
        this.repoUrl = repoUrl;
        this.website = website;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (args.length == 0) {
            sender.sendMessage("§bSkriptLabs SKPM");
            sender.sendMessage("§7- Package Manager");
            sender.sendMessage("");
            sender.sendMessage("§f/skpm list §7- List packages");
            sender.sendMessage("§f/skpm search <text> §7- Search packages");
            sender.sendMessage("§f/skpm info <package> §7- Show package details");
            sender.sendMessage("§f/skpm recommend §7- Suggest packages that fit the installed ones");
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

            case "info":
                if (args.length != 2) {
                    sender.sendMessage("§cUsage: /skpm info <package>");
                } else {
                    info(sender, args[1]);
                }
                return true;

            case "recommend":
                recommend(sender);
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
        async(sender, () -> fetchIndex(sender), index -> {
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

    private void info(CommandSender sender, String name) {
        async(sender, () -> {
            Map<String, IndexEntry> index = fetchIndex(sender);
            List<String> lines = new ArrayList<>();
            PackageInfo info = packages.fetchInfo(name, index);
            lines.add("§b" + name + " §f" + info.version + (info.author == null ? "" : " §7by " + info.author));
            lines.add("§7" + (info.description == null ? index.get(name).summary : info.description));
            if (!info.depends.isEmpty()) {
                lines.add("§7Depends on: §f" + String.join(", ", info.depends));
            }
            if (!info.pluginDepends.isEmpty()) {
                lines.add("§7Needs plugins: §f" + info.pluginDepends);
            }
            if (info.license != null) {
                lines.add("§7License: §f" + info.license);
            }
            lines.add("§7Scan: §f" + (info.security.status == null ? "not scanned"
                    : info.security.status + ", risk " + info.security.risk + "/100"));
            if (website != null) {
                try {
                    Website.Stats stats = website.stats(name);
                    lines.add("§7Downloads: §f" + stats.downloads + " §7Servers: §f" + stats.servers + " §7Rating: §f"
                            + (stats.rating == null ? "none yet"
                            : String.format(Locale.ROOT, "%.1f/5 (%d)", stats.rating, stats.reviews)));
                } catch (IOException e) {
                    lines.add("§7Statistics are not available right now.");
                }
                lines.add("§7" + website.packagePage(name));
            }
            return lines;
        }, lines -> lines.forEach(sender::sendMessage), () -> { });
    }

    private void recommend(CommandSender sender) {
        async(sender, () -> fetchIndex(sender), index -> {
            Set<String> installed = packages.installed().keySet();
            if (installed.isEmpty()) {
                sender.sendMessage("§eInstall a package first. Recommendations are based on what you use.");
                return;
            }
            List<String> names = PackageManager.recommend(index, installed);
            if (names.isEmpty()) {
                sender.sendMessage("§eNothing to recommend.");
            }
            for (String name : names) {
                sender.sendMessage("§f" + name + " §7- " + index.get(name).summary);
            }
        }, () -> { });
    }

    private void install(CommandSender sender, String name) {
        sender.sendMessage("§7Downloading " + name + "...");
        async(sender, () -> packages.download(name, fetchIndex(sender)), downloads -> apply(sender, name, downloads),
                () -> busy = false);
    }

    private void update(CommandSender sender) {
        sender.sendMessage("§7Checking for updates...");
        async(sender, () -> {
            Map<String, IndexEntry> index = fetchIndex(sender);
            Map<String, Collection<Download>> updates = new LinkedHashMap<>();
            for (String name : packages.outdated(index).keySet()) {
                try {
                    updates.put(name, packages.download(name, index));
                } catch (IOException e) {
                    // One broken package must not hold back the others.
                    tell(sender, "§cCannot update " + name + ": " + e.getMessage());
                    updates.put(name, List.of());
                }
            }
            return updates;
        }, updates -> {
            if (updates.isEmpty()) {
                sender.sendMessage("§aEverything is up to date.");
            }
            for (Map.Entry<String, Collection<Download>> entry : updates.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    try {
                        apply(sender, entry.getKey(), entry.getValue());
                    } catch (IOException e) {
                        fail(sender, e);
                    }
                }
            }
        }, () -> busy = false);
    }

    /** Writes and loads a package with its dependencies, or nothing at all if it cannot run here. */
    private void apply(CommandSender sender, String name, Collection<Download> downloads) throws IOException {
        List<String> missing = new ArrayList<>();
        for (Download download : downloads) {
            missing.addAll(missingRequirements(download));
        }
        missing.addAll(packages.conflicts(downloads));
        if (!missing.isEmpty()) {
            sender.sendMessage("§cCannot install " + name + ":");
            missing.forEach(line -> sender.sendMessage("§c- " + line));
            return;
        }
        for (Download download : downloads) {
            warnAboutCommands(sender, download);
            int risk = download.info().security.risk;
            if (risk >= REVIEW_RISK) {
                sender.sendMessage("§e" + download.name() + " has a scan risk of " + risk
                        + "/100. Read the script before you rely on it.");
            }
            List<Path> backups = packages.install(download);
            if (!packages.isDisabled(download.name())) {
                skript("reload", download.name());
            }
            sender.sendMessage("§aInstalled " + download.name() + " " + download.info().version + ".");
            reportBackups(sender, backups);
        }
        sender.sendMessage("§7Skript reports script errors in the console.");
    }

    private void remove(CommandSender sender, String name) {
        try {
            // Not isInstalled(), which also finds "Shop" for "shop" on a disk that ignores case.
            if (!packages.installed().containsKey(name)) {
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
            List<Path> backups = packages.remove(name);
            sender.sendMessage("§aRemoved " + name + ".");
            reportBackups(sender, backups);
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

    /** Skript replaces another plugin's command without a word, and refuses one that a local script already has. */
    private void warnAboutCommands(CommandSender sender, Download download) {
        if (packages.isInstalled(download.name())) {
            return;
        }
        for (String name : PackageManager.commands(download.script())) {
            PluginCommand existing = Bukkit.getPluginCommand(name);
            if (existing != null) {
                sender.sendMessage("§e/" + name + " already exists (from " + existing.getPlugin().getName()
                        + "). It may now work differently.");
            }
        }
    }

    private void skript(String action, String name) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "skript " + action + " " + SCRIPT_FOLDER + "/" + name);
    }

    private void reportBackups(CommandSender sender, List<Path> backups) {
        for (Path backup : backups) {
            sender.sendMessage("§eThe script had local changes. Old version saved as " + backup + ".");
        }
    }

    /** Call off the main thread. */
    private Map<String, IndexEntry> fetchIndex(CommandSender sender) throws IOException, InterruptedException {
        PackageManager.Index index = packages.fetchIndex();
        knownPackages = index.entries().keySet();
        if (index.cached()) {
            tell(sender, "§eThe repository cannot be reached. Using the copy from the last connection.");
        }
        return index.entries();
    }

    /** Sends a message from any thread. */
    private void tell(CommandSender sender, String message) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, () -> sender.sendMessage(message));
        }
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
            Throwable error = null;
            try {
                value = work.call();
            } catch (Throwable e) { // Even an OutOfMemoryError must reach cleanup.
                error = e;
            }
            T finalValue = value;
            Throwable finalError = error;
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
                } catch (Exception e) {
                    fail(sender, e);
                } finally {
                    cleanup.run();
                }
            });
        });
    }

    private void fail(CommandSender sender, Throwable error) {
        // Some network exceptions, such as ConnectException, carry no message.
        sender.sendMessage("§cFailed: " + (error.getMessage() == null ? error.toString() : error.getMessage()));
        if (!(error instanceof IOException)) {
            plugin.getLogger().log(Level.WARNING, "Package operation failed", error);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return complete(args[0], List.of("list", "search", "info", "recommend", "install", "update", "remove", "repo"));
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("install") || args[0].equalsIgnoreCase("info"))) {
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
