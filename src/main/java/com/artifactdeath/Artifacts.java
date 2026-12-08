package com.artifactdeath;

import org.bukkit.NamespacedKey;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * Recognises the two artifacts by the persistent-data keys the original plugins write on them
 * (found by decompiling TotemOfLife-2_1_1 and NeptunesTrident-2_0_0).
 */
final class Artifacts {
    private final NamespacedKey totemKey = NamespacedKey.fromString("totemoflife:totem_of_life");
    private final NamespacedKey cooldownKey = NamespacedKey.fromString("totemoflife:cooldown_until");
    private final NamespacedKey tridentKey = NamespacedKey.fromString("neptunestrident:neptunes_trident");

    boolean isTotem(ItemStack item) {
        return has(item, totemKey);
    }

    boolean isTrident(ItemStack item) {
        return has(item, tridentKey);
    }

    private boolean has(ItemStack item, NamespacedKey key) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    /** A Totem of Life that is not on cooldown (same rule as TotemItem.isReady). */
    boolean isReadyTotem(ItemStack item) {
        if (!isTotem(item)) return false;
        Long until = item.getItemMeta().getPersistentDataContainer().get(cooldownKey, PersistentDataType.LONG);
        return until == null || until - System.currentTimeMillis() <= 0L;
    }

    /**
     * True when the player holds something in a hand that will make vanilla pop a totem and save him:
     * a normal totem, or a READY Totem of Life. In that case the normal totem logic handles the hit
     * and no ritual happens. A Totem of Life on cooldown does NOT count.
     */
    boolean holdsUsableTotem(Player p) {
        PlayerInventory inv = p.getInventory();
        return usable(inv.getItemInMainHand()) || usable(inv.getItemInOffHand());
    }

    private boolean usable(ItemStack s) {
        if (s == null || s.getType() != Material.TOTEM_OF_UNDYING) return false;
        if (isTotem(s)) return isReadyTotem(s);
        return true;
    }

    boolean hasTotem(Player p) {
        return !scan(p, true, false).isEmpty();
    }

    boolean hasTrident(Player p) {
        return !scan(p, false, false).isEmpty();
    }

    /** Removes every matching artifact from the player (inventory, armor, offhand, cursor, crafting grid) and returns them. */
    List<ItemStack> strip(Player p, boolean totem) {
        return scan(p, totem, true);
    }

    private List<ItemStack> scan(Player p, boolean totem, boolean remove) {
        List<ItemStack> found = new ArrayList<>();
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (matches(contents[i], totem)) {
                found.add(contents[i].clone());
                if (remove) inv.setItem(i, null);
            }
        }
        ItemStack cursor = p.getItemOnCursor();
        if (matches(cursor, totem)) {
            found.add(cursor.clone());
            if (remove) p.setItemOnCursor(null);
        }
        Inventory top = p.getOpenInventory().getTopInventory();
        if (top.getType() == InventoryType.CRAFTING) {
            for (int i = 0; i < top.getSize(); i++) {
                ItemStack s = top.getItem(i);
                if (matches(s, totem)) {
                    found.add(s.clone());
                    if (remove) top.setItem(i, null);
                }
            }
        }
        return found;
    }

    private boolean matches(ItemStack s, boolean totem) {
        return totem ? isTotem(s) : isTrident(s);
    }
}
