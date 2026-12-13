package ru.morhollow.bridge;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class MorHollowBridge extends JavaPlugin implements Listener {
    private static final TextColor PURPLE = TextColor.color(0xB49AFF);
    private static final TextColor MUTED = TextColor.color(0x858591);
    private static final TextColor LIGHT = TextColor.color(0xF1F1F5);
    private static final TextColor GOOD = TextColor.color(0x55D6A7);
    private static final TextColor BAD = TextColor.color(0xFF6B78);
    private static final Component PREFIX = Component.text("MORHOLLOW", PURPLE)
            .append(Component.text("  /  ", MUTED));
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final AtomicBoolean heartbeatPending = new AtomicBoolean();
    private final AtomicBoolean chatPending = new AtomicBoolean();
    private final AtomicLong lastWarning = new AtomicLong();
    private final Set<UUID> linkPending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile Set<UUID> onlineSnapshot = Set.of();
    private volatile boolean running;
    private volatile boolean authAvailable;
    private volatile boolean relayChat;
    private volatile long lastHeartbeat;
    private BridgeHttp http;
    private ThreadPoolExecutor executor;
    private BukkitTask heartbeatTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        int port = getConfig().getInt("bridge-port", 8765);
        String secret = getConfig().getString("bridge-secret", "").trim();
        if (port < 1 || port > 65535 || !secret.matches("[A-Za-z0-9_-]{32,400}")) {
            getLogger().severe("Invalid configuration. Set bridge-secret (32-400 URL-safe characters) and a valid bridge-port.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        String url = getConfig().getString("bridge-url", "").trim();
        if (url.isEmpty()) url = BridgeHttp.localUrl(port);
        try {
            http = new BridgeHttp(url, secret);
        } catch (IllegalArgumentException ex) {
            getLogger().severe(ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        executor = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(24), task -> {
                    Thread thread = new Thread(task, "MorHollowBridge-HTTP");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        authAvailable = getServer().getPluginManager().isPluginEnabled("MorHollowAuth");
        relayChat = getConfig().getBoolean("relay-chat", false);
        running = true;
        refreshOnlineSnapshot();
        getServer().getPluginManager().registerEvents(this, this);
        long interval = Math.clamp(getConfig().getLong("heartbeat-seconds", 20), 10L, 60L) * 20L;
        heartbeatTask = Bukkit.getScheduler().runTaskTimer(this, this::sendHeartbeat, 20L, interval);
        getLogger().info("MorHollowBridge 0.2.1 | Paper " + Bukkit.getMinecraftVersion()
                + " | auth=" + authAvailable + " | outgoing-chat-relay=" + relayChat);
    }

    @Override
    public void onDisable() {
        running = false;
        if (heartbeatTask != null) heartbeatTask.cancel();
        if (executor != null) executor.shutdownNow();
        linkPending.clear();
        onlineSnapshot = Set.of();
    }

    private void refreshOnlineSnapshot() {
        Set<UUID> online = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) online.add(player.getUniqueId());
        onlineSnapshot = Set.copyOf(online);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Set<UUID> online = new HashSet<>(onlineSnapshot);
        online.add(event.getPlayer().getUniqueId());
        onlineSnapshot = Set.copyOf(online);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Set<UUID> online = new HashSet<>(onlineSnapshot);
        online.remove(event.getPlayer().getUniqueId());
        onlineSnapshot = Set.copyOf(online);
    }

    private boolean submit(Runnable action) {
        if (!running || executor == null) return false;
        try {
            executor.execute(action);
            return true;
        } catch (RejectedExecutionException ignored) {
            return false;
        }
    }

    private void sendHeartbeat() {
        refreshOnlineSnapshot();
        if (!heartbeatPending.compareAndSet(false, true)) return;
        Map<String, String> payload = Map.of(
                "online", Integer.toString(onlineSnapshot.size()),
                "max", Integer.toString(Bukkit.getMaxPlayers()),
                "version", "Paper " + Bukkit.getMinecraftVersion(),
                "online_mode", Boolean.toString(Bukkit.getOnlineMode())
        );
        if (!submit(() -> {
            try {
                BridgeHttp.Response response = http.post("status", payload);
                if (response.successful()) lastHeartbeat = System.currentTimeMillis();
                else warn("Core status endpoint returned HTTP " + response.statusCode());
            } catch (Exception ex) {
                warn("Core heartbeat failed: " + ex.getClass().getSimpleName());
            } finally {
                heartbeatPending.set(false);
            }
        })) heartbeatPending.set(false);
    }

    private void warn(String message) {
        long now = System.currentTimeMillis();
        long previous = lastWarning.get();
        if (now - previous >= 60_000L && lastWarning.compareAndSet(previous, now)) {
            getLogger().warning(message + ". Check MorHollow Core URL and shared secret.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!running || !relayChat) return;
        Set<UUID> recipients = new HashSet<>();
        for (var viewer : event.viewers()) {
            if (viewer instanceof Player player) recipients.add(player.getUniqueId());
            else return;
        }
        if (!BridgeText.publicMessage(onlineSnapshot, recipients)) return;
        String message = BridgeText.clean(PLAIN.serialize(event.message()), 240);
        if (message.isEmpty() || !chatPending.compareAndSet(false, true)) return;
        Map<String, String> payload = Map.of(
                "uuid", event.getPlayer().getUniqueId().toString(),
                "nick", event.getPlayer().getName(),
                "message", message
        );
        if (!submit(() -> {
            try {
                BridgeHttp.Response response = http.post("chat", payload);
                if (!response.successful()) warn("Core chat endpoint returned HTTP " + response.statusCode());
            } catch (Exception ex) {
                warn("Chat relay failed: " + ex.getClass().getSimpleName());
            } finally {
                chatPending.set(false);
            }
        })) chatPending.set(false);
    }

    private boolean isAuthenticated(Player player) {
        Plugin auth = getServer().getPluginManager().getPlugin("MorHollowAuth");
        if (auth == null || !auth.isEnabled()) return false;
        try {
            Object result = auth.getClass().getMethod("isAuthenticated", UUID.class)
                    .invoke(auth, player.getUniqueId());
            return Boolean.TRUE.equals(result);
        } catch (ReflectiveOperationException ex) {
            warn("MorHollowAuth API check failed: " + ex.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("mhbridge")) {
            if (!sender.hasPermission("morhollow.bridge.admin")) {
                send(sender, "Недостаточно прав.", BAD);
                return true;
            }
            long age = lastHeartbeat == 0L ? -1L
                    : Math.max(0L, (System.currentTimeMillis() - lastHeartbeat) / 1000L);
            send(sender, "Bridge 0.2.1  ·  Paper " + Bukkit.getMinecraftVersion(), LIGHT);
            send(sender, !running ? "Плагин отключён"
                    : age >= 0 && age <= 90 ? "Связь с Core активна" : "Ожидает ответа Core",
                    running && age >= 0 && age <= 90 ? GOOD : BAD);
            send(sender, "Последний успешный обмен: " + (age < 0 ? "ещё не было" : age + " сек. назад"), MUTED);
            send(sender, "MorHollowAuth: " + (authAvailable ? "подключён" : "не найден")
                    + "  ·  Чат: " + (relayChat ? "включён" : "выключен"), MUTED);
            return true;
        }

        if (!command.getName().equalsIgnoreCase("mhlink")) return false;
        if (!(sender instanceof Player player)) {
            send(sender, "Команда доступна только в игре.", BAD);
            return true;
        }
        if (!player.hasPermission("morhollow.bridge.link")) {
            send(player, "Недостаточно прав.", BAD);
            return true;
        }
        if (!running || !authAvailable || !isAuthenticated(player)) {
            send(player, "Сначала авторизуйся. Привязка сейчас недоступна.", BAD);
            return true;
        }
        if (args.length != 1 || !args[0].toUpperCase(java.util.Locale.ROOT)
                .matches("[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{10}")) {
            send(player, "Получи код командой /mc-link в Discord.", LIGHT);
            send(player, "Затем введи /mhlink <код>. Не передавай код другим игрокам.", MUTED);
            return true;
        }

        UUID uuid = player.getUniqueId();
        if (!linkPending.add(uuid)) {
            send(player, "Дождись результата предыдущей попытки.", MUTED);
            return true;
        }
        Map<String, String> payload = Map.of(
                "uuid", uuid.toString(),
                "nick", player.getName(),
                "code", args[0].toUpperCase(java.util.Locale.ROOT),
                "online_mode", Boolean.toString(Bukkit.getOnlineMode())
        );
        if (!submit(() -> {
            String result;
            TextColor color;
            try {
                BridgeHttp.Response response = http.post("link", payload);
                result = response.successful() ? "Запрос привязки принят Core."
                        : "Core отклонил запрос (HTTP " + response.statusCode() + ").";
                color = response.successful() ? GOOD : BAD;
            } catch (Exception ex) {
                result = "Не удалось связаться с Core.";
                color = BAD;
                warn("Account link request failed: " + ex.getClass().getSimpleName());
            }
            String finalResult = result;
            TextColor finalColor = color;
            Bukkit.getScheduler().runTask(this, () -> {
                linkPending.remove(uuid);
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) send(online, finalResult, finalColor);
            });
        })) {
            linkPending.remove(uuid);
            send(player, "Очередь Bridge занята. Повтори позже.", BAD);
        }
        return true;
    }

    private static void send(CommandSender sender, String message, TextColor color) {
        sender.sendMessage(PREFIX.append(Component.text(message, color)));
    }
}
