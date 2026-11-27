package ru.navihacker.sunspire.api;

import org.bukkit.Location;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import ru.navihacker.sunspire.tank.TankEntity;

public final class TankDamageEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final TankEntity tank;
    private double damage;
    private final Location sourceLocation;
    private boolean cancelled = false;

    public TankDamageEvent(TankEntity tank, double damage, Location sourceLocation) {
        this.tank = tank;
        this.damage = damage;
        this.sourceLocation = sourceLocation;
    }

    public TankEntity getTank() {
        return tank;
    }

    public double getDamage() {
        return damage;
    }

    public void setDamage(double damage) {
        this.damage = Math.max(0.0, damage);
    }

    public Location getSourceLocation() {
        return sourceLocation != null ? sourceLocation.clone() : tank.getCenterLocation();
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
