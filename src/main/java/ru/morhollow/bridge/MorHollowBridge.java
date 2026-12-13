/*
 * Decompiled with https://jar.tools
 */
package ru.morhollow.bridge;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.IOException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import ru.morhollow.bridge.BridgeHttp;
import ru.morhollow.bridge.BridgeText;

public final class MorHollowBridge
extends JavaPlugin
implements Listener {
    private static final TextColor PURPLE = TextColor.color(11836159);
    private static final TextColor MUTED = TextColor.color(8750481);
    private static final TextColor LIGHT = TextColor.color(15856117);
    private static final TextColor GOOD = TextColor.color(5752987);
    private static final TextColor BAD = TextColor.color(15896209);
    private static final Component PREFIX = Component.text("MORHOLLOW", PURPLE).append(Component.text("  /  ", MUTED));
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private BridgeHttp http;
    private ThreadPoolExecutor executor;
    private BukkitTask heartbeatTask;
    private BukkitTask pollTask;
    private final AtomicBoolean heartbeatPending = new AtomicBoolean();
    private final AtomicBoolean pollPending = new AtomicBoolean();
    private final AtomicLong lastWarning = new AtomicLong();
    private final Set<UUID> linkPending = (Set<UUID>)(Set)ConcurrentHashMap.newKeySet();
    private volatile boolean running;
    private volatile boolean relay;
    private volatile boolean authenticated;
    private volatile long lastHeartbeat;
    private volatile Set<UUID> publicAudience = (Set<UUID>)(Set)Set.of();
    private int port;

    private boolean isAccountAuthenticated(Player player) {
        org.bukkit.plugin.Plugin auth = Bukkit.getPluginManager().getPlugin("MorHollowAuth");
        if (auth == null || !auth.isEnabled()) return false;
        try {
            Object result = auth.getClass().getMethod("isAuthenticated", UUID.class).invoke(auth, player.getUniqueId());
            return Boolean.TRUE.equals(result);
        } catch (ReflectiveOperationException ex) {
            this.getLogger().warning("MorHollowAuth API check failed: " + ex.getClass().getSimpleName());
            return false;
        }
    }

    public void onEnable() {
        this.saveDefaultConfig();
        String secret = this.getConfig().getString("bridge-secret", "").trim();
        this.port = this.getConfig().getInt("bridge-port", 8765);
        if ((secret.length() < 32) || ((secret.length() > 400) || ((this.port < 1) || ((this.port > 65535) || (!(secret.matches("[A-Za-z0-9_-]+"))))))) {
            this.getLogger().warning("Configure bridge-secret (32-400 ASCII characters) and bridge-port in config.yml, then restart.");
            return;
        }
        this.http = new BridgeHttp(this.getConfig().getString("bridge-url", BridgeHttp.localUrl(this.port)), secret);
        this.authenticated = Bukkit.getPluginManager().isPluginEnabled("MorHollowAuth");
        this.relay = this.getConfig().getBoolean("relay-chat", false);
        if (!this.authenticated) this.getLogger().warning("MorHollowAuth is not enabled: Discord linking is disabled until authentication is installed.");
        this.executor = new ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(24), task -> { Thread thread = new Thread(task, "MorHollowBridge-IO"); thread.setDaemon(true); return thread; }, new ThreadPoolExecutor.AbortPolicy());
        this.running = true;
        this.refreshAudience();
        Bukkit.getPluginManager().registerEvents(this, this);
        long hb = (long)Math.clamp((long)this.getConfig().getInt("heartbeat-seconds", 20), 10, 60) * 20L;
        this.heartbeatTask = Bukkit.getScheduler().runTaskTimer(this, this::heartbeat, 1L, hb);
        if (this.relay) {
            long poll = (long)Math.clamp((long)this.getConfig().getInt("poll-seconds", 3), 2, 10) * 20L;
            this.pollTask = Bukkit.getScheduler().runTaskTimer(this, this::poll, 40L, poll);
        }
        this.getLogger().info("Bridge v0.2.0-hotfix1 | " + Bukkit.getMinecraftVersion() + " | configured transport (legacy port: " + this.port + ") | relay=" + this.relay);
    }

    public void onDisable() {
        this.running = false;
        if (this.heartbeatTask != null) {
            this.heartbeatTask.cancel();
        }
        if (this.pollTask != null) {
            this.pollTask.cancel();
        }
        if (this.executor != null) {
            this.executor.shutdownNow();
        }
        this.linkPending.clear();
        this.publicAudience = (Set<UUID>)(Set)Set.of();
    }

    private boolean submit(Runnable task) {
        if ((!this.running) || (!(this.executor != null))) {
            return false;
        }
        try {
            this.executor.execute(task);
            return true;
        }
        catch (RejectedExecutionException ignored) {
            return false;
        }
    }

    private void main(Runnable task) {
        if (this.running) {
            try {
                Bukkit.getScheduler().runTask(this, () -> { if (this.running) task.run(); });
            }
            catch (RuntimeException e2) {
            }
        }
    }

    private void warn() {
        long now = System.currentTimeMillis();
        long previous = this.lastWarning.get();
        if (now - previous > 60000L && this.lastWarning.compareAndSet(previous, now)) {
            this.getLogger().warning("Bridge unavailable. Check MorHollow Core, secret and port. No token is logged.");
        }
    }

    private static Map<String, String> form(String ... values) {
        Map<String, String> map = new LinkedHashMap();
        for (int i = 0; i < values.length; i += 2) {
            map.put(values[i], values[i + 1]);
        }
        return map;
    }

    private static Component line(String value, TextColor color) {
        return PREFIX.append(Component.text(value, color));
    }

    private static void send(CommandSender sender, String value, TextColor color) {
        sender.sendMessage((Component)MorHollowBridge.line(value, color));
    }

    private void refreshAudience() {
        Set<UUID> online = new HashSet();
        Iterator var2 = Bukkit.getOnlinePlayers().iterator();
        while (true) {
            if (!var2.hasNext()) break;
            Player player = (Player)var2.next();
            online.add(player.getUniqueId());
        }
        this.publicAudience = (Set<UUID>)(Set)Set.copyOf(online);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Set<UUID> online = new HashSet(this.publicAudience);
        online.add(event.getPlayer().getUniqueId());
        this.publicAudience = (Set<UUID>)(Set)Set.copyOf(online);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Set<UUID> online = new HashSet(this.publicAudience);
        online.remove(event.getPlayer().getUniqueId());
        this.publicAudience = (Set<UUID>)(Set)Set.copyOf(online);
    }

    private void heartbeat() {
        this.refreshAudience();
        if (!this.heartbeatPending.compareAndSet(false, true)) {
            return;
        }
        String[] tmp0 = new String[8];
        tmp0[0] = "online";
        tmp0[1] = String.valueOf(this.publicAudience.size());
        tmp0[2] = "max";
        tmp0[3] = String.valueOf(Bukkit.getMaxPlayers());
        tmp0[4] = "version";
        tmp0[5] = "Paper " + Bukkit.getMinecraftVersion();
        tmp0[6] = "online_mode";
        tmp0[7] = String.valueOf(Bukkit.getOnlineMode());
        Map<String, String> payload = (Map<String, String>)(Map)MorHollowBridge.form(tmp0);
        if (!this.submit(() -> {\n            try { this.http.post("status", payload); this.lastHeartbeat = System.currentTimeMillis(); }\n            catch (IOException exception) { this.warn(); }\n            finally { this.heartbeatPending.set(false); }\n        })) {
            this.heartbeatPending.set(false);
        }
    }

    private void poll() {
        if (!this.pollPending.compareAndSet(false, true)) {
            return;
        }
        if (!this.submit(() -> {\n            try { this.http.post("poll", Map.of()); }\n            catch (IOException exception) { this.warn(); }\n            finally { this.pollPending.set(false); }\n        })) {
            this.pollPending.set(false);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onChat(AsyncChatEvent event) {
        if ((!this.running) || ((!this.relay) || (!(this.authenticated)))) {
            return;
        }
        Set<UUID> expected = (Set<UUID>)(Set)this.publicAudience;
        Set<UUID> recipients = new HashSet();
        Iterator var4 = event.viewers().iterator();
        while (true) {
            if (!var4.hasNext()) break;
            Audience viewer = (Audience)var4.next();
            if (viewer instanceof Player) {
                Player player = (Player)viewer;
                recipients.add(player.getUniqueId());
                continue;
            }
            if (viewer instanceof ConsoleCommandSender) {
                continue;
            }
            return;
        }
        if (!BridgeText.publicMessage(expected, recipients)) {
            return;
        }
        String message = BridgeText.clean(PLAIN.serialize(event.message()), 240);
        if (message.isEmpty()) {
            return;
        }
        UUID uuid = event.getPlayer().getUniqueId();
        String nick = event.getPlayer().getName();
        String[] tmp0 = new String[6];
        tmp0[0] = "uuid";
        tmp0[1] = uuid.toString();
        tmp0[2] = "nick";
        tmp0[3] = nick;
        tmp0[4] = "message";
        tmp0[5] = message;
        Map<String, String> payload = (Map<String, String>)(Map)MorHollowBridge.form(tmp0);
        this.submit(() -> { try { this.http.post("chat", payload); } catch (IOException exception) { this.warn(); } });
    }

    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("mhbridge")) {
            if (!sender.hasPermission("morhollow.bridge.admin")) {
                return true;
            }
            long age = this.lastHeartbeat == 0L ? -1L : Math.max(0L, (System.currentTimeMillis() - this.lastHeartbeat) / 1000L);
            MorHollowBridge.send(sender, "Bridge 0.2.0-hotfix1  \u00b7  Paper " + Bukkit.getMinecraftVersion(), LIGHT);
            MorHollowBridge.send(sender, this.running ? "\u041d\u0435 \u043d\u0430\u0441\u0442\u0440\u043e\u0435\u043d" : age < 0L && age <= 90L ? "\u0421\u0432\u044f\u0437\u044c \u0443\u0441\u0442\u0430\u043d\u043e\u0432\u043b\u0435\u043d\u0430" : "\u041e\u0436\u0438\u0434\u0430\u0435\u0442 \u043e\u0442\u0432\u0435\u0442\u0430 Core", this.running && age >= 0L && age <= 90L ? GOOD : BAD);
            MorHollowBridge.send(sender, "\u041f\u043e\u0441\u043b\u0435\u0434\u043d\u0438\u0439 \u0443\u0441\u043f\u0435\u0448\u043d\u044b\u0439 \u043e\u0431\u043c\u0435\u043d: " + (age < 0L ? "\u0435\u0449\u0451 \u043d\u0435 \u0431\u044b\u043b\u043e" : age + " \u0441\u0435\u043a. \u043d\u0430\u0437\u0430\u0434"), MUTED);
            MorHollowBridge.send(sender, "\u0410\u0432\u0442\u043e\u0440\u0438\u0437\u0430\u0446\u0438\u044f: " + (this.authenticated ? "MorHollowAuth" : "\u043e\u0442\u043a\u043b\u044e\u0447\u0435\u043d\u0430") + "  \u00b7  \u0427\u0430\u0442: " + (this.relay ? "\u0432\u043a\u043b\u044e\u0447\u0451\u043d" : "\u0432\u044b\u043a\u043b\u044e\u0447\u0435\u043d"), MUTED);
            return true;
        }
        if (!cmd.getName().equalsIgnoreCase("mhlink")) {
            return false;
        }
        if (!(sender instanceof Player)) {
            MorHollowBridge.send(sender, "\u041a\u043e\u043c\u0430\u043d\u0434\u0430 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430 \u0442\u043e\u043b\u044c\u043a\u043e \u0432 \u0438\u0433\u0440\u0435.", BAD);
            return true;
        }
        Player p = (Player)sender;
        if (!p.hasPermission("morhollow.bridge.link")) {
            return true;
        }
        if ((!this.running) || (!(this.authenticated)) || (!this.isAccountAuthenticated(p))) {
            MorHollowBridge.send(p, "\u041f\u0440\u0438\u0432\u044f\u0437\u043a\u0430 \u043f\u043e\u043a\u0430 \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.", BAD);
            return true;
        }
        if ((args.length != 1) || (!(args[0].toUpperCase(Locale.ROOT).matches("[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{10}")))) {
            MorHollowBridge.send(p, "\u041f\u043e\u043b\u0443\u0447\u0438 \u043a\u043e\u0434 \u043a\u043e\u043c\u0430\u043d\u0434\u043e\u0439 /mc-link \u0432 Discord.", LIGHT);
            MorHollowBridge.send(p, "\u0417\u0430\u0442\u0435\u043c \u0432\u0432\u0435\u0434\u0438 /mhlink <\u043a\u043e\u0434> \u0432 \u0438\u0433\u0440\u0435. \u041d\u0435 \u0441\u043e\u043e\u0431\u0449\u0430\u0439 \u043a\u043e\u0434 \u0434\u0440\u0443\u0433\u0438\u043c \u0438\u0433\u0440\u043e\u043a\u0430\u043c.", MUTED);
            return true;
        }
        UUID id = p.getUniqueId();
        if (!this.linkPending.add(id)) {
            MorHollowBridge.send(p, "\u0414\u043e\u0436\u0434\u0438\u0441\u044c \u0440\u0435\u0437\u0443\u043b\u044c\u0442\u0430\u0442\u0430 \u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0435\u0439 \u043f\u043e\u043f\u044b\u0442\u043a\u0438.", MUTED);
            return true;
        }
        String[] tmp0 = new String[8];
        tmp0[0] = "uuid";
        tmp0[1] = id.toString();
        tmp0[2] = "nick";
        tmp0[3] = p.getName();
        tmp0[4] = "code";
        tmp0[5] = args[0].toUpperCase(Locale.ROOT);
        tmp0[6] = "online_mode";
        tmp0[7] = String.valueOf(Bukkit.getOnlineMode());
        Map<String, String> payload = (Map<String, String>)(Map)MorHollowBridge.form(tmp0);
        if (!this.submit(() -> {\n            try {\n                String response = this.http.post("link", payload);\n                String safeResponse = BridgeText.clean(response, 180);\n                this.main(() -> { Player online = Bukkit.getPlayer(id); if (online != null) MorHollowBridge.send(online, safeResponse.isEmpty() ? "Core принял запрос привязки." : "Ответ Core: " + safeResponse, LIGHT); });\n            } catch (IOException exception) {\n                this.warn();\n                this.main(() -> { Player online = Bukkit.getPlayer(id); if (online != null) MorHollowBridge.send(online, "Не удалось связаться с Core. Попробуй позже.", BAD); });\n            } finally { this.linkPending.remove(id); }\n        })) {
            this.linkPending.remove(id);
            MorHollowBridge.send(p, "\u0421\u0432\u044f\u0437\u043a\u0430 \u0437\u0430\u043d\u044f\u0442\u0430, \u043f\u043e\u0432\u0442\u043e\u0440\u0438 \u043f\u043e\u0437\u0436\u0435.", BAD);
        }
        return true;
    }

    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return (List<String>)(List)List.of();
    }
}
