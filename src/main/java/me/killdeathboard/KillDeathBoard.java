package me.killdeathboard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class KillDeathBoard extends JavaPlugin implements Listener, CommandExecutor {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String OBJECTIVE = "kdboard";

    /** UUID -> {kills, deaths} */
    private final Map<UUID, int[]> stats = new HashMap<>();
    /** Spieler, die das Scoreboard ausgeschaltet haben */
    private final Set<UUID> disabled = new HashSet<>();
    /** Eigenes Scoreboard pro Spieler */
    private final Map<UUID, Scoreboard> boards = new HashMap<>();

    private File dataFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "stats.yml");
        loadStats();

        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("scoreboard").setExecutor(this);

        for (Player p : Bukkit.getOnlinePlayers()) {
            updateBoard(p);
        }
    }

    @Override
    public void onDisable() {
        saveStats();
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
    }

    // ------------------------------------------------------------------
    // Daten
    // ------------------------------------------------------------------

    private void loadStats() {
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration data = YamlConfiguration.loadConfiguration(dataFile);
        for (String key : data.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                stats.put(id, new int[]{data.getInt(key + ".kills"), data.getInt(key + ".deaths")});
                if (!data.getBoolean(key + ".enabled", true)) {
                    disabled.add(id);
                }
            } catch (IllegalArgumentException ignored) {
                // ungültiger Eintrag
            }
        }
    }

    private void saveStats() {
        YamlConfiguration data = new YamlConfiguration();
        Set<UUID> all = new HashSet<>(stats.keySet());
        all.addAll(disabled);
        for (UUID id : all) {
            int[] s = stats(id);
            String key = id.toString();
            data.set(key + ".kills", s[0]);
            data.set(key + ".deaths", s[1]);
            data.set(key + ".enabled", !disabled.contains(id));
        }
        try {
            getDataFolder().mkdirs();
            data.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("stats.yml konnte nicht gespeichert werden: " + e.getMessage());
        }
    }

    private int[] stats(UUID id) {
        return stats.computeIfAbsent(id, k -> new int[2]);
    }

    // ------------------------------------------------------------------
    // Scoreboard
    // ------------------------------------------------------------------

    private void updateBoard(Player p) {
        try {
            UUID id = p.getUniqueId();

            if (disabled.contains(id)) {
                p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
                boards.remove(id);
                return;
            }

            Scoreboard board = boards.computeIfAbsent(id,
                    k -> Bukkit.getScoreboardManager().getNewScoreboard());

            Component title = MM.deserialize(getConfig().getString("title", "<gold><bold>Statistiken"));
            Objective obj = board.getObjective(OBJECTIVE);
            if (obj == null) {
                obj = board.registerNewObjective(OBJECTIVE, Criteria.DUMMY, title);
                obj.setDisplaySlot(DisplaySlot.SIDEBAR);
            } else {
                obj.displayName(title);
            }

            // alte Zeilen entfernen
            for (String entry : new HashSet<>(board.getEntries())) {
                board.resetScores(entry);
            }

            int[] s = stats(id);
            double kd = s[1] == 0 ? s[0] : (double) s[0] / s[1];

            obj.getScore("§r").setScore(4);
            obj.getScore("§7Kills: §a" + s[0]).setScore(3);
            obj.getScore("§7Deaths: §c" + s[1]).setScore(2);
            obj.getScore("§7K/D: §e" + String.format(Locale.US, "%.2f", kd)).setScore(1);

            p.setScoreboard(board);
        } catch (Exception ex) {
            getLogger().warning("Scoreboard für " + p.getName() + " konnte nicht gesetzt werden: " + ex);
        }
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // kurz warten, bis die Verbindung des Spielers fertig aufgebaut ist
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) {
                updateBoard(p);
            }
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boards.remove(e.getPlayer().getUniqueId());
        saveStats();
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();

        stats(victim.getUniqueId())[1]++;
        updateBoard(victim);

        if (killer != null && !killer.equals(victim)) {
            stats(killer.getUniqueId())[0]++;
            updateBoard(killer);
        }
        saveStats();
    }

    // ------------------------------------------------------------------
    // Command: /scoreboard [on|off]  bzw. /sb [on|off]
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(msg("players-only"));
            return true;
        }

        UUID id = p.getUniqueId();
        boolean enable;
        if (args.length > 0 && args[0].equalsIgnoreCase("on")) {
            enable = true;
        } else if (args.length > 0 && args[0].equalsIgnoreCase("off")) {
            enable = false;
        } else {
            enable = disabled.contains(id); // ohne Argument: umschalten
        }

        if (enable) {
            disabled.remove(id);
        } else {
            disabled.add(id);
        }
        updateBoard(p);
        saveStats();
        p.sendMessage(msg(enable ? "enabled" : "disabled"));
        return true;
    }

    private Component msg(String key) {
        return MM.deserialize(getConfig().getString("messages." + key, key));
    }
}
