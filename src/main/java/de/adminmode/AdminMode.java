package de.adminmode;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * /admin: an operator blocks (PLAYER MODE) or unblocks (ADMIN MODE) every command that a normal
 * player could not use. The operator status itself is never touched.
 *
 * While in player mode the player carries the metadata "adminmode.player-mode" so that other plugins
 * (e.g. CmdGuard) can treat them like a normal player.
 */
public final class AdminMode extends JavaPlugin implements Listener, CommandExecutor {
    static final String META = "adminmode.player-mode";
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Set<UUID> playerMode = new LinkedHashSet<>();
    private File file;
    private Set<String> blockedExtra = new HashSet<>();
    private Set<String> allowedExtra = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        file = new File(getDataFolder(), "playermode.yml");
        loadSettings();
        load();

        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("admin") != null) getCommand("admin").setExecutor(this);

        for (Player p : Bukkit.getOnlinePlayers()) {
            applyMeta(p);
            if (inPlayerMode(p)) p.updateCommands();
        }
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) p.removeMetadata(META, this);
    }

    private void loadSettings() {
        blockedExtra = lower(getConfig().getStringList("blocked-commands"));
        allowedExtra = lower(getConfig().getStringList("allowed-commands"));
    }

    private static Set<String> lower(List<String> in) {
        Set<String> out = new HashSet<>();
        for (String s : in) {
            String t = s.trim().toLowerCase(Locale.ROOT);
            if (t.startsWith("/")) t = t.substring(1);
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    // ------------------------------------------------------------------ Persistence

    private void load() {
        playerMode.clear();
        if (!getConfig().getBoolean("persist-across-restarts", true) || !file.exists()) return;
        for (String s : YamlConfiguration.loadConfiguration(file).getStringList("players")) {
            try {
                playerMode.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        List<String> ids = new ArrayList<>();
        for (UUID id : playerMode) ids.add(id.toString());
        y.set("players", ids);
        try {
            y.save(file);
        } catch (IOException e) {
            getLogger().severe("Could not save playermode.yml: " + e.getMessage());
        }
    }

    private boolean inPlayerMode(Player p) {
        return playerMode.contains(p.getUniqueId());
    }

    private void applyMeta(Player p) {
        if (inPlayerMode(p)) p.setMetadata(META, new FixedMetadataValue(this, true));
        else p.removeMetadata(META, this);
    }

    // ------------------------------------------------------------------ /admin

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Only players can use /admin.");
            return true;
        }
        if (inPlayerMode(p)) {
            playerMode.remove(p.getUniqueId());
            save();
            applyMeta(p);
            p.updateCommands();
            p.sendMessage(MM.deserialize(getConfig().getString("messages.enabled", "")));
        } else {
            playerMode.add(p.getUniqueId());
            save();
            applyMeta(p);
            p.updateCommands();
            p.sendMessage(MM.deserialize(getConfig().getString("messages.disabled", "")));
        }
        return true;
    }

    // ------------------------------------------------------------------ What would a normal player be allowed to do?

    /** A normal player (no operator status) may use the permission if its default is TRUE / NOT_OP. */
    private static boolean normalCan(String permission) {
        if (permission == null || permission.isBlank()) return true;
        for (String perm : permission.split(";")) {
            Permission p = Bukkit.getPluginManager().getPermission(perm.trim());
            if (p != null && p.getDefault().getValue(false)) return true;
        }
        return false;
    }

    /** true = a normal player could use this command, so it stays available in player mode. */
    private boolean allowed(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        String bare = l.contains(":") ? l.substring(l.indexOf(':') + 1) : l;

        CommandMap map = Bukkit.getCommandMap();
        Command c = map.getCommand(l);
        if (c instanceof PluginCommand pc && pc.getPlugin() == this) return true;   // /admin itself, always

        String real = c == null ? bare : c.getName().toLowerCase(Locale.ROOT);
        if (blockedExtra.contains(l) || blockedExtra.contains(bare) || blockedExtra.contains(real)) return false;
        if (allowedExtra.contains(l) || allowedExtra.contains(bare) || allowedExtra.contains(real)) return true;

        if (c == null) return true;               // unknown command: the server answers "unknown" anyway
        return normalCan(c.getPermission());
    }

    private static String labelOf(String line) {
        String s = line.trim();
        while (s.startsWith("/")) s = s.substring(1).trim();
        int space = s.indexOf(' ');
        return (space >= 0 ? s.substring(0, space) : s).toLowerCase(Locale.ROOT);
    }

    /** Follows "/execute ... run <command>" so nested commands are checked too. */
    private boolean blocked(String line) {
        String current = line;
        for (int guard = 0; guard < 8; guard++) {
            String label = labelOf(current);
            if (label.isEmpty()) return false;
            if (label.equals("execute") || label.equals("minecraft:execute")) {
                int idx = current.toLowerCase(Locale.ROOT).lastIndexOf(" run ");
                if (idx < 0) return !allowed(label);
                current = current.substring(idx + 5).trim();
                continue;
            }
            return !allowed(label);
        }
        return true;
    }

    // ------------------------------------------------------------------ Events

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        applyMeta(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (!getConfig().getBoolean("persist-across-restarts", true)) {
            playerMode.remove(e.getPlayer().getUniqueId());
            save();
        }
    }

    /** Hide everything a normal player could not use from the command list. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandList(PlayerCommandSendEvent e) {
        if (!inPlayerMode(e.getPlayer()) || !getConfig().getBoolean("hide-blocked-commands", true)) return;
        e.getCommands().removeIf(name -> !allowed(name));
    }

    /** Block the commands themselves. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!inPlayerMode(p)) return;
        String line = e.getMessage();
        if (blocked(line)) {
            e.setCancelled(true);
            p.sendMessage(MM.deserialize(getConfig().getString("messages.blocked", "")));
        }
    }

    /** No argument suggestions for blocked commands. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onTab(AsyncTabCompleteEvent e) {
        if (!e.isCommand() || !(e.getSender() instanceof Player p) || !inPlayerMode(p)) return;
        String buffer = e.getBuffer();
        if (buffer.indexOf(' ') < 0) return;
        if (blocked(buffer)) e.setCancelled(true);
    }
}
