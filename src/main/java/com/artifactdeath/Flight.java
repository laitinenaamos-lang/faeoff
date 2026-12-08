package com.artifactdeath;

import org.bukkit.scheduler.BukkitRunnable;

/** An animation that carries an artifact from a dead player to its receiver. */
abstract class Flight extends BukkitRunnable {
    /** Stop immediately and make sure the items are not lost (used on shutdown). */
    abstract void flushNow();
}
