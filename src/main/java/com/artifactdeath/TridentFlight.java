package com.artifactdeath;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.UUID;

/**
 * Neptune's Trident after its holder died: flies straight up, re-appears high above a spot 3 blocks
 * in front of the receiver, falls straight down onto it, then returns to his inventory like a loyalty trident.
 */
final class TridentFlight extends Flight {
    private enum Stage { RISE, HOLD, FALL, EMBED, RETURN }

    private static final float SCALE = 1.6f;
    private static final Color GLOW = Color.AQUA;

    private final ArtifactDeathPlugin plugin;
    private final UUID victimId, creditId;
    private final List<ItemStack> items;
    private final Location pos;
    private final double riseTop;
    private ItemDisplay display;
    private Stage stage = Stage.RISE;
    private int ticks = 0;
    private UUID targetId;
    private Location impact;
    private boolean done = false;

    TridentFlight(ArtifactDeathPlugin plugin, UUID victimId, UUID creditId, List<ItemStack> items, Location deathCenter) {
        this.plugin = plugin;
        this.victimId = victimId;
        this.creditId = creditId;
        this.items = items;
        this.pos = deathCenter.clone();
        this.riseTop = Math.min(deathCenter.getY() + plugin.cfg().riseBlocks, deathCenter.getWorld().getMaxHeight() - 1);
        this.display = Fx.spawn(pos, items.get(0).clone(), GLOW, false, SCALE);
        Fx.orient(display, 0, 1, 0, SCALE);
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
        ticks++;
        switch (stage) {
            case RISE -> {
                pos.add(0, 0.9, 0);
                if (pos.getY() >= riseTop) {
                    pos.setY(riseTop);
                    stage = Stage.HOLD;
                    ticks = 0;
                }
                display.teleport(pos);
                Fx.trail(pos, Color.AQUA);
            }
            case HOLD -> {
                if (ticks < 10) return;
                Player t = target();
                if (t == null) {
                    toVictim();
                    return;
                }
                // 3 blocks in front of the receiver (horizontal), at his feet height.
                Vector facing = t.getLocation().getDirection().setY(0);
                if (facing.lengthSquared() < 1.0e-6) facing = new Vector(0, 0, 1);
                impact = t.getLocation().add(facing.normalize().multiply(3.0));
                Location start = impact.clone().add(0, plugin.cfg().fallHeight, 0);
                start.setY(Math.min(start.getY(), impact.getWorld().getMaxHeight() - 1));
                pos.setWorld(start.getWorld());
                pos.setX(start.getX());
                pos.setY(start.getY());
                pos.setZ(start.getZ());
                display.setTeleportDuration(0);
                display.teleport(pos);
                display.setTeleportDuration(2);
                Fx.orient(display, 0, -1, 0, SCALE);
                stage = Stage.FALL;
                ticks = 0;
            }
            case FALL -> {
                pos.add(0, -1.3, 0);
                if (pos.getY() <= impact.getY()) {
                    pos.setY(impact.getY());
                    display.teleport(pos);
                    pos.getWorld().playSound(pos, Sound.ITEM_TRIDENT_THUNDER, SoundCategory.PLAYERS, 1.2f, 1.0f);
                    pos.getWorld().spawnParticle(Particle.CRIT, pos, 40, 0.4, 0.2, 0.4, 0.5);
                    stage = Stage.EMBED;
                    ticks = 0;
                } else {
                    display.teleport(pos);
                    Fx.trail(pos, Color.AQUA);
                }
            }
            case EMBED -> {
                if (ticks < 14) return;
                Player t = target();
                if (t == null) {
                    toVictim();
                    return;
                }
                t.getWorld().playSound(pos, Sound.ITEM_TRIDENT_RETURN, SoundCategory.PLAYERS, 1.2f, 1.0f);
                stage = Stage.RETURN;
                ticks = 0;
            }
            case RETURN -> {
                Player t = target();
                if (t == null) {
                    toVictim();
                    return;
                }
                if (!t.getWorld().equals(pos.getWorld())) {
                    handOver(t);
                    return;
                }
                Location goal = t.getLocation().add(0, 1.0, 0);
                double dist = pos.distance(goal);
                if (dist <= 0.9) {
                    handOver(t);
                    return;
                }
                double speed = Math.min(0.6 + 0.08 * ticks, 2.5);
                Vector dir = goal.toVector().subtract(pos.toVector()).normalize();
                pos.add(dir.clone().multiply(Math.min(speed, dist)));
                Fx.orient(display, dir.getX(), dir.getY(), dir.getZ(), SCALE);
                display.teleport(pos);
                Fx.trail(pos, Color.AQUA);
            }
        }
    }

    private Player target() {
        Player t = targetId == null ? null : plugin.getServer().getPlayer(targetId);
        if (t == null || !t.isOnline()) {
            t = plugin.delivery().resolve(victimId, creditId, pos);
            targetId = t == null ? null : t.getUniqueId();
        }
        return t;
    }

    private void handOver(Player t) {
        finish();
        t.getWorld().playSound(t.getLocation(), Sound.ITEM_TRIDENT_RETURN, SoundCategory.PLAYERS, 0.8f, 1.4f);
        plugin.delivery().give(t, items);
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
