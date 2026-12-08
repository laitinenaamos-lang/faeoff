package com.artifactdeath;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Who receives the artifacts, handing them over, and holding them for offline / dead receivers. */
final class Delivery {
    private final ArtifactDeathPlugin plugin;
    private final File file;
    private final Map<UUID, List<ItemStack>> pending = new HashMap<>();

    Delivery(ArtifactDeathPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "pending.yml");
        load();
    }

    /**
     * Receiver rule: kill-credit player if online, otherwise the closest other online player,
     * otherwise null (= the victim himself gets it back).
     */
    Player resolve(UUID victimId, UUID creditId, Location from) {
        if (creditId != null && !creditId.equals(victimId)) {
            Player c = Bukkit.getPlayer(creditId);
            if (c != null && c.isOnline() && c.getGameMode() != GameMode.SPECTATOR) return c;
        }
        Player best = null;
        double bestD = Double.MAX_VALUE;
        Player anyOther = null;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.getUniqueId().equals(victimId) || o.getGameMode() == GameMode.SPECTATOR) continue;
            if (anyOther == null) anyOther = o;
            if (from != null && o.getWorld().equals(from.getWorld())) {
                double d = o.getLocation().distanceSquared(from);
                if (d < bestD) {
                    bestD = d;
                    best = o;
                }
            }
        }
        return best != null ? best : anyOther;
    }

    /** Puts the items into the player's inventory (overflow drops at his feet). */
    void give(Player p, List<ItemStack> items) {
        Artifacts art = plugin.artifacts();
        for (ItemStack s : items) {
            if (art.isTrident(s) && plugin.cfg().autoChoose
                    && Bukkit.getPluginManager().getPlugin("NeptunesTrident") != null) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "choosetrident " + p.getName());
            }
            Map<Integer, ItemStack> left = p.getInventory().addItem(s.clone());
            for (ItemStack rest : left.values()) p.getWorld().dropItem(p.getLocation(), rest);
            if (art.isTotem(s)) {
                p.sendMessage(Component.text("The Totem of Life has chosen you.", NamedTextColor.GREEN));
            } else if (art.isTrident(s)) {
                p.sendMessage(Component.text("Neptune's Trident has returned to your hand.", NamedTextColor.AQUA));
            }
        }
    }

    void addPending(UUID id, List<ItemStack> items) {
        pending.computeIfAbsent(id, k -> new ArrayList<>()).addAll(items);
        save();
    }

    /** Called on respawn / join: hands over anything waiting for this player. */
    void deliverPending(Player p) {
        List<ItemStack> list = pending.remove(p.getUniqueId());
        if (list == null || list.isEmpty()) return;
        save();
        give(p, list);
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = y.getConfigurationSection("pending");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                List<ItemStack> items = new ArrayList<>();
                for (Object o : sec.getList(key, List.of())) {
                    if (o instanceof ItemStack is) items.add(is);
                }
                if (!items.isEmpty()) pending.put(id, items);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, List<ItemStack>> e : pending.entrySet()) {
            y.set("pending." + e.getKey(), e.getValue());
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save pending.yml: " + ex.getMessage());
        }
    }
}
