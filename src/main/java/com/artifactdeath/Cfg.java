package com.artifactdeath;

import org.bukkit.configuration.file.FileConfiguration;

/** Snapshot of config.yml values used by the rituals. */
final class Cfg {
    final int ripInterval, spinTicks, collapseTicks, hoverTicks;
    final double ripSpeed, radius, minRadius, maxOrbitSpeed, collapseMaxOmega, glideSpeed, glideMaxSeconds;
    final int pauseAfterTotem, gap1, gap2, gap3, finaleDelay, finaleBolts;
    final double riseBlocks, fallHeight;
    final boolean autoChoose, fallbackAnimations;

    Cfg(FileConfiguration c) {
        ripInterval = Math.max(1, c.getInt("totem.rip-interval-ticks", 20));
        ripSpeed = Math.max(0.1, c.getDouble("totem.rip-speed", 1.0));
        radius = Math.max(0.5, c.getDouble("totem.orbit-radius", 3.0));
        spinTicks = Math.max(1, c.getInt("totem.spin-up-ticks", 100));
        maxOrbitSpeed = Math.max(0.1, c.getDouble("totem.max-orbit-speed", 4.0));
        collapseTicks = Math.max(1, c.getInt("totem.collapse-ticks", 100));
        minRadius = Math.max(0.0, c.getDouble("totem.collapse-min-radius", 0.3));
        collapseMaxOmega = Math.max(0.1, c.getDouble("totem.collapse-max-omega", 18.0));
        hoverTicks = Math.max(0, c.getInt("totem.hover-ticks", 30));
        glideSpeed = Math.max(0.1, c.getDouble("totem.glide-speed", 2.0));
        glideMaxSeconds = Math.max(1.0, c.getDouble("totem.glide-max-seconds", 30));

        pauseAfterTotem = Math.max(0, c.getInt("trident.pause-after-totem-ticks", 30));
        gap1 = Math.max(1, c.getInt("trident.bolt-gap-1-ticks", 20));
        gap2 = Math.max(1, c.getInt("trident.bolt-gap-2-ticks", 14));
        gap3 = Math.max(1, c.getInt("trident.bolt-gap-3-ticks", 10));
        finaleDelay = Math.max(1, c.getInt("trident.finale-delay-ticks", 20));
        finaleBolts = Math.max(1, c.getInt("trident.finale-bolts", 10));
        riseBlocks = Math.max(1, c.getDouble("trident.rise-blocks", 22));
        fallHeight = Math.max(3, c.getDouble("trident.fall-height", 20));

        autoChoose = c.getBoolean("auto-choose-trident-receiver", true);
        fallbackAnimations = c.getBoolean("fallback-use-animations", true);
    }
}
