package ru.darkmine.auth;

import org.bukkit.ChatColor;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import ru.darkmine.shared.HttpClient;
import ru.darkmine.shared.Json;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class AuthPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private final Set<UUID> signedIn = ConcurrentHashMap.newKeySet();
    private HttpClient http;
    private String signupUrl, signinUrl;

    @Override public void onEnable() {
        saveDefaultConfig();
        http = new HttpClient(Duration.ofMillis(getConfig().getLong("http.timeout-ms", 5000)), getConfig().getString("http.secret", ""));
        signupUrl = getConfig().getString("endpoints.signup"); signinUrl = getConfig().getString("endpoints.signin");
        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("signup")).setExecutor(this);
        Objects.requireNonNull(getCommand("signin")).setExecutor(this);
    }

    @Override public void onDisable() { signedIn.clear(); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { signedIn.remove(e.getPlayer().getUniqueId()); }
    @EventHandler public void onJoin(PlayerJoinEvent e) { e.getPlayer().sendMessage(ChatColor.YELLOW + "Войдите: /signin <пароль> или зарегистрируйтесь: /signup <пароль>"); }
    @EventHandler(ignoreCancelled = true) public void onMove(PlayerMoveEvent e) { if (!isAuthed(e.getPlayer()) && moved(e)) e.setTo(e.getFrom()); }
    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent e) { if (!isAuthed(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onInteract(PlayerInteractEvent e) { if (!isAuthed(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onDamage(EntityDamageByEntityEvent e) { if ((e.getEntity() instanceof Player p && !isAuthed(p)) || (e.getDamager() instanceof Player p && !isAuthed(p))) e.setCancelled(true); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Only players"); return true; }
        if (args.length != 1) { p.sendMessage(ChatColor.RED + "Используйте: /" + label + " <пароль>"); return true; }
        String url = command.getName().equalsIgnoreCase("signup") ? signupUrl : signinUrl;
        String body = Json.object(Map.of("uuid", p.getUniqueId().toString(), "name", p.getName(), "password", args[0]));
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                http.postJson(url, body);
                signedIn.add(p.getUniqueId());
                getServer().getScheduler().runTask(this, () -> p.sendMessage(ChatColor.GREEN + "Вы успешно вошли."));
            } catch (Exception ex) {
                getServer().getScheduler().runTask(this, () -> p.sendMessage(ChatColor.RED + "Ошибка авторизации: " + ex.getMessage()));
            }
        });
        return true;
    }

    private boolean isAuthed(Player p) { return signedIn.contains(p.getUniqueId()) || p.hasPermission("darkmine.auth.bypass"); }
    private boolean moved(PlayerMoveEvent e) { return e.getTo() != null && (e.getFrom().getX() != e.getTo().getX() || e.getFrom().getY() != e.getTo().getY() || e.getFrom().getZ() != e.getTo().getZ()); }
}
