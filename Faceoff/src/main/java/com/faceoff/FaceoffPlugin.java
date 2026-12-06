package com.faceoff;

import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Faceoff - friendly / instapop 1v1 duels.
 *
 * Phases: PREP (private beacons) -> COUNTDOWN (15s, locked in place) -> FIGHT (border, music, isolation).
 */
public final class FaceoffPlugin extends JavaPlugin implements Listener, TabExecutor {

    // ---------------------------------------------------------------- settings
    static final double RANGE = 25.0;
    static final int COUNTDOWN_SECONDS = 15;
    static final double RING_RADIUS = 40.0;
    static final double WALL_WARN = 8.0;
    static final double READY_RADIUS = 2.0;
    static final int BEACON_OFFSET = 20;
    static final int BEACON_DEPTH = 10;
    static final long COMBAT_MS = 30_000L;
    static final long WARP_BLOCK_MS = 180_000L;
    static final long REQUEST_MS = 60_000L;
    static final long PREP_TIMEOUT_MS = 600_000L;
    static final long MUSIC_MS = 361_600L; // length of faceoff.ogg
    static final double MUSIC_VOLUME = 2.5f; // 16 * 2.5 = 40 block audible range
    static final String COMBAT_KEY = "combatsystem_combat_until";
    static final String MUSIC_SOUND = "faceoff:music";

    enum Phase { PREP, COUNTDOWN, FIGHT }

    record BlockKey(UUID world, int x, int y, int z) { }

    record Request(UUID from, UUID to, boolean instapop, long expires) { }

    static final class Structure {
        final UUID owner;
        Location beacon;
        final LinkedHashMap<BlockKey, BlockState> saved = new LinkedHashMap<>();

        Structure(UUID owner) {
            this.owner = owner;
        }
    }

    static final class Session {
        final UUID a;
        final UUID b;
        final String nameA;
        final String nameB;
        final boolean instapop;
        final Location center;
        final long created = System.currentTimeMillis();
        Phase phase = Phase.PREP;
        boolean ended = false;
        long phaseStart;
        int lastShown = 999;
        final Map<UUID, Structure> structures = new HashMap<>();
        final Map<UUID, Location> locks = new HashMap<>();
        final Set<UUID> ready = new HashSet<>();
        final Map<UUID, Boolean> wasGlowing = new HashMap<>();
        final Map<UUID, Long> musicNext = new HashMap<>();
        final Set<UUID> witherApplied = new HashSet<>();
        final Map<UUID, List<ItemStack>> savedLoot = new HashMap<>();

        Session(Player a, Player b, boolean instapop, Location center) {
            this.a = a.getUniqueId();
            this.b = b.getUniqueId();
            this.nameA = a.getName();
            this.nameB = b.getName();
            this.instapop = instapop;
            this.center = center;
        }

        UUID other(UUID id) {
            return id.equals(a) ? b : a;
        }

        String nameOf(UUID id) {
            return id.equals(a) ? nameA : nameB;
        }
    }

    // ------------------------------------------------------------------ state
    private final Map<UUID, Request> pending = new HashMap<>();   // keyed by target
    private final Map<UUID, Session> sessions = new HashMap<>();  // keyed by each fighter
    private final Map<UUID, Long> invuln = new HashMap<>();
    private final Map<UUID, Long> fakeCombat = new HashMap<>();   // combat + warp block
    private final Set<BlockKey> protectedBlocks = new HashSet<>();
    private int tickCount = 0;

    // CombatSystem (reflection, optional)
    private Object csManager;
    private Method csHit;
    private Method csClear;

    // -------------------------------------------------------------- lifecycle
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        for (String name : new String[]{"faceoff_friendly", "faceoff_instapop", "faceoff"}) {
            if (getCommand(name) != null) {
                getCommand(name).setExecutor(this);
                getCommand(name).setTabCompleter(this);
            }
        }
        getDataFolder().mkdirs();
        recover();
        initCombat();
        new BukkitRunnable() {
            @Override
            public void run() {
                tickCount++;
                long now = System.currentTimeMillis();
                for (Session s : distinct()) {
                    try {
                        tickSession(s, now);
                    } catch (Throwable t) {
                        getLogger().log(Level.SEVERE, "Faceoff tick failed, cancelling the faceoff", t);
                        try {
                            cancelSession(s, Component.text("The faceoff was cancelled because of an error.", NamedTextColor.RED));
                        } catch (Throwable ignored) {
                            // nothing more we can do
                        }
                    }
                }
                tickFakeCombat(now);
                if (tickCount % 20 == 0) {
                    pending.values().removeIf(r -> r.expires() < now);
                }
            }
        }.runTaskTimer(this, 5L, 5L);
    }

    @Override
    public void onDisable() {
        for (Session s : distinct()) {
            teardown(s);
        }
        for (UUID id : new ArrayList<>(fakeCombat.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.removeMetadata(COMBAT_KEY, this);
            }
        }
        fakeCombat.clear();
    }

    private Collection<Session> distinct() {
        return new LinkedHashSet<>(sessions.values());
    }

    private void initCombat() {
        try {
            Plugin cs = getServer().getPluginManager().getPlugin("CombatSystem");
            if (cs == null) {
                getLogger().warning("CombatSystem not found - using metadata only for combat state.");
                return;
            }
            Field f = cs.getClass().getDeclaredField("combat");
            f.setAccessible(true);
            csManager = f.get(cs);
            csHit = csManager.getClass().getMethod("registerHit", Player.class);
            csClear = csManager.getClass().getMethod("clear", Player.class);
        } catch (Throwable t) {
            csManager = null;
            getLogger().warning("Could not hook CombatSystem (" + t + ") - using metadata only.");
        }
    }

    // ---------------------------------------------------------------- helpers
    private static Component text(String s, NamedTextColor c) {
        return Component.text(s, c);
    }

    private static Component link(String cmd, NamedTextColor col) {
        return Component.text(cmd, col, TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand(cmd));
    }

    private static double hdist(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private boolean isHiddenFrom(Player viewer, Player t) {
        return t.isInvisible()
                || t.hasPotionEffect(PotionEffectType.INVISIBILITY)
                || !viewer.canSee(t)
                || t.hasMetadata("vanished")
                || t.getGameMode() == GameMode.SPECTATOR;
    }

    private static boolean near(Player a, Player b) {
        return a.getWorld().equals(b.getWorld()) && a.getLocation().distanceSquared(b.getLocation()) <= RANGE * RANGE;
    }

    private Player playerSource(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    private boolean inFight(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return s != null && s.phase == Phase.FIGHT;
    }

    // --------------------------------------------------------------- commands
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        String n = cmd.getName().toLowerCase();
        if (n.equals("faceoff_friendly") || n.equals("faceoff_instapop")) {
            sendRequest(p, args, n.equals("faceoff_instapop"));
            return true;
        }
        if (args.length != 1) {
            p.sendMessage(text("Usage: /faceoff <accept|deny|ready>", NamedTextColor.RED));
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "accept" -> accept(p);
            case "deny" -> deny(p);
            case "ready" -> ready(p);
            default -> p.sendMessage(text("Usage: /faceoff <accept|deny|ready>", NamedTextColor.RED));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!(sender instanceof Player p) || args.length != 1) {
            return out;
        }
        String n = cmd.getName().toLowerCase();
        String prefix = args[0].toLowerCase();
        if (n.equals("faceoff")) {
            for (String s : new String[]{"accept", "deny", "ready"}) {
                if (s.startsWith(prefix)) {
                    out.add(s);
                }
            }
            return out;
        }
        for (Player t : Bukkit.getOnlinePlayers()) {
            if (t.equals(p) || !near(p, t) || isHiddenFrom(p, t)) {
                continue;
            }
            if (t.getName().toLowerCase().startsWith(prefix)) {
                out.add(t.getName());
            }
        }
        return out;
    }

    private void sendRequest(Player p, String[] args, boolean instapop) {
        if (args.length != 1) {
            p.sendMessage(text("Usage: /" + (instapop ? "faceoff_instapop" : "faceoff_friendly") + " <player>", NamedTextColor.RED));
            return;
        }
        Player t = Bukkit.getPlayerExact(args[0]);
        if (t == null) {
            p.sendMessage(text("Player not found.", NamedTextColor.RED));
            return;
        }
        if (t.equals(p)) {
            p.sendMessage(text("You can't faceoff yourself.", NamedTextColor.RED));
            return;
        }
        if (sessions.containsKey(p.getUniqueId())) {
            p.sendMessage(text("You are already in a faceoff.", NamedTextColor.RED));
            return;
        }
        if (!near(p, t)) {
            p.sendMessage(text(t.getName() + " is too far", NamedTextColor.RED));
            return;
        }
        if (sessions.containsKey(t.getUniqueId())) {
            p.sendMessage(text(t.getName() + " is already in a faceoff.", NamedTextColor.RED));
            return;
        }
        pending.put(t.getUniqueId(), new Request(p.getUniqueId(), t.getUniqueId(), instapop, System.currentTimeMillis() + REQUEST_MS));
        p.sendMessage(text("Faceoff request sent to " + t.getName() + ".", NamedTextColor.GREEN));

        Component msg;
        if (!instapop) {
            msg = Component.text("", NamedTextColor.AQUA)
                    .append(Component.text(p.getName(), NamedTextColor.WHITE))
                    .append(Component.text(" has sent a faceoff request to you, artifacts, items or lives will NOT be lost during a faceoff as it is a FRIENDLY faceoff. Do "))
                    .append(link("/faceoff accept", NamedTextColor.GREEN))
                    .append(Component.text(" if you wish to continue, or "))
                    .append(link("/faceoff deny", NamedTextColor.RED))
                    .append(Component.text(" if you wish to deny the request."));
        } else {
            msg = Component.text("", NamedTextColor.RED)
                    .append(Component.text(p.getName(), NamedTextColor.WHITE))
                    .append(Component.text(" has sent a faceoff request to you, artifacts, items or lives ARE ABLE to be LOST, your totem will be an instapop, and warping back will be disabled for 3 minutes. This is NOT a friendly faceoff. Do "))
                    .append(link("/faceoff accept", NamedTextColor.GREEN))
                    .append(Component.text(" if you wish to continue, or "))
                    .append(link("/faceoff deny", NamedTextColor.GOLD))
                    .append(Component.text(" if you wish to deny the request."));
        }
        t.sendMessage(msg);
    }

    private void accept(Player p) {
        if (sessions.containsKey(p.getUniqueId())) {
            p.sendMessage(text("You are already in a faceoff.", NamedTextColor.RED));
            return;
        }
        Request r = pending.remove(p.getUniqueId());
        if (r == null || r.expires() < System.currentTimeMillis()) {
            p.sendMessage(text("You have no pending faceoff request.", NamedTextColor.RED));
            return;
        }
        Player from = Bukkit.getPlayer(r.from());
        if (from == null || !from.isOnline()) {
            p.sendMessage(text("That player is no longer online.", NamedTextColor.RED));
            return;
        }
        if (sessions.containsKey(from.getUniqueId())) {
            p.sendMessage(text(from.getName() + " is already in a faceoff.", NamedTextColor.RED));
            return;
        }
        if (!near(p, from)) {
            p.sendMessage(text(from.getName() + " is too far", NamedTextColor.RED));
            return;
        }
        if (p.getWorld().getEnvironment() != World.Environment.NORMAL) {
            p.sendMessage(text("Faceoffs can only be started in the overworld.", NamedTextColor.RED));
            return;
        }
        startPrep(from, p, r.instapop());
    }

    private void deny(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s != null) {
            if (s.phase == Phase.PREP) {
                cancelSession(s, text(p.getName() + " cancelled the faceoff.", NamedTextColor.RED));
            } else {
                p.sendMessage(text("You can't cancel a faceoff that has already begun.", NamedTextColor.RED));
            }
            return;
        }
        Request r = pending.remove(p.getUniqueId());
        if (r == null) {
            p.sendMessage(text("You have no pending faceoff request.", NamedTextColor.RED));
            return;
        }
        p.sendMessage(text("Faceoff request denied.", NamedTextColor.RED));
        Player from = Bukkit.getPlayer(r.from());
        if (from != null) {
            from.sendMessage(text(p.getName() + " denied your faceoff request.", NamedTextColor.RED));
        }
    }

    private void ready(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null || s.phase != Phase.PREP) {
            p.sendMessage(text("You aren't preparing for a faceoff.", NamedTextColor.RED));
            return;
        }
        Structure st = s.structures.get(p.getUniqueId());
        if (st == null || hdist(p.getLocation(), st.beacon) > READY_RADIUS) {
            p.sendMessage(text("You must be within 2 blocks of your preparation point's beam to ready up.", NamedTextColor.RED));
            return;
        }
        if (!s.ready.add(p.getUniqueId())) {
            p.sendMessage(text("You are already ready.", NamedTextColor.YELLOW));
            return;
        }
        p.sendMessage(text("You are ready. Waiting for your opponent...", NamedTextColor.GREEN));
        Player o = Bukkit.getPlayer(s.other(p.getUniqueId()));
        if (o != null && s.ready.size() < 2) {
            o.sendMessage(text(p.getName() + " is ready.", NamedTextColor.GREEN));
        }
        if (s.ready.size() == 2) {
            beginCountdown(s);
        }
    }

    // ---------------------------------------------------------------- phase 2
    private void startPrep(Player from, Player to, boolean instapop) {
        Location center = to.getLocation().clone();
        World w = center.getWorld();
        int cx = center.getBlockX();
        int cz = center.getBlockZ();
        Session s = new Session(from, to, instapop, center);
        sessions.put(s.a, s);
        sessions.put(s.b, s);
        try {
            s.structures.put(s.a, build(from, w, cx - BEACON_OFFSET, cz));
            s.structures.put(s.b, build(to, w, cx + BEACON_OFFSET, cz));
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "Failed to build faceoff prep points", t);
            cancelSession(s, text("The faceoff could not be set up.", NamedTextColor.RED));
            return;
        }
        persist();
        hideStructures(s);
        for (Player p : new Player[]{from, to}) {
            Structure st = s.structures.get(p.getUniqueId());
            p.sendMessage(text("Go to your preparation point and do /faceoff ready to ready up", NamedTextColor.GREEN));
            p.sendMessage(text("Your preparation point is at X " + st.beacon.getBlockX() + ", Z " + st.beacon.getBlockZ() + ".", NamedTextColor.GRAY));
        }
    }

    private Structure build(Player owner, World w, int bx, int bz) {
        Structure st = new Structure(owner.getUniqueId());
        int surface = w.getHighestBlockYAt(bx, bz);
        int by = Math.max(w.getMinHeight() + 2, surface - BEACON_DEPTH);
        st.beacon = new Location(w, bx + 0.5, by, bz + 0.5);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                replace(st, w.getBlockAt(bx + dx, by - 1, bz + dz), Material.NETHERITE_BLOCK);
            }
        }
        replace(st, w.getBlockAt(bx, by, bz), Material.BEACON);
        replace(st, w.getBlockAt(bx, by + 1, bz), Material.LIME_STAINED_GLASS);
        for (int y = by + 2; y < w.getMaxHeight(); y++) {
            Block b = w.getBlockAt(bx, y, bz);
            Material m = b.getType();
            if (m.isOccluding() || m == Material.BEDROCK) {
                replace(st, b, Material.LIME_STAINED_GLASS);
            }
        }
        return st;
    }

    private void replace(Structure st, Block b, Material m) {
        BlockKey k = new BlockKey(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
        if (!st.saved.containsKey(k)) {
            st.saved.put(k, b.getState());
        }
        protectedBlocks.add(k);
        b.setType(m, false);
    }

    /** Everybody except the owner is shown the original blocks again. */
    private void hideStructures(Session s) {
        for (Structure st : s.structures.values()) {
            for (Player v : st.beacon.getWorld().getPlayers()) {
                if (v.getUniqueId().equals(st.owner)) {
                    continue;
                }
                double dx = v.getLocation().getX() - st.beacon.getX();
                double dz = v.getLocation().getZ() - st.beacon.getZ();
                if (dx * dx + dz * dz > 160.0 * 160.0) {
                    continue;
                }
                for (BlockState bs : st.saved.values()) {
                    v.sendBlockChange(bs.getLocation(), bs.getBlockData());
                }
            }
        }
    }

    private void restoreStructures(Session s) {
        for (Structure st : s.structures.values()) {
            List<Map.Entry<BlockKey, BlockState>> es = new ArrayList<>(st.saved.entrySet());
            Collections.reverse(es);
            for (Map.Entry<BlockKey, BlockState> e : es) {
                e.getValue().update(true, false);
                protectedBlocks.remove(e.getKey());
            }
            st.saved.clear();
        }
        s.structures.clear();
        persist();
    }

    // -------------------------------------------------------------- countdown
    private void beginCountdown(Session s) {
        for (Map.Entry<UUID, Structure> e : s.structures.entrySet()) {
            s.locks.put(e.getKey(), e.getValue().beacon.clone());
        }
        restoreStructures(s); // phase 2 is over: the world goes back to normal
        s.phase = Phase.COUNTDOWN;
        s.phaseStart = System.currentTimeMillis();
        s.lastShown = 999;
        long until = s.phaseStart + COMBAT_MS;
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                setCombat(p, until);
            }
        }
    }

    private void showCount(Session s, int n) {
        Title title = Title.title(
                Component.text(String.valueOf(n), NamedTextColor.WHITE, TextDecoration.BOLD),
                Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ZERO));
        float pitch = n <= 3 ? 2.0f : (n <= 10 ? 1.5f : 1.0f);
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.showTitle(title);
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, pitch);
            }
        }
    }

    // ------------------------------------------------------------------ fight
    private void startFight(Session s) {
        s.phase = Phase.FIGHT;
        long until = System.currentTimeMillis() + COMBAT_MS;
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player f = Bukkit.getPlayer(id);
            if (f == null) {
                continue;
            }
            setCombat(f, until);
            s.wasGlowing.put(id, f.isGlowing());
            f.setGlowing(true);
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(s.a) && !other.getUniqueId().equals(s.b)) {
                    f.hidePlayer(this, other);
                }
            }
            f.playSound(f.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
        }
    }

    private void tickSession(Session s, long now) {
        if (s.ended) {
            return;
        }
        switch (s.phase) {
            case PREP -> {
                if (now - s.created > PREP_TIMEOUT_MS) {
                    cancelSession(s, text("The faceoff was cancelled because preparation took too long.", NamedTextColor.RED));
                    return;
                }
                if (tickCount % 2 == 0) {
                    hideStructures(s);
                }
            }
            case COUNTDOWN -> {
                int remaining = COUNTDOWN_SECONDS - (int) ((now - s.phaseStart) / 1000L);
                if (remaining != s.lastShown) {
                    s.lastShown = remaining;
                    if (remaining <= 0) {
                        startFight(s);
                    } else {
                        showCount(s, remaining);
                    }
                }
                upkeepCombat(s, now);
            }
            case FIGHT -> {
                for (UUID id : new UUID[]{s.a, s.b}) {
                    Player f = Bukkit.getPlayer(id);
                    if (f == null || !f.isOnline() || f.isDead()) {
                        continue;
                    }
                    tickBorder(s, f);
                }
                tickMusic(s, now);
                upkeepCombat(s, now);
            }
        }
    }

    private void upkeepCombat(Session s, long now) {
        for (UUID id : new UUID[]{s.a, s.b}) {
            Long until = fakeCombat.get(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null || until == null || until <= now) {
                continue;
            }
            if (csHit != null && csUntil(p) <= now) {
                try {
                    csHit.invoke(csManager, p);
                } catch (Throwable t) {
                    csHit = null;
                }
            }
        }
    }

    private void tickBorder(Session s, Player f) {
        Location c = s.center;
        Location l = f.getLocation();
        double dx = l.getX() - c.getX();
        double dz = l.getZ() - c.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);

        if (d > RING_RADIUS - WALL_WARN) {
            double ang = Math.atan2(dz, dx);
            double pulse = 0.5 + 0.5 * Math.sin(tickCount * 0.6);
            Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(45, 45, 45), (float) (1.0 + pulse * 1.2));
            for (double da = -0.25; da <= 0.25; da += 0.04) {
                double x = c.getX() + Math.cos(ang + da) * RING_RADIUS;
                double z = c.getZ() + Math.sin(ang + da) * RING_RADIUS;
                for (int dy = -2; dy <= 6; dy += 2) {
                    f.spawnParticle(Particle.DUST, x, l.getY() + dy, z, 1, 0, 0, 0, 0, dust);
                }
            }
        }
        if (d > RING_RADIUS) {
            int level = Math.min(3, 1 + (int) ((d - RING_RADIUS) / 10.0));
            f.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 30, level - 1, false, true, true));
            s.witherApplied.add(f.getUniqueId());
        } else if (s.witherApplied.remove(f.getUniqueId())) {
            f.removePotionEffect(PotionEffectType.WITHER);
        }
    }

    private void tickMusic(Session s, long now) {
        World w = s.center.getWorld();
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(s.center) > RING_RADIUS * RING_RADIUS) {
                continue;
            }
            if (s.musicNext.getOrDefault(p.getUniqueId(), 0L) <= now) {
                p.playSound(s.center, MUSIC_SOUND, SoundCategory.RECORDS, (float) MUSIC_VOLUME, 1.0f);
                s.musicNext.put(p.getUniqueId(), now + MUSIC_MS);
            }
        }
    }

    private void stopMusic(Session s) {
        for (UUID id : s.musicNext.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.stopSound(MUSIC_SOUND, SoundCategory.RECORDS);
            }
        }
        s.musicNext.clear();
    }

    // ------------------------------------------------------------ combat state
    private long csUntil(Player p) {
        long best = 0L;
        for (MetadataValue mv : p.getMetadata(COMBAT_KEY)) {
            if (mv.getOwningPlugin() == this) {
                continue;
            }
            try {
                best = Math.max(best, mv.asLong());
            } catch (Throwable ignored) {
                // ignore bad values
            }
        }
        return best;
    }

    private void setCombat(Player p, long until) {
        fakeCombat.merge(p.getUniqueId(), until, Math::max);
        p.setMetadata(COMBAT_KEY, new FixedMetadataValue(this, fakeCombat.get(p.getUniqueId())));
    }

    private void clearCombat(Player p) {
        fakeCombat.remove(p.getUniqueId());
        p.removeMetadata(COMBAT_KEY, this);
        if (csClear != null) {
            try {
                csClear.invoke(csManager, p);
            } catch (Throwable t) {
                csClear = null;
            }
        }
    }

    private void tickFakeCombat(long now) {
        for (Map.Entry<UUID, Long> e : new ArrayList<>(fakeCombat.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (e.getValue() <= now) {
                fakeCombat.remove(e.getKey());
                if (p != null) {
                    p.removeMetadata(COMBAT_KEY, this);
                }
            } else if (p != null) {
                p.setMetadata(COMBAT_KEY, new FixedMetadataValue(this, e.getValue()));
            }
        }
    }

    // -------------------------------------------------------------- ending
    private void teardown(Session s) {
        s.ended = true;
        restoreStructures(s);
        stopMusic(s);
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player f = Bukkit.getPlayer(id);
            if (f != null) {
                for (Player other : Bukkit.getOnlinePlayers()) {
                    f.showPlayer(this, other);
                }
                if (s.wasGlowing.containsKey(id)) {
                    f.setGlowing(s.wasGlowing.get(id));
                }
                if (s.witherApplied.contains(id)) {
                    f.removePotionEffect(PotionEffectType.WITHER);
                }
            }
            sessions.remove(id);
        }
    }

    private void cancelSession(Session s, Component msg) {
        if (s.ended) {
            return;
        }
        teardown(s);
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.sendMessage(msg);
                fakeCombat.remove(id);
                p.removeMetadata(COMBAT_KEY, this);
            }
        }
    }

    /** Ends a fight that actually started. */
    private void finish(Session s, UUID loserId) {
        if (s.ended) {
            return;
        }
        UUID winnerId = s.other(loserId);
        String loserName = s.nameOf(loserId);
        String winnerName = s.nameOf(winnerId);
        teardown(s);
        long now = System.currentTimeMillis();
        Player w = Bukkit.getPlayer(winnerId);
        if (w != null) {
            clearCombat(w);
            invuln.put(winnerId, now + 3000L);
        }
        Component msg = Component.text("", NamedTextColor.DARK_GREEN)
                .append(Component.text(loserName, NamedTextColor.GREEN))
                .append(Component.text(" has been defeated in a faceoff against "))
                .append(Component.text(winnerName, NamedTextColor.GREEN));
        Bukkit.broadcast(msg);
    }

    // ------------------------------------------------------------ persistence
    private File structFile() {
        return new File(getDataFolder(), "structures.txt");
    }

    private void persist() {
        try {
            List<String> lines = new ArrayList<>();
            for (Session s : distinct()) {
                for (Structure st : s.structures.values()) {
                    for (Map.Entry<BlockKey, BlockState> e : st.saved.entrySet()) {
                        BlockKey k = e.getKey();
                        lines.add(k.world() + "|" + k.x() + "|" + k.y() + "|" + k.z() + "|" + e.getValue().getBlockData().getAsString());
                    }
                }
            }
            File f = structFile();
            if (lines.isEmpty()) {
                Files.deleteIfExists(f.toPath());
            } else {
                Files.write(f.toPath(), lines);
            }
        } catch (Exception ex) {
            getLogger().log(Level.WARNING, "Could not write structures.txt", ex);
        }
    }

    /** After a crash, put back any blocks that a prep point replaced. */
    private void recover() {
        File f = structFile();
        if (!f.exists()) {
            return;
        }
        try {
            int n = 0;
            for (String line : Files.readAllLines(f.toPath())) {
                String[] p = line.split("\\|", 5);
                if (p.length < 5) {
                    continue;
                }
                World w = Bukkit.getWorld(UUID.fromString(p[0]));
                if (w == null) {
                    continue;
                }
                w.getBlockAt(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]))
                        .setBlockData(Bukkit.createBlockData(p[4]), false);
                n++;
            }
            Files.deleteIfExists(f.toPath());
            getLogger().info("Restored " + n + " blocks left over from an unfinished faceoff.");
        } catch (Exception ex) {
            getLogger().log(Level.WARNING, "Could not recover structures.txt", ex);
        }
    }

    // ================================================================ events
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player v)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (invuln.getOrDefault(v.getUniqueId(), 0L) > now) {
            e.setCancelled(true);
            return;
        }
        Session s = sessions.get(v.getUniqueId());
        Player att = e instanceof EntityDamageByEntityEvent be ? playerSource(be.getDamager()) : null;
        if (s == null) {
            // a fighter may not hurt people outside the faceoff
            if (att != null && inFight(att)) {
                e.setCancelled(true);
            }
            return;
        }
        if (s.phase == Phase.COUNTDOWN) {
            e.setCancelled(true);
            return;
        }
        if (s.phase != Phase.FIGHT || e.isCancelled()) {
            return;
        }
        if (att != null && !att.getUniqueId().equals(s.other(v.getUniqueId()))) {
            e.setCancelled(true); // nobody but the opponent can hit a fighter
            return;
        }
        if (att != null && att.getUniqueId().equals(s.other(v.getUniqueId()))) {
            // hitting each other extends combat
            long until = now + COMBAT_MS;
            setCombat(v, until);
            setCombat(att, until);
        }
        if (!s.instapop && e.getFinalDamage() >= v.getHealth()) {
            // friendly: nobody actually dies
            e.setCancelled(true);
            restoreLoser(v);
            UUID winnerId = s.other(v.getUniqueId());
            String loserName = s.nameOf(v.getUniqueId());
            finish(s, v.getUniqueId());
            // next tick: send the loser to their bed / spawn and play the kill feedback for the winner
            Bukkit.getScheduler().runTask(this, () -> {
                sendToRespawn(v);
                Player w = Bukkit.getPlayer(winnerId);
                if (w != null) {
                    killFeedback(w, loserName);
                }
            });
        }
    }

    /** Same place a real respawn would use: the bed / respawn anchor, otherwise the world spawn. */
    private void sendToRespawn(Player p) {
        if (!p.isOnline()) {
            return;
        }
        Location l = p.getRespawnLocation();
        if (l == null) {
            l = Bukkit.getWorlds().get(0).getSpawnLocation();
        }
        p.teleport(l);
        p.setFallDistance(0f);
    }

    /** Repeats what the KillFeedback plugin shows for a real kill: sounds, subtitle and chat line. */
    private void killFeedback(Player winner, String loserName) {
        winner.sendTitle("", "\u00a74\u00a7lKilled \u00a7r\u00a7c" + loserName + " \u00a74\u2694", 5, 40, 15);
        String line = "\u00a74\u2620 \u00a7c" + loserName + " \u00a74was killed.";
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(line);
        }
        Plugin kf = getServer().getPluginManager().getPlugin("KillFeedback");
        if (kf == null) {
            return;
        }
        try {
            for (Map<?, ?> m : kf.getConfig().getMapList("sounds")) {
                Object id = m.get("sound");
                if (id == null) {
                    continue;
                }
                float vol = m.get("volume") instanceof Number n ? n.floatValue() : 1.0f;
                float pitch = m.get("pitch") instanceof Number n ? n.floatValue() : 1.0f;
                long delay = m.get("delay") instanceof Number n ? n.longValue() : 0L;
                String key = String.valueOf(id);
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (winner.isOnline()) {
                        winner.playSound(winner.getLocation(), key, SoundCategory.MASTER, vol, pitch);
                    }
                }, Math.max(0L, delay));
            }
        } catch (Throwable t) {
            getLogger().warning("Could not play KillFeedback sounds: " + t);
        }
    }

    private void restoreLoser(Player v) {
        double max = v.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) != null
                ? v.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue() : 20.0;
        v.setHealth(max);
        v.setFoodLevel(20);
        v.setSaturation(20f);
        v.setFireTicks(0);
        v.setFallDistance(0f);
        for (PotionEffect pe : new ArrayList<>(v.getActivePotionEffects())) {
            v.removePotionEffect(pe.getType());
        }
        clearCombat(v);
        invuln.put(v.getUniqueId(), System.currentTimeMillis() + 3000L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeathEarly(PlayerDeathEvent e) {
        Player v = e.getEntity();
        Session s = sessions.get(v.getUniqueId());
        if (s == null || s.phase != Phase.FIGHT) {
            return;
        }
        if (!s.instapop) {
            // fallback (e.g. /kill): behave like keep inventory
            e.setKeepInventory(true);
            e.setKeepLevel(true);
            e.getDrops().clear();
            e.setDroppedExp(0);
            return;
        }
        // Instapop: take the loot before TotemOfHolding (HIGH priority) sees it, so the totem does nothing.
        List<ItemStack> loot = new ArrayList<>();
        for (ItemStack it : e.getDrops()) {
            if (it != null && !it.getType().isAir()) {
                loot.add(it.clone());
            }
        }
        e.getDrops().clear();
        v.getInventory().clear();
        s.savedLoot.put(v.getUniqueId(), loot);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeathLate(PlayerDeathEvent e) {
        Player v = e.getEntity();
        Session s = sessions.get(v.getUniqueId());
        if (s == null) {
            return;
        }
        if (s.phase != Phase.FIGHT) {
            cancelSession(s, text("The faceoff was cancelled because " + v.getName() + " died.", NamedTextColor.RED));
            return;
        }
        List<ItemStack> loot = s.savedLoot.remove(v.getUniqueId());
        if (loot != null) {
            for (ItemStack it : loot) {
                v.getWorld().dropItemNaturally(v.getLocation(), it);
            }
            // warping back is disabled for 3 minutes (WarpTalisman refuses to work while "in combat")
            fakeCombat.put(v.getUniqueId(), System.currentTimeMillis() + WARP_BLOCK_MS);
            v.setMetadata(COMBAT_KEY, new FixedMetadataValue(this, fakeCombat.get(v.getUniqueId())));
        }
        finish(s, v.getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Long until = fakeCombat.get(e.getPlayer().getUniqueId());
        if (until != null && until - System.currentTimeMillis() > 10_000L) {
            Bukkit.getScheduler().runTaskLater(this, () -> e.getPlayer().sendMessage(
                    text("You can't warp back for 3 minutes after dying in an instapop faceoff.", NamedTextColor.RED)), 20L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        pending.remove(id);
        pending.values().removeIf(r -> r.from().equals(id));
        Session s = sessions.get(id);
        if (s == null) {
            return;
        }
        if (s.phase == Phase.FIGHT) {
            if (s.instapop) {
                for (ItemStack it : p.getInventory().getContents()) {
                    if (it != null && !it.getType().isAir()) {
                        p.getWorld().dropItemNaturally(p.getLocation(), it);
                    }
                }
                p.getInventory().clear();
                fakeCombat.put(id, System.currentTimeMillis() + WARP_BLOCK_MS);
            }
            finish(s, id);
        } else {
            cancelSession(s, text(p.getName() + " left, the faceoff was cancelled.", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player j = e.getPlayer();
        for (Session s : distinct()) {
            if (s.phase != Phase.FIGHT) {
                continue;
            }
            for (UUID id : new UUID[]{s.a, s.b}) {
                Player f = Bukkit.getPlayer(id);
                if (f != null && !f.equals(j)) {
                    f.hidePlayer(this, j);
                }
            }
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedPosition()) {
            return;
        }
        Player p = e.getPlayer();
        Session s = sessions.get(p.getUniqueId());
        if (s == null) {
            return;
        }
        if (s.phase == Phase.COUNTDOWN) {
            Location lock = s.locks.get(p.getUniqueId());
            if (lock != null && hdist(e.getTo(), lock) > READY_RADIUS) {
                Location back = e.getFrom().clone();
                back.setYaw(e.getTo().getYaw());
                back.setPitch(e.getTo().getPitch());
                e.setTo(back);
            }
        } else if (s.phase == Phase.PREP && s.ready.contains(p.getUniqueId())) {
            Structure st = s.structures.get(p.getUniqueId());
            if (st != null && hdist(e.getTo(), st.beacon) > READY_RADIUS) {
                s.ready.remove(p.getUniqueId());
                p.sendMessage(text("You left your preparation point, so you are no longer ready.", NamedTextColor.YELLOW));
            }
        }
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && s.phase == Phase.COUNTDOWN) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.phase != Phase.COUNTDOWN) {
            return;
        }
        ItemStack main = e.getPlayer().getInventory().getItemInMainHand();
        ItemStack off = e.getPlayer().getInventory().getItemInOffHand();
        if (main.getType() == Material.ENDER_PEARL || off.getType() == Material.ENDER_PEARL) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(text("You can't throw pearls during the countdown.", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (e.getEntity() instanceof EnderPearl pearl && pearl.getShooter() instanceof Player p) {
            Session s = sessions.get(p.getUniqueId());
            if (s != null && s.phase == Phase.COUNTDOWN) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onChunkLoad(PlayerChunkLoadEvent e) {
        if (protectedBlocks.isEmpty()) {
            return;
        }
        Player v = e.getPlayer();
        int cx = e.getChunk().getX();
        int cz = e.getChunk().getZ();
        UUID world = e.getWorld().getUID();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (Session s : distinct()) {
                for (Structure st : s.structures.values()) {
                    if (st.owner.equals(v.getUniqueId())) {
                        continue;
                    }
                    for (Map.Entry<BlockKey, BlockState> en : st.saved.entrySet()) {
                        BlockKey k = en.getKey();
                        if (k.world().equals(world) && (k.x() >> 4) == cx && (k.z() >> 4) == cz) {
                            v.sendBlockChange(en.getValue().getLocation(), en.getValue().getBlockData());
                        }
                    }
                }
            }
        }, 2L);
    }

    // ------------------------------------------------- protect the prep points
    private boolean isProtected(Block b) {
        return !protectedBlocks.isEmpty()
                && protectedBlocks.contains(new BlockKey(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ()));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        if (isProtected(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent e) {
        if (isProtected(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isProtected);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isProtected);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBurn(BlockBurnEvent e) {
        if (isProtected(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFlow(BlockFromToEvent e) {
        if (isProtected(e.getToBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (isProtected(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (isProtected(b) || isProtected(b.getRelative(e.getDirection()))) {
                e.setCancelled(true);
                return;
            }
        }
        if (isProtected(e.getBlock().getRelative(e.getDirection()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (isProtected(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }
}
