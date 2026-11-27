package ru.navihacker.sunspire.compat;

import com.nexomc.nexo.api.NexoItems;
import org.bukkit.inventory.ItemStack;

/**
 * Soft-bridge to Nexo custom items API.
 */
public final class NexoBridge {

    public String getItemId(ItemStack item) {
        if (item == null) return null;
        try {
            return NexoItems.idFromItem(item);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
