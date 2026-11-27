package ru.navihacker.sunspire.tank;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Logger;

/**
 * JNI bridge to the Rust physics engine (libsunspire_physics.so).
 */
public final class NativePhysics {

    private static boolean loaded = false;

    private NativePhysics() {
    }

    public static synchronized boolean init(Logger logger) {
        if (loaded) return true;
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();

        if (!os.contains("linux") || !(arch.contains("amd64") || arch.contains("x86_64"))) {
            logger.warning("Rust native library is built for linux-x86_64 (detected: " + os + "/" + arch + ").");
            return false;
        }

        String resourcePath = "/natives/linux-x86_64/libsunspire_physics.so";
        try (InputStream in = NativePhysics.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                logger.warning("Embedded Rust library not found: " + resourcePath);
                return false;
            }
            Path tempLib = Files.createTempFile("libsunspire_physics_", ".so");
            tempLib.toFile().deleteOnExit();
            Files.copy(in, tempLib, StandardCopyOption.REPLACE_EXISTING);
            System.load(tempLib.toAbsolutePath().toString());
            loaded = true;
            logger.info("Loaded Sunspire Rust native physics engine: " + tempLib.getFileName());
            return true;
        } catch (IOException | UnsatisfiedLinkError e) {
            logger.severe("Failed to load Rust native physics engine: " + e.getMessage());
            return false;
        }
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static native long createTank(
            double x, double y, double z, double yawRad,
            double maxFwd, double maxRev, double accel, double turnRad,
            double turretYawRad, double turretPitchRad,
            double minGunRad, double maxGunRad,
            long reloadTicks, long smokeTicks
    );

    public static native void destroyTank(long handle);

    public static native void applyShock(long handle, double dvY, double dPitchVel, double dRollVel);

    public static native void setSpeedScale(long handle, double scale);

    public static native void applyTowStep(long handle, double newX, double newZ, double newYaw, double signedRollDist);

    public static native boolean stepTank(long handle, ByteBuffer ioBuffer);

    public static native long createAircraft(
            double x, double y, double z, double yawRad,
            double maxSpeed, double takeoffSpeed, double minCruiseSpeed,
            double accel, double turnRateRad, double pitchRateRad
    );

    public static native void destroyAircraft(long handle);

    public static native void applyAircraftTowStep(long handle, double newX, double newZ, double newYaw);

    public static native boolean stepAircraft(long handle, ByteBuffer ioBuffer);
}
