package dev.skriptlabs.skpm;

import org.bukkit.plugin.java.JavaPlugin;

public class SkpmPlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        saveDefaultConfig();

        SkpmCommand cmd = new SkpmCommand(this);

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