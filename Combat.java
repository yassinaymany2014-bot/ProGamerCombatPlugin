package com.progamermc.combat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Combat tag: PvP starts a timer, action bar shows it, logging out during combat kills the player. */
public final class Combat implements Listener, TabExecutor {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final List<String> DEFAULT_BLOCKED =
            List.of("spawn", "home", "homes", "warp", "tpa", "tpahere", "tpaccept", "back", "hub", "lobby", "rtp", "tp", "mvtp");

    private final CombatPlugin pl;
    private final Map<UUID, Long> until = new ConcurrentHashMap<>();

    Combat(CombatPlugin pl) { this.pl = pl; }

    void start() { Bukkit.getScheduler().runTaskTimer(pl, this::tick, 2L, 2L); }

    private FileConfiguration cfg() { return pl.getConfig(); }
    private boolean on() { return cfg().getBoolean("enabled", true); }
    private long duration() { return Math.max(1, cfg().getInt("duration", 15)) * 1000L; }

    private Component msg(String key, String def, TagResolver r) {
        return MM.deserialize(cfg().getString("messages." + key, def), r);
    }

    private boolean inCombat(Player p) {
        Long u = until.get(p.getUniqueId());
        return u != null && u > System.currentTimeMillis();
    }

    private void tag(Player p) {
        if (p.hasPermission("combat.bypass")) return;
        GameMode g = p.getGameMode();
        if (g == GameMode.CREATIVE || g == GameMode.SPECTATOR) return;
        long now = System.currentTimeMillis();
        Long old = until.put(p.getUniqueId(), now + duration());
        if (old == null || old <= now) {
            p.sendMessage(msg("tagged", "<red>You are in combat! <gray>Don't log out.", TagResolver.empty()));
            if (cfg().getBoolean("disable-elytra", true) && p.isGliding()) p.setGliding(false);
        }
    }

    private Component bar(long left, long total) {
        int len = Math.max(5, cfg().getInt("bar-length", 40));
        int red = (int) Math.ceil(len * (double) left / total);
        red = Math.min(len, Math.max(0, red));
        String ch = cfg().getString("bar-char", "|");
        String remC = cfg().getString("bar-remaining-color", "red");
        String elC = cfg().getString("bar-elapsed-color", "green");
        Component bar = MM.deserialize("<" + remC + ">" + ch.repeat(red) + "<" + elC + ">" + ch.repeat(len - red));
        String fmt = cfg().getString("actionbar", "<bar> <dark_gray>- <red><time>s");
        String time = String.format(Locale.US, "%.1f", left / 1000.0);
        return MM.deserialize(fmt, TagResolver.resolver(Placeholder.component("bar", bar), Placeholder.unparsed("time", time)));
    }

    private void tick() {
        if (until.isEmpty()) return;
        long now = System.currentTimeMillis(), total = duration();
        for (Map.Entry<UUID, Long> e : until.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            long left = e.getValue() - now;
            if (p == null) {
                if (left <= 0) until.remove(e.getKey());
                continue;
            }
            if (left <= 0) {
                until.remove(e.getKey());
                p.sendActionBar(Component.empty());
                p.sendMessage(msg("ended", "<green>You are no longer in combat.", TagResolver.empty()));
                continue;
            }
            p.sendActionBar(bar(left, total));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!on() || !(e.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player direct) attacker = direct;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player shooter) attacker = shooter;
        if (attacker == null || attacker.equals(victim)) return;
        tag(victim);
        tag(attacker);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Long u = until.remove(p.getUniqueId());
        if (u == null || u <= System.currentTimeMillis() || !on()) return;
        if (e.getReason() == PlayerQuitEvent.QuitReason.KICKED) return;
        if (!cfg().getBoolean("kill-on-logout", true)) return;
        p.setHealth(0.0);
        Bukkit.broadcast(msg("logout", "<red><player> <gray>logged out during combat and was killed!",
                Placeholder.unparsed("player", p.getName())));
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        until.remove(e.getEntity().getUniqueId());
        e.getEntity().sendActionBar(Component.empty());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!on() || !inCombat(e.getPlayer())) return;
        String first = e.getMessage().substring(1).split(" ")[0].toLowerCase();
        int ix = first.indexOf(':');
        if (ix >= 0) first = first.substring(ix + 1);
        List<String> list = cfg().getStringList("blocked-commands");
        if (list.isEmpty()) list = DEFAULT_BLOCKED;
        if (list.contains(first)) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(msg("blocked", "<red>You can't use this command while in combat!", TagResolver.empty()));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.getEntity() instanceof Player p && e.isGliding() && inCombat(p)
                && cfg().getBoolean("disable-elytra", true)) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length >= 1 && a[0].equalsIgnoreCase("untag")) {
            if (!s.hasPermission("combat.admin")) { s.sendMessage(MM.deserialize("<red>No permission.")); return true; }
            Player t = a.length >= 2 ? Bukkit.getPlayerExact(a[1]) : null;
            if (t == null) { s.sendMessage(MM.deserialize("<red>Usage: /combat untag [player] (player must be online)")); return true; }
            until.remove(t.getUniqueId());
            t.sendActionBar(Component.empty());
            s.sendMessage(MM.deserialize("<green>Removed combat tag from <white><name>",
                    Placeholder.unparsed("name", t.getName())));
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("reload")) {
            if (!s.hasPermission("combat.admin")) { s.sendMessage(MM.deserialize("<red>No permission.")); return true; }
            pl.reloadConfig();
            s.sendMessage(MM.deserialize("<green>Combat config reloaded."));
            return true;
        }
        if (s instanceof Player p) {
            Long u = until.get(p.getUniqueId());
            long left = u == null ? 0 : u - System.currentTimeMillis();
            if (left > 0) {
                p.sendMessage(MM.deserialize("<red>You are in combat: <white><t>s",
                        Placeholder.unparsed("t", String.format(Locale.US, "%.1f", left / 1000.0))));
            } else {
                p.sendMessage(MM.deserialize("<green>You are not in combat."));
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> out = new ArrayList<>();
        if (!s.hasPermission("combat.admin")) return out;
        if (a.length == 1) { out.add("untag"); out.add("reload"); }
        if (a.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }
}
