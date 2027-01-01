package dev.mannequinmaster;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pose;

/** One mannequin plus the simulated body state the plugin drives it with. */
final class Bot {
    final Mannequin e;
    final UUID owner;
    final String group;      // "army", "hunter" or "actor"
    String name;             // actor name / label

    double x, y, z, vx, vy, vz, peakY;
    float yaw, pitch;
    boolean ground = true, landed, silentDeath, hopping;
    Pose pose = Pose.STANDING;
    Behavior ai = Behavior.IDLE;
    // army membership: which army, what kind of fighter, how good, and who it was told to kill
    String team = "main";
    Fighter.Kind role = Fighter.Kind.SWORD;
    int skill = 2;
    java.util.UUID assault;
    java.util.List<Location> path;
    int repath, knock, gapples = 3, eating;
    boolean teleport;

    // army formation slot
    Formation formation = Formation.WEDGE;
    int slot, slots = 1;
    double spacing = 2;

    double fxX, fxZ, walked;
    boolean fxInit;

    private float syaw, spitch;
    private boolean synced;

    Bot(Mannequin e, UUID owner, String group, String name) {
        this.e = e; this.owner = owner; this.group = group; this.name = name;
        Location l = e.getLocation();
        x = l.getX(); y = l.getY(); z = l.getZ(); yaw = l.getYaw(); pitch = l.getPitch(); peakY = y;
    }

    World world() { return e.getWorld(); }
    boolean valid() { return e.isValid() && !e.isDead(); }
    Location loc() { return new Location(world(), x, y, z, yaw, pitch); }

    void setPose(Pose p) {
        if (p == pose) return;
        pose = p;
        e.setPose(p, true);
    }

    /** Reads where the server's physics actually put the entity. */
    void pull() {
        Location l = e.getLocation();
        x = l.getX(); y = l.getY(); z = l.getZ();
        ground = e.isOnGround();
        if (ground) { peakY = y; hopping = false; } else if (y > peakY) peakY = y;
        if (knock > 0) { knock--; vx = e.getVelocity().getX(); vz = e.getVelocity().getZ(); }
    }

    /** Applies teleports (rare) and turns the head: limited speed and a dead zone, so it never twitches. */
    void sync() {
        if (teleport) { e.teleport(loc()); teleport = false; synced = false; }
        float ny = synced ? Util.turn(syaw, yaw, 30) : yaw;
        float np = synced ? spitch + Math.max(-20f, Math.min(20f, pitch - spitch)) : pitch;
        if (synced && Math.abs(Util.wrap(ny - syaw)) < 2f && Math.abs(np - spitch) < 2f) return;
        e.setRotation(ny, np);
        e.setBodyYaw(ny);
        syaw = ny; spitch = np; synced = true;
    }

    /** Move the entity to a spot instantly. */
    void warp(double nx, double ny, double nz) {
        x = nx; y = ny; z = nz; vx = 0; vy = 0; vz = 0; peakY = ny; ground = false; path = null; teleport = true;
        sync();
    }
}
