package com.artifactdeath;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Registry of the rituals currently running (thread-safe: chat events are async). */
final class Rituals {
    private final ArtifactDeathPlugin plugin;
    private final Map<UUID, Ritual> active = new ConcurrentHashMap<>();

    Rituals(ArtifactDeathPlugin plugin) {
        this.plugin = plugin;
    }

    Ritual get(Player p) {
        return active.get(p.getUniqueId());
    }

    boolean isFrozen(UUID id) {
        return active.containsKey(id);
    }

    void remove(UUID id) {
        active.remove(id);
    }

    void start(Player p, UUID creditId, boolean totem, boolean trident) {
        Artifacts art = plugin.artifacts();
        List<ItemStack> totems = totem ? art.strip(p, true) : new ArrayList<>();
        List<ItemStack> tridents = trident ? art.strip(p, false) : new ArrayList<>();
        if (totems.isEmpty() && tridents.isEmpty()) return;
        Ritual r = new Ritual(plugin, p, creditId, totems, tridents);
        active.put(p.getUniqueId(), r);
        r.begin();
    }

    void finishAllNow() {
        for (Ritual r : new ArrayList<>(active.values())) r.finishNow();
    }
}
