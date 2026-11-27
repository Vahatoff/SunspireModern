package ru.navihacker.sunspire.api;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import ru.navihacker.sunspire.tank.TankEntity;

public final class TankSpawnEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final TankEntity tank;
    private final Location location;
    private final Player spawner;

    public TankSpawnEvent(TankEntity tank, Location location, Player spawner) {
        this.tank = tank;
        this.location = location;
        this.spawner = spawner;
    }

    public TankEntity getTank() {
        return tank;
    }

    public Location getLocation() {
        return location.clone();
    }

    public Player getSpawner() {
        return spawner;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
