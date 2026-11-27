package ru.navihacker.sunspire.compat;

import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;

/**
 * Reflection bridge to ItemsAdder API (works cleanly with IA 3.x & 4.x without compile dependency).
 */
public final class ItemsAdderBridge {

    private final Method byItemStackMethod;
    private final Method getNamespacedIdMethod;

    public ItemsAdderBridge() throws Exception {
        Class<?> customStackClass = Class.forName("dev.lone.itemsadder.api.CustomStack");
        this.byItemStackMethod = customStackClass.getMethod("byItemStack", ItemStack.class);
        this.getNamespacedIdMethod = customStackClass.getMethod("getNamespacedID");
    }

    public String getNamespacedId(ItemStack item) {
        if (item == null) return null;
        try {
            Object cs = byItemStackMethod.invoke(null, item);
            if (cs == null) return null;
            Object id = getNamespacedIdMethod.invoke(cs);
            return id != null ? id.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
