package dev.skriptlabs.skpm;

import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.time.Duration;

public class SkpmPlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        saveDefaultConfig();

        String repoUrl = getConfig().getString("repo-url", "").replaceAll("/+$", "");
        Path scripts = getServer().getPluginManager().getPlugin("Skript").getDataFolder().toPath()
                .resolve("scripts").resolve(SkpmCommand.SCRIPT_FOLDER);
        PackageManager packages = new PackageManager(scripts, getDataFolder().toPath().resolve("packages"),
                repoUrl, Duration.ofMillis(Math.max(1, getConfig().getInt("timeout"))));
        SkpmCommand cmd = new SkpmCommand(this, packages, repoUrl);

        if (getCommand("skpm") != null) {
            getCommand("skpm").setExecutor(cmd);
            getCommand("skpm").setTabCompleter(cmd);
        }

        getLogger().info("SKPM enabled.");
    }

    @Override
    public void onDisable() {
        getLogger().info("SKPM disabled.");
    }
}
