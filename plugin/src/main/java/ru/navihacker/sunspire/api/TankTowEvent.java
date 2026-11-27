package ru.navihacker.sunspire.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import ru.navihacker.sunspire.tank.TankEntity;

public final class TankTowEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final TankEntity tractor;
    private final TankEntity trailer;
    private final Player actor;
    private final boolean attaching;
    private boolean cancelled = false;

    public TankTowEvent(TankEntity tractor, TankEntity trailer, Player actor, boolean attaching) {
        this.tractor = tractor;
        this.trailer = trailer;
        this.actor = actor;
        this.attaching = attaching;
    }

    public TankEntity getTractor() {
        return tractor;
    }

    public TankEntity getTrailer() {
        return trailer;
    }

    public Player getActor() {
        return actor;
    }

    public boolean isAttaching() {
        return attaching;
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
