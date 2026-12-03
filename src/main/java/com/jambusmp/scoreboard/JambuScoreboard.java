package com.jambusmp.scoreboard;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.util.ArrayList;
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
import org.bukkit.Statistic;
import org.bukkit.advancement.Advancement;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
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

public class JambuScoreboard extends JavaPlugin implements Listener, CommandExecutor {

    private static final TextColor DRAGON_FRUIT = TextColor.color(0xE91E8C);
    private static final TextColor PURPLE = TextColor.color(0xAA55FF);

    private final Set<UUID> disabled = new HashSet<>();
    private final Map<UUID, Integer> goals = new HashMap<>();
    private final Map<UUID, Scoreboard> boards = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String s : getConfig().getStringList("disabled")) {
            try { disabled.add(UUID.fromString(s)); } catch (IllegalArgumentException ignored) {}
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("jambuboard").setExecutor(this);
        for (Player p : Bukkit.getOnlinePlayers()) goals.put(p.getUniqueId(), countGoals(p));
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) hide(p);
    }

    // ---------- events ----------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        goals.put(p.getUniqueId(), countGoals(p));
        update(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        boards.remove(id);
        goals.remove(id);
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> goals.put(p.getUniqueId(), countGoals(p)));
    }

    // ---------- command ----------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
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

        line(o, "\u00a70", 5, "Goals", String.valueOf(goals.getOrDefault(id, 0)), PURPLE);
        line(o, "\u00a71", 4, "Kills", String.valueOf(kills), NamedTextColor.RED);
        line(o, "\u00a72", 3, "Deaths", String.valueOf(deaths), NamedTextColor.GOLD);
        line(o, "\u00a73", 2, "Time", formatTime(ticks), NamedTextColor.YELLOW);
        line(o, "\u00a74", 1, "Ping", p.getPing() + "ms", NamedTextColor.AQUA);
    }

    private void line(Objective o, String entry, int pos, String label, String value, TextColor color) {
        Score s = o.getScore(entry);
        s.setScore(pos);
        s.customName(Component.text(label + ": ", NamedTextColor.WHITE).append(Component.text(value, color)));
    }

    private static String formatTime(int ticks) {
        long sec = ticks / 20L;
        long d = sec / 86400, h = (sec % 86400) / 3600, m = (sec % 3600) / 60;
        return d > 0 ? d + "d " + h + "h" : h + "h " + m + "m";
    }

    // Completed advancements, ignoring recipes and the tab "root" ones
    private int countGoals(Player p) {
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
