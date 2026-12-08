package com.artifactdeath;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

final class DeathListener implements Listener {
    private final ArtifactDeathPlugin plugin;

    DeathListener(ArtifactDeathPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * A lethal hit on someone who carries an artifact is cancelled and turned into the ritual.
     * Skipped when he holds a usable totem in his hand (normal pop handles it).
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;

        Ritual running = plugin.rituals().get(p);
        if (running != null) {
            // frozen: nothing can hurt him until the ritual itself delivers the final blow
            if (!running.isFinishing()) e.setCancelled(true);
            return;
        }
        if (e.isCancelled()) return;
        if (e.getFinalDamage() < p.getHealth() + p.getAbsorptionAmount()) return;
        if (plugin.artifacts().holdsUsableTotem(p)) return;

        boolean totem = plugin.artifacts().hasTotem(p);
        boolean trident = plugin.artifacts().hasTrident(p);
        if (!totem && !trident) return;

        e.setCancelled(true);
        plugin.rituals().start(p, creditOf(e, p), totem, trident);
    }

    /** Who gets the kill credit: a player attacker (also via projectile / pet), else Bukkit's last-killer. */
    private UUID creditOf(EntityDamageEvent e, Player victim) {
        if (e instanceof EntityDamageByEntityEvent be) {
            Entity src = be.getDamager();
            if (src instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) src = shooter;
            if (src instanceof Tameable pet && pet.getOwner() instanceof Player owner) src = owner;
            if (src instanceof Player pl && !pl.equals(victim)) return pl.getUniqueId();
        }
        Player k = victim.getKiller();
        if (k != null && !k.equals(victim)) return k.getUniqueId();
        return null;
    }

    /**
     * Safety net, runs before TotemOfLife (LOW), NeptunesTrident (HIGH) and TotemOfHolding (HIGH):
     * if an artifact is still on a dying player (death without a damage event, e.g. /kill) it is pulled out of
     * the drops and the inventory, so it can never end up in a totem or survive keep-inventory.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Artifacts art = plugin.artifacts();

        List<ItemStack> fromDrops = new ArrayList<>();
        Iterator<ItemStack> it = e.getDrops().iterator();
        while (it.hasNext()) {
            ItemStack s = it.next();
            if (art.isTotem(s) || art.isTrident(s)) {
                fromDrops.add(s.clone());
                it.remove();
            }
        }
        List<ItemStack> totems = art.strip(p, true);
        List<ItemStack> tridents = art.strip(p, false);
        if (totems.isEmpty() && tridents.isEmpty() && !fromDrops.isEmpty()) {
            for (ItemStack s : fromDrops) (art.isTotem(s) ? totems : tridents).add(s);
        }
        if (totems.isEmpty() && tridents.isEmpty()) return;

        UUID credit = p.getKiller() != null ? p.getKiller().getUniqueId() : null;
        Location center = p.getLocation().add(0, 1.0, 0);
        if (plugin.cfg().fallbackAnimations) {
            if (!totems.isEmpty()) new TotemFlight(plugin, p.getUniqueId(), credit, totems, null, center).begin();
            if (!tridents.isEmpty()) new TridentFlight(plugin, p.getUniqueId(), credit, tridents, center).begin();
        } else {
            Player target = plugin.delivery().resolve(p.getUniqueId(), credit, center);
            List<ItemStack> all = new ArrayList<>(totems);
            all.addAll(tridents);
            if (target != null) plugin.delivery().give(target, all);
            else plugin.delivery().addPending(p.getUniqueId(), all);
        }
    }

    /** Quitting during the ritual does not skip it: it ends instantly (he dies, the artifacts move on). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Ritual r = plugin.rituals().get(e.getPlayer());
        if (r != null) r.finishNow();
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) plugin.delivery().deliverPending(p);
        }, 2L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !p.isDead()) plugin.delivery().deliverPending(p);
        }, 40L);
    }
}
