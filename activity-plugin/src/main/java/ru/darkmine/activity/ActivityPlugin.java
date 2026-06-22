package ru.darkmine.activity;

import org.bukkit.Material;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import ru.darkmine.shared.HttpClient;
import ru.darkmine.shared.Json;

import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public final class ActivityPlugin extends JavaPlugin implements Listener {
    private Connection db;
    private HttpClient http;
    private String joinUrl, flushUrl;

    @Override public void onEnable() {
        saveDefaultConfig();
        joinUrl = getConfig().getString("endpoints.join");
        flushUrl = getConfig().getString("endpoints.flush");
        http = new HttpClient(Duration.ofMillis(getConfig().getLong("http.timeout-ms", 5000)), getConfig().getString("http.secret", ""));
        try { openDb(); } catch (SQLException e) { throw new IllegalStateException("Cannot open SQLite database", e); }
        getServer().getPluginManager().registerEvents(this, this);
        long interval = Math.max(20L, getConfig().getLong("flush-interval-seconds", 60) * 20L);
        getServer().getScheduler().runTaskTimerAsynchronously(this, this::flush, interval, interval);
    }

    @Override public void onDisable() { flush(); try { if (db != null) db.close(); } catch (SQLException ignored) {} }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        String body = Json.object(Map.of("uuid", p.getUniqueId().toString(), "name", p.getName(), "joinedAt", Instant.now().toString(), "skinUrl", skinUrl(p)));
        getServer().getScheduler().runTaskAsynchronously(this, () -> post(joinUrl, body));
    }

    @EventHandler(ignoreCancelled = true) public void onBlockBreak(BlockBreakEvent event) {
        Material type = event.getBlock().getType();
        if (!type.name().endsWith("_ORE") && type != Material.ANCIENT_DEBRIS) return;
        add(event.getPlayer(), "ore", type.name().toLowerCase(Locale.ROOT), 1);
    }

    @EventHandler public void onAdvancement(PlayerAdvancementDoneEvent event) {
        Advancement advancement = event.getAdvancement();
        if (advancement.getKey().getKey().startsWith("recipes/")) return;
        add(event.getPlayer(), "advancement", advancement.getKey().toString(), 1);
    }

    private synchronized void openDb() throws SQLException {
        getDataFolder().mkdirs();
        db = DriverManager.getConnection("jdbc:sqlite:" + new java.io.File(getDataFolder(), "activity.sqlite"));
        try (Statement s = db.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS activity (uuid TEXT NOT NULL, name TEXT NOT NULL, type TEXT NOT NULL, item TEXT NOT NULL, amount INTEGER NOT NULL, PRIMARY KEY(uuid,type,item))");
        }
    }

    private synchronized void add(Player player, String type, String item, int amount) {
        try (PreparedStatement ps = db.prepareStatement("INSERT INTO activity(uuid,name,type,item,amount) VALUES(?,?,?,?,?) ON CONFLICT(uuid,type,item) DO UPDATE SET name=excluded.name, amount=amount+excluded.amount")) {
            ps.setString(1, player.getUniqueId().toString()); ps.setString(2, player.getName()); ps.setString(3, type); ps.setString(4, item); ps.setInt(5, amount); ps.executeUpdate();
        } catch (SQLException e) { getLogger().warning("Cannot save activity: " + e.getMessage()); }
    }

    private synchronized List<Row> rows() throws SQLException {
        List<Row> rows = new ArrayList<>();
        try (Statement s = db.createStatement(); ResultSet rs = s.executeQuery("SELECT uuid,name,type,item,amount FROM activity")) {
            while (rs.next()) rows.add(new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5)));
        }
        return rows;
    }

    private void flush() {
        try {
            List<Row> rows = rows();
            if (rows.isEmpty()) return;
            String payload = "{\"sentAt\":" + Json.quote(Instant.now().toString()) + ",\"events\":[" + rows.stream().map(Row::json).collect(Collectors.joining(",")) + "]}";
            post(flushUrl, payload);
            synchronized (this) { try (Statement s = db.createStatement()) { s.executeUpdate("DELETE FROM activity"); } }
        } catch (Exception e) { getLogger().warning("Activity flush failed, data kept locally: " + e.getMessage()); }
    }

    private void post(String url, String body) { try { http.postJson(url, body); } catch (Exception e) { getLogger().warning("POST failed: " + e.getMessage()); } }
    private String skinUrl(Player p) { return "https://crafatar.com/renders/body/" + p.getUniqueId() + "?overlay"; }
    private record Row(String uuid, String name, String type, String item, int amount) { String json() { return Json.object(Map.of("uuid", uuid, "name", name, "type", type, "item", item, "amount", amount)); } }
}
