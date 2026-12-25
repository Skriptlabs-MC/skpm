package dev.skriptlabs.skpm;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

public class SkpmPlugin extends JavaPlugin implements Listener {

    private static final long TICKS_PER_HOUR = 20L * 60 * 60;

    private PackageManager packages;
    // Index entries seen by the last update check. Compared with the installed packages when a message is due.
    private volatile Map<String, PackageManager.IndexEntry> lastIndex = Map.of();

    @Override
    public void onEnable() {
        saveDefaultConfig();

        PublicKey publicKey = null;
        String keyText = getConfig().getString("public-key", "");
        if (!keyText.isBlank()) {
            try {
                publicKey = PackageManager.parsePublicKey(keyText);
            } catch (GeneralSecurityException e) {
                // Going on without the check would be worse than not running.
                getLogger().severe("public-key in config.yml is invalid (" + e.getMessage() + "). SKPM stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }

        String repoUrl = url("repo-url");
        String siteUrl = url("site-url");
        for (String url : siteUrl.isEmpty() ? List.of(repoUrl) : List.of(repoUrl, siteUrl)) {
            if (!url.matches("https?://[^\\s/]\\S*")) {
                getLogger().severe("config.yml has an invalid URL: '" + url + "'. SKPM stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        Duration timeout = Duration.ofMillis(Math.max(1, getConfig().getInt("timeout")));
        Path scripts = getServer().getPluginManager().getPlugin("Skript").getDataFolder().toPath()
                .resolve("scripts").resolve(SkpmCommand.SCRIPT_FOLDER);
        packages = new PackageManager(scripts, getDataFolder().toPath(), repoUrl, timeout, publicKey);
        Website website = siteUrl.isEmpty() ? null : new Website(siteUrl, timeout);
        SkpmCommand cmd = new SkpmCommand(this, packages, repoUrl, website);

        if (getCommand("skpm") != null) {
            getCommand("skpm").setExecutor(cmd);
            getCommand("skpm").setTabCompleter(cmd);
        }

        if (getConfig().getBoolean("update-check")) {
            getServer().getPluginManager().registerEvents(this, this);
            getServer().getScheduler().runTaskTimerAsynchronously(this, this::checkForUpdates, 200, 6 * TICKS_PER_HOUR);
        }
        if (getConfig().getBoolean("telemetry") && website != null) {
            getServer().getScheduler().runTaskTimerAsynchronously(this, () -> sendTelemetry(website),
                    1200, 24 * TICKS_PER_HOUR);
        }

        getLogger().info("SKPM enabled.");
    }

    @Override
    public void onDisable() {
        getLogger().info("SKPM disabled.");
    }

    private String url(String key) {
        // Without a fallback argument, getString() also finds defaults for keys that an older config.yml lacks.
        String value = getConfig().getString(key);
        return value == null ? "" : value.trim().replaceAll("/+$", "");
    }

    private void checkForUpdates() {
        try {
            if (packages.installed().isEmpty()) {
                return;
            }
            lastIndex = packages.fetchIndex().entries();
            Map<String, String> outdated = packages.outdated(lastIndex);
            if (!outdated.isEmpty()) {
                getLogger().info("Package updates available: " + outdated + ". Run /skpm update.");
            }
        } catch (IOException e) {
            getLogger().warning("Update check failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!event.getPlayer().hasPermission("skpm.admin")) {
            return;
        }
        try {
            Map<String, String> outdated = packages.outdated(lastIndex);
            if (!outdated.isEmpty()) {
                event.getPlayer().sendMessage("§b[SKPM] §eUpdates available for " + String.join(", ", outdated.keySet())
                        + ". Run §f/skpm update§e.");
            }
        } catch (IOException e) {
            getLogger().warning("Cannot read the installed packages: " + e.getMessage());
        }
    }

    private void sendTelemetry(Website website) {
        try {
            Map<String, String> versions = new TreeMap<>();
            packages.installed().forEach((name, info) -> versions.put(name, info.version));
            website.sendTelemetry(telemetryId(), getDescription().getVersion(),
                    getServer().getPluginManager().getPlugin("Skript").getDescription().getVersion(),
                    Bukkit.getBukkitVersion().split("-")[0], versions);
        } catch (IOException e) {
            getLogger().warning("Telemetry was not sent: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** A random ID, so that a server is counted once. Deleting the file gives the server a new one. */
    private String telemetryId() throws IOException {
        Path file = getDataFolder().toPath().resolve("telemetry-id");
        if (!Files.exists(file)) {
            Files.writeString(file, UUID.randomUUID().toString());
        }
        return Files.readString(file).trim();
    }
}
