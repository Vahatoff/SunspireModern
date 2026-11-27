package ru.navihacker.sunspire.tank;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.UUID;

/**
 * Shared vehicle contract for tanks and aircraft (towing, entity lookup, fuel).
 */
public interface SunspireVehicle {

    UUID getId();

    String getShortName();

    String getDisplayName();

    Location getCenterLocation();

    World getWorld();

    Vector getPos();

    double getYaw();

    boolean isRemoved();

    boolean isDestroyed();

    /**
     * Whether this vehicle can currently pull another vehicle (alive, intact, grounded).
     */
    boolean canTow();

    Vector getFrontTowHookWorld();

    Vector getRearTowHookWorld();

    SunspireVehicle getTowingTarget();

    SunspireVehicle getTowedBy();

    void setTowPairInternal(SunspireVehicle target, SunspireVehicle tractor);

    void applyTowStep(double newX, double newZ, double newYaw, double signedRollDist);

    void setTowSpeedScale(double scale);

    void clearTowDisplays();

    boolean ownsEntity(UUID uuid);

    double getFuel();

    double getMaxFuel();

    double addFuel(double amount, Player actor);
}
