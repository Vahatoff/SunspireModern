package ru.navihacker.sunspire.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import ru.navihacker.sunspire.tank.TankEntity;

public final class TankRefuelEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final TankEntity tank;
    private final Player actor;
    private final double fuelAdded;

    public TankRefuelEvent(TankEntity tank, Player actor, double fuelAdded) {
        this.tank = tank;
        this.actor = actor;
        this.fuelAdded = fuelAdded;
    }

    public TankEntity getTank() {
        return tank;
    }

    public Player getActor() {
        return actor;
    }

    public double getFuelAdded() {
        return fuelAdded;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
