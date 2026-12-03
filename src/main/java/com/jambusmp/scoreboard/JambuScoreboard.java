package com.jambusmp.scoreboard;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.advancement.Advancement;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;

public class JambuScoreboard extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    // One colour per stat, used in BOTH the scoreboard and the leaderboard
    private static final TextColor DRAGON_FRUIT = TextColor.color(0xE91E8C); // title
    private static final TextColor C_ACHIEVEMENT = TextColor.color(0x55FF55); // green
    private static final TextColor C_KILLS = TextColor.color(0xFF5555);       // red
    private static final TextColor C_DEATHS = TextColor.color(0xAA55FF);      // purple
    private static final TextColor C_PLAYTIME = TextColor.color(0xFFFF55);    // yellow
    private static final TextColor C_PING = TextColor.color(0x55AAFF);        // blue (scoreboard only)

    private enum Cat {
        ACHIEVEMENT("Achievement", C_ACHIEVEMENT),
        KILLS("Kills", C_KILLS),
        DEATHS("Deaths", C_DEATHS),
        PLAYTIME("Playtime", C_PLAYTIME);

        final String label;
        final TextColor color;
        Cat(String label, TextColor color) { this.label = label; this.color = color; }
    }

    private record Entry(String name, long value) {}

    private final Set<UUID> disabled = new HashSet<>();
    private final Map<UUID, Integer> achievements = new HashMap<>(); // saved + live
    private final Map<UUID, Scoreboard> boards = new HashMap<>();
    private File dataFile;
    private YamlConfiguration data;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String s : getConfig().getStringList("disabled")) {
            try { disabled.add(UUID.fromString(s)); } catch (IllegalArgumentException ignored) {}
        }

        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        var sec = data.getConfigurationSection("achievements");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                try { achievements.put(UUID.fromString(k), sec.getInt(k)); } catch (IllegalArgumentException ignored) {}
            }
        }

        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("jambuboard").setExecutor(this);
        getCommand("jambutop").setExecutor(this);
        getCommand("jambutop").setTabCompleter(this);

        for (Player p : Bukkit.getOnlinePlayers()) achievements.put(p.getUniqueId(), countAchievements(p));
        saveData();
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        saveData();
        for (Player p : Bukkit.getOnlinePlayers()) hide(p);
    }

    private void saveData() {
        data.set("achievements", null);
        for (var e : achievements.entrySet()) data.set("achievements." + e.getKey(), e.getValue());
        try { data.save(dataFile); } catch (IOException ex) { getLogger().warning("Could not save data.yml: " + ex.getMessage()); }
    }

    // ---------- events ----------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        achievements.put(p.getUniqueId(), countAchievements(p));
        saveData();
        update(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boards.remove(e.getPlayer().getUniqueId());
        saveData();
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> {
            achievements.put(p.getUniqueId(), countAchievements(p));
            saveData();
        });
    }

    // ---------- commands ----------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("jambutop")) return leaderboard(sender, args);

        if (!(sender instanceof Player p)) {
            sender.sendMessage("Only players can use this.");
            return true;
        }
        boolean on;
        if (args.length == 0) on = disabled.contains(p.getUniqueId());
        else if (args[0].equalsIgnoreCase("on")) on = true;
        else if (args[0].equalsIgnoreCase("off")) on = false;
        else return false;

        if (on) { disabled.remove(p.getUniqueId()); update(p); }
        else { disabled.add(p.getUniqueId()); hide(p); }

        List<String> out = new ArrayList<>();
        for (UUID u : disabled) out.add(u.toString());
        getConfig().set("disabled", out);
        saveConfig();

        p.sendMessage(Component.text("Jambu scoreboard: ", NamedTextColor.WHITE)
                .append(Component.text(on ? "ON" : "OFF", DRAGON_FRUIT)));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (Cat c : Cat.values()) {
                if (c.name().toLowerCase().startsWith(args[0].toLowerCase())) out.add(c.name().toLowerCase());
            }
        }
        return out;
    }

    // ---------- leaderboard ----------
    private boolean leaderboard(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Component.text("=== Jambu SMP Leaderboard ===", DRAGON_FRUIT, TextDecoration.BOLD));
            for (Cat c : Cat.values()) showTop(sender, c, 5);
            sender.sendMessage(Component.text("Use /jambutop <achievement|kills|deaths|playtime> for the top 10.", NamedTextColor.GRAY));
            return true;
        }
        for (Cat c : Cat.values()) {
            if (c.name().equalsIgnoreCase(args[0])) {
                showTop(sender, c, 10);
                return true;
            }
        }
        return false; // prints usage
    }

    private void showTop(CommandSender sender, Cat cat, int limit) {
        sender.sendMessage(Component.text("Top " + cat.label, cat.color, TextDecoration.BOLD));
        List<Entry> top = top(cat, limit);
        if (top.isEmpty()) {
            sender.sendMessage(Component.text("  Nobody yet.", NamedTextColor.GRAY));
            return;
        }
        int rank = 1;
        for (Entry e : top) {
            String shown = cat == Cat.PLAYTIME ? formatTime((int) Math.min(e.value(), Integer.MAX_VALUE)) : String.valueOf(e.value());
            sender.sendMessage(Component.text(rank + ". ", NamedTextColor.GRAY)
                    .append(Component.text(e.name(), NamedTextColor.WHITE))
                    .append(Component.text("  " + shown, cat.color)));
            rank++;
        }
    }

    private List<Entry> top(Cat cat, int limit) {
        List<Entry> list = new ArrayList<>();
        for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
            String name = op.getName();
            if (name == null) continue;
            long v = switch (cat) {
                case ACHIEVEMENT -> achievements.getOrDefault(op.getUniqueId(), 0);
                case KILLS -> op.getStatistic(Statistic.PLAYER_KILLS);
                case DEATHS -> op.getStatistic(Statistic.DEATHS);
                case PLAYTIME -> op.getStatistic(Statistic.PLAY_ONE_MINUTE);
            };
            if (v > 0) list.add(new Entry(name, v));
        }
        list.sort(Comparator.comparingLong(Entry::value).reversed());
        return list.subList(0, Math.min(limit, list.size()));
    }

    // ---------- scoreboard ----------
    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) update(p);
    }

    private void hide(Player p) {
        boards.remove(p.getUniqueId());
        p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
    }

    private Scoreboard createBoard() {
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective o = sb.registerNewObjective("jambu", Criteria.DUMMY,
                Component.text("Jambu SMP", DRAGON_FRUIT, TextDecoration.BOLD));
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        o.numberFormat(NumberFormat.blank()); // hide the red score numbers
        return sb;
    }

    private void update(Player p) {
        UUID id = p.getUniqueId();
        if (disabled.contains(id)) return;

        Scoreboard sb = boards.computeIfAbsent(id, k -> createBoard());
        if (p.getScoreboard() != sb) p.setScoreboard(sb);
        Objective o = sb.getObjective("jambu");
        if (o == null) return;

        int kills = p.getStatistic(Statistic.PLAYER_KILLS);
        int deaths = p.getStatistic(Statistic.DEATHS);
        int ticks = p.getStatistic(Statistic.PLAY_ONE_MINUTE);

        line(o, "\u00a70", 5, "Achievement", String.valueOf(achievements.getOrDefault(id, 0)), C_ACHIEVEMENT);
        line(o, "\u00a71", 4, "Kills", String.valueOf(kills), C_KILLS);
        line(o, "\u00a72", 3, "Deaths", String.valueOf(deaths), C_DEATHS);
        line(o, "\u00a73", 2, "Time", formatTime(ticks), C_PLAYTIME);
        line(o, "\u00a74", 1, "Ping", p.getPing() + "ms", C_PING);
    }

    private void line(Objective o, String entry, int pos, String label, String value, TextColor color) {
        Score s = o.getScore(entry);
        s.setScore(pos);
        // label takes the stat's colour too, so each row is easy to tell apart
        s.customName(Component.text(label + ": ", color).append(Component.text(value, NamedTextColor.WHITE)));
    }

    private static String formatTime(int ticks) {
        long sec = ticks / 20L;
        long d = sec / 86400, h = (sec % 86400) / 3600, m = (sec % 3600) / 60;
        return d > 0 ? d + "d " + h + "h" : h + "h " + m + "m";
    }

    // Completed advancements, ignoring recipes and the tab "root" ones
    private int countAchievements(Player p) {
        int c = 0;
        Iterator<Advancement> it = Bukkit.advancementIterator();
        while (it.hasNext()) {
            Advancement a = it.next();
            String k = a.getKey().getKey();
            if (k.startsWith("recipes/") || k.endsWith("/root")) continue;
            if (p.getAdvancementProgress(a).isDone()) c++;
        }
        return c;
    }
}
