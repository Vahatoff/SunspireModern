package ru.navihacker.sunspire.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import ru.navihacker.sunspire.tank.TankEntity;

public final class TankDestroyEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final TankEntity tank;

    public TankDestroyEvent(TankEntity tank) {
        this.tank = tank;
    }

    public TankEntity getTank() {
        return tank;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
