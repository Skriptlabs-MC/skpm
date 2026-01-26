package dev.skriptlabs.skpm;

import org.bukkit.plugin.java.JavaPlugin;

public class SkpmPlugin extends JavaPlugin {

    private static SkpmPlugin instance;

    @Override
    public void onEnable() {
        instance = this;

        saveDefaultConfig();

        SkpmCommand command = new SkpmCommand(this);
        getCommand("skpm").setExecutor(command);
        getCommand("skpm").setTabCompleter(command);

        getLogger().info("[SkriptLabs/SKPM] Enabled. Repo connection pending.");
    }

    public static SkpmPlugin get() {
        return instance;
    }
}