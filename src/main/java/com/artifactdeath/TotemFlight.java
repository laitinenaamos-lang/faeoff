package com.artifactdeath;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.UUID;

/** The surviving totem: hovers where the player died, then slowly glides to the receiver and enters his inventory. */
final class TotemFlight extends Flight {
    private final ArtifactDeathPlugin plugin;
    private final UUID victimId, creditId;
    private final List<ItemStack> items;
    private final Location pos;
    private ItemDisplay display;
    private UUID targetId;
    private int age = 0;
    private boolean done = false;

    TotemFlight(ArtifactDeathPlugin plugin, UUID victimId, UUID creditId, List<ItemStack> items,
                ItemDisplay existing, Location deathCenter) {
        this.plugin = plugin;
        this.victimId = victimId;
        this.creditId = creditId;
        this.items = items;
        this.pos = deathCenter.clone();
        this.display = existing != null ? existing
                : Fx.spawn(pos, items.get(0).clone(), Color.fromRGB(255, 215, 0), true, 1.0f);
    }

    void begin() {
        plugin.flights().add(this);
        runTaskTimer(plugin, 1L, 1L);
    }

    @Override
    public void run() {
        if (done) return;
        if (display == null || !display.isValid()) {
            toVictim();
            return;
        }
        age++;
        if (age <= plugin.cfg().hoverTicks) {
            Location bob = pos.clone().add(0, Math.sin(age * 0.25) * 0.08, 0);
            display.teleport(bob);
            return;
        }
        Player target = target();
        if (target == null) {
            toVictim();
            return;
        }
        if (!target.getWorld().equals(pos.getWorld())) {
            handOver(target);
            return;
        }
        Location goal = target.getLocation().add(0, 1.0, 0);
        double dist = pos.distance(goal);
        if (dist <= 0.7) {
            handOver(target);
            return;
        }
        double perTick = Math.max(plugin.cfg().glideSpeed, dist / plugin.cfg().glideMaxSeconds) / 20.0;
        Vector step = goal.toVector().subtract(pos.toVector()).normalize().multiply(Math.min(perTick, dist));
        pos.add(step);
        display.teleport(pos);
        Fx.trail(pos, Color.fromRGB(255, 215, 0));
    }

    /** The target is locked once chosen and only re-chosen if he goes offline. */
    private Player target() {
        Player t = targetId == null ? null : plugin.getServer().getPlayer(targetId);
        if (t == null || !t.isOnline()) {
            t = plugin.delivery().resolve(victimId, creditId, pos);
            targetId = t == null ? null : t.getUniqueId();
        }
        return t;
    }

    private void handOver(Player target) {
        finish();
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 1f, 0.8f);
        plugin.delivery().give(target, items);
    }

    private void toVictim() {
        finish();
        plugin.delivery().addPending(victimId, items);
    }

    private void finish() {
        done = true;
        cancel();
        if (display != null && display.isValid()) display.remove();
        plugin.flights().remove(this);
    }

    @Override
    void flushNow() {
        if (done) return;
        Player t = target();
        finish();
        if (t != null) plugin.delivery().give(t, items);
        else plugin.delivery().addPending(victimId, items);
    }
}
