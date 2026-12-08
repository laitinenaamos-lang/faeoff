package com.artifactdeath;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Small visual helpers. Nothing here damages anything or touches blocks. */
final class Fx {
    private Fx() {
    }

    static ItemDisplay spawn(Location loc, ItemStack item, Color glow, boolean billboard, float scale) {
        return loc.getWorld().spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setBillboard(billboard ? Display.Billboard.CENTER : Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setTeleportDuration(2);
            d.setViewRange(2.0f);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                    new Vector3f(scale, scale, scale), new Quaternionf()));
            if (glow != null) {
                d.setGlowing(true);
                d.setGlowColorOverride(glow);
            }
        });
    }

    /** Rotates a (non-billboard) display so the item's +Y axis points along (dx, dy, dz). */
    static void orient(ItemDisplay d, double dx, double dy, double dz, float scale) {
        Vector3f dir = new Vector3f((float) dx, (float) dy, (float) dz);
        if (dir.lengthSquared() < 1.0e-6f) return;
        dir.normalize();
        Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir);
        d.setTransformation(new Transformation(new Vector3f(), q, new Vector3f(scale, scale, scale), new Quaternionf()));
    }

    /** The totem pop: particles + the totem sound, audible to everyone nearby. */
    static void pop(Location at) {
        at.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, at, 40, 0.3, 0.4, 0.3, 0.4);
        at.getWorld().playSound(at, Sound.ITEM_TOTEM_USE, SoundCategory.PLAYERS, 1.0f, 1.0f);
    }

    static void trail(Location at, Color c) {
        at.getWorld().spawnParticle(Particle.DUST, at, 2, 0.05, 0.05, 0.05, 0, new Particle.DustOptions(c, 1.3f));
    }
}
