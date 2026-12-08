package com.artifactdeath;

import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * ArtifactDeath - add-on for TotemOfLife, NeptunesTrident and TotemOfHolding.
 * It does not modify them; it recognises their items and takes over what happens when a holder dies.
 */
public final class ArtifactDeathPlugin extends JavaPlugin {
    private Cfg cfg;
    private Artifacts artifacts;
    private Delivery delivery;
    private Rituals rituals;
    private final Set<Flight> flights = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        cfg = new Cfg(getConfig());
        artifacts = new Artifacts();
        delivery = new Delivery(this);
        rituals = new Rituals(this);
        getServer().getPluginManager().registerEvents(new DeathListener(this), this);
        getServer().getPluginManager().registerEvents(new FreezeListener(rituals), this);
    }

    @Override
    public void onDisable() {
        // nobody keeps a half-finished ritual across a restart: finish it, and park the items safely
        if (rituals != null) rituals.finishAllNow();
        for (Flight f : new ArrayList<>(flights)) f.flushNow();
    }

    Cfg cfg() { return cfg; }
    Artifacts artifacts() { return artifacts; }
    Delivery delivery() { return delivery; }
    Rituals rituals() { return rituals; }
    Set<Flight> flights() { return flights; }
}
