package com.progamermc.combat;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class CombatPlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        saveDefaultConfig();
        Combat combat = new Combat(this);
        getServer().getPluginManager().registerEvents(combat, this);
        combat.start();
        PluginCommand cmd = getCommand("combat");
        if (cmd != null) { cmd.setExecutor(combat); cmd.setTabCompleter(combat); }
    }
}
