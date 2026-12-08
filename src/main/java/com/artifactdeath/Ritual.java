package com.artifactdeath;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The death ritual of someone who carries the Totem of Life and/or Neptune's Trident and takes a lethal hit.
 * The victim is left at half a heart, frozen in the air, untouchable, until the ritual ends in his death.
 * Everything visual is effect-only: no real explosion, no damage, no fire, no block changes.
 */
final class Ritual extends BukkitRunnable {
    private static final Color[] COLORS = {Color.RED, Color.BLUE, Color.LIME, Color.YELLOW};

    private final ArtifactDeathPlugin plugin;
    private final Cfg cfg;
    private final Player victim;
    private final UUID victimId, creditId;
    private final List<ItemStack> totems, tridents;
    private final boolean hasTotem, hasTrident;
    private final Location anchor;

    // schedule, in ticks
    private final int outEnd, spinEnd, collapseEnd, b0, b1, b2, b3, finale, endTick;

    private final ItemDisplay[] disp = new ItemDisplay[4];
    private ItemDisplay hover;
    private double phi = 0.0;
    private int t = 0;
    private boolean finishing = false;

    Ritual(ArtifactDeathPlugin plugin, Player victim, UUID creditId, List<ItemStack> totems, List<ItemStack> tridents) {
        this.plugin = plugin;
        this.cfg = plugin.cfg();
        this.victim = victim;
        this.victimId = victim.getUniqueId();
        this.creditId = creditId;
        this.totems = totems;
        this.tridents = tridents;
        this.hasTotem = !totems.isEmpty();
        this.hasTrident = !tridents.isEmpty();
        this.anchor = victim.getLocation().clone();

        int fly = (int) Math.ceil(cfg.radius / cfg.ripSpeed * 20.0);
        outEnd = 3 * cfg.ripInterval + fly;
        spinEnd = outEnd + cfg.spinTicks;
        collapseEnd = spinEnd + cfg.collapseTicks;
        b0 = hasTotem ? collapseEnd + cfg.pauseAfterTotem : 0;
        b1 = b0 + cfg.gap1;
        b2 = b1 + cfg.gap2;
        b3 = b2 + cfg.gap3;
        finale = b3 + cfg.finaleDelay;
        endTick = hasTrident ? finale : collapseEnd;
    }

    boolean isFinishing() {
        return finishing;
    }

    /** Freezes the victim at half a heart and starts the animation. */
    void begin() {
        victim.closeInventory();
        victim.leaveVehicle();
        victim.setGravity(false);
        victim.setSprinting(false);
        victim.setHealth(1.0);
        runTaskTimer(plugin, 0L, 1L);
    }

    @Override
    public void run() {
        if (finishing) return;
        if (!victim.isOnline()) {
            finishNow();
            return;
        }
        pin();
        if (hasTotem && t <= collapseEnd) totemTick();
        if (hasTrident) tridentTick();
        if (t >= endTick) {
            finishNow();
            return;
        }
        t++;
    }

    /** Frozen in air and time: no movement, no gravity, health pinned to half a heart. */
    private void pin() {
        victim.setVelocity(new Vector(0, 0, 0));
        victim.setFallDistance(0f);
        victim.setFireTicks(0);
        Location l = victim.getLocation();
        if (!l.getWorld().equals(anchor.getWorld()) || l.distanceSquared(anchor) > 0.01) {
            Location back = anchor.clone();
            back.setYaw(l.getYaw());
            back.setPitch(l.getPitch());
            victim.teleport(back);
        }
        if (victim.getHealth() != 1.0) victim.setHealth(1.0);
    }

    private Location center() {
        return anchor.clone().add(0, 1.0, 0);
    }

    // ---------------------------------------------------------------- totem part

    private void totemTick() {
        double r = cfg.radius;
        if (t <= outEnd) {
            for (int i = 0; i < 4; i++) {
                int s = i * cfg.ripInterval;
                if (t == s) {
                    disp[i] = Fx.spawn(center(), totems.get(0).clone(), COLORS[i], true, 1.0f);
                    Fx.pop(center());
                }
                if (t >= s && disp[i] != null) {
                    double d = Math.min(r, cfg.ripSpeed * (t - s) / 20.0);
                    place(i, d);
                }
            }
        } else if (t <= spinEnd) {
            double p = (double) (t - outEnd) / cfg.spinTicks;
            double v = cfg.maxOrbitSpeed * p;
            phi += v / r / 20.0;
            for (int i = 0; i < 4; i++) place(i, r);
        } else if (t < collapseEnd) {
            double p = (double) (t - spinEnd) / cfg.collapseTicks;
            double radius = r - (r - cfg.minRadius) * p * p;
            double w0 = cfg.maxOrbitSpeed / r;
            double w = w0 + (cfg.collapseMaxOmega - w0) * p;
            phi += w / 20.0;
            for (int i = 0; i < 4; i++) place(i, radius);
        } else if (t == collapseEnd) {
            explode();
        }
    }

    private void place(int i, double dist) {
        if (disp[i] == null || !disp[i].isValid()) return;
        double a = i * (Math.PI / 2.0) + phi;
        Location c = center().add(Math.cos(a) * dist, 0, Math.sin(a) * dist);
        disp[i].teleport(c);
        Fx.trail(c, COLORS[i]);
    }

    /** Visual only - a particle explosion and sound, no real explosion. */
    private void explode() {
        for (int i = 0; i < 4; i++) {
            if (disp[i] != null && disp[i].isValid()) disp[i].remove();
            disp[i] = null;
        }
        Location c = center();
        c.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, c, 1);
        c.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, c, 120, 0.6, 0.8, 0.6, 0.6);
        c.getWorld().playSound(c, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 4.0f, 1.0f);
        hover = Fx.spawn(c, totems.get(0).clone(), Color.fromRGB(255, 215, 0), true, 1.0f);
    }

    // ---------------------------------------------------------------- trident part

    private void tridentTick() {
        if (t == b0 || t == b1 || t == b2 || t == b3) {
            anchor.getWorld().strikeLightningEffect(center());
        } else if (t == finale) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            for (int i = 0; i < cfg.finaleBolts; i++) {
                Location l = center().add((rnd.nextDouble() - 0.5) * 2.0, -1.0, (rnd.nextDouble() - 0.5) * 2.0);
                anchor.getWorld().strikeLightningEffect(l);
            }
        }
    }

    // ---------------------------------------------------------------- the end

    /** Ends the ritual immediately (also used when the victim quits or the server stops). */
    void finishNow() {
        if (finishing) return;
        finishing = true;
        cancel();
        for (ItemDisplay d : disp) {
            if (d != null && d.isValid()) d.remove();
        }
        Location deathCenter = victim.isOnline() ? victim.getLocation().add(0, 1.0, 0) : center();

        victim.setGravity(true);
        if (victim.isOnline()) {
            victim.removePotionEffect(PotionEffectType.RESISTANCE);
            victim.setAbsorptionAmount(0.0);
            Player killer = creditId == null ? null : plugin.getServer().getPlayer(creditId);
            // damage(..., killer) keeps the kill credit for the other plugins (reputation, lives, ...)
            if (killer != null && killer.isOnline() && !killer.equals(victim)) victim.damage(1000.0, killer);
            else victim.damage(1000.0);
            if (!victim.isDead()) victim.setHealth(0.0);
        }
        plugin.rituals().remove(victimId);

        if (hasTotem) new TotemFlight(plugin, victimId, creditId, totems, hover, deathCenter).begin();
        else if (hover != null && hover.isValid()) hover.remove();
        if (hasTrident) new TridentFlight(plugin, victimId, creditId, tridents, deathCenter).begin();
    }
}
