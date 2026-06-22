package ru.darkmine.tab;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import ru.darkmine.shared.HttpClient;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

public final class TabPlugin extends JavaPlugin {
    private final Map<String, String> prefixes = new ConcurrentHashMap<>();
    private HttpClient http;
    private String topUrl;

    @Override public void onEnable() {
        saveDefaultConfig();
        topUrl = getConfig().getString("endpoints.top");
        http = new HttpClient(Duration.ofMillis(getConfig().getLong("http.timeout-ms", 5000)), getConfig().getString("http.secret", ""));
        long interval = Math.max(20L, getConfig().getLong("refresh-interval-seconds", 60) * 20L);
        getServer().getScheduler().runTaskTimerAsynchronously(this, this::refresh, 20L, interval);
    }

    private void refresh() {
        try {
            String json = http.get(topUrl);
            Map<String, String> next = parseTop(json);
            prefixes.clear(); prefixes.putAll(next);
            getServer().getScheduler().runTask(this, this::apply);
        } catch (Exception e) { getLogger().warning("Cannot refresh top players: " + e.getMessage()); }
    }

    private void apply() {
        for (Player p : getServer().getOnlinePlayers()) {
            String prefix = prefixes.getOrDefault(p.getName().toLowerCase(Locale.ROOT), "");
            p.setPlayerListName((prefix.isEmpty() ? "" : ChatColor.GOLD + prefix + " " + ChatColor.RESET) + p.getName());
        }
    }

    private Map<String, String> parseTop(String json) {
        Map<String, String> result = new HashMap<>();
        Matcher m = Pattern.compile("\\\"name\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").matcher(json);
        int place = 1;
        while (m.find() && place <= 3) result.put(m.group(1).toLowerCase(Locale.ROOT), "[TOP " + place++ + "]");
        return result;
    }
}
