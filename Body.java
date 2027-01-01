package dev.mannequinmaster;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Mannequin;
import org.bukkit.util.Vector;

/**
 * Movement, the ArmyBots way: the server's own physics moves the mannequin. We only set its velocity,
 * so walking, gravity, collisions, falling and knockback behave (and animate) like a real entity.
 */
final class Body {
    private Body() {}

    static int pathBudget;   // path searches allowed this tick (reset by Bots)

    static boolean blocked(Bot b, double x, double y, double z) {
        return b.e.collidesAt(new Location(b.world(), x, y, z));
    }

    /** Walk in a heading (degrees) at a speed (blocks per tick). */
    static void walk(Bot b, double yawDeg, double speed, double airCtl) {
        double r = Math.toRadians(yawDeg);
        step(b, -Math.sin(r) * speed, Math.cos(r) * speed, airCtl);
    }

    static void idle(Bot b) { step(b, 0, 0, 0.02); }

    static void jump(Bot b) {
        if (!b.ground) return;
        Vector v = b.e.getVelocity();
        b.e.setVelocity(v.setY(0.42));
        b.ground = false;
    }

    /** Fling the bot (wind charge, elytra). */
    static void launch(Bot b, double vx, double vy, double vz) {
        b.vx = vx; b.vz = vz; b.ground = false;
        b.e.setVelocity(new Vector(vx, vy, vz));
    }

    static void step(Bot b, double wishX, double wishZ, double airCtl) {
        if (b.knock > 0) return;                       // just got hit: let the knockback carry it
        double a = b.ground || b.hopping ? 0.5 : airCtl;
        b.vx += (wishX - b.vx) * a;
        b.vz += (wishZ - b.vz) * a;
        if (Math.abs(b.vx) < 0.003 && Math.abs(b.vz) < 0.003) { b.vx = 0; b.vz = 0; }

        Mannequin e = b.e;
        double vy = e.isInWater() ? 0.08 : e.getVelocity().getY();
        double speed = Math.hypot(b.vx, b.vz);
        if (b.ground && speed > 0.03) {               // one block in the way: jump like a player
            double ax = b.x + b.vx / speed * 0.7, az = b.z + b.vz / speed * 0.7;
            Block feet = new Location(b.world(), ax, b.y + 0.2, az).getBlock();
            if (!feet.isPassable() && feet.getBoundingBox().getMaxY() - b.y > 0.6 && !blocked(b, ax, b.y + 1.1, az)) {
                vy = 0.42; b.hopping = true;
            }
        } else if (b.ground) b.hopping = false;
        e.setVelocity(new Vector(b.vx, vy, b.vz));
    }

    /** Walk to a point, finding a way around walls when the straight line is blocked. */
    static void go(Bot b, double tx, double ty, double tz, double speed) {
        if (b.repath > 0) b.repath--;
        while (b.path != null && !b.path.isEmpty() && flat(b, b.path.get(0)) < 0.5) b.path.remove(0);

        double dx = tx - b.x, dz = tz - b.z, d = Math.hypot(dx, dz);
        if (d < 0.1) { idle(b); return; }
        if (b.repath == 0 && pathBudget > 0 && d > 1.5) {
            Location at = new Location(b.world(), b.x + dx / d * 1.0, b.y, b.z + dz / d * 1.0);
            Block head = at.clone().add(0, 1.2, 0).getBlock(), feet = at.getBlock();
            boolean wall = !head.isPassable();
            boolean drop = feet.getRelative(0, -1, 0).isPassable() && feet.getRelative(0, -2, 0).isPassable() && feet.getRelative(0, -3, 0).isPassable();
            boolean above = ty - b.y > 2 && d < 3;
            if (wall || drop || above) {
                pathBudget--;
                b.path = PathFinder.find(b.loc(), new Location(b.world(), tx, ty, tz));
                b.repath = 40;
            } else b.path = null;
        }
        if (b.path != null && !b.path.isEmpty()) { Location n = b.path.get(0); dx = n.getX() - b.x; dz = n.getZ() - b.z; d = Math.hypot(dx, dz); }
        if (d < 0.1) { idle(b); return; }
        step(b, dx / d * speed, dz / d * speed, 0.05);
    }

    private static double flat(Bot b, Location l) { return Math.hypot(l.getX() - b.x, l.getZ() - b.z); }

    /** If the bot ended up inside blocks (spawn, playback), lift it out. */
    static void unstick(Bot b) {
        boolean moved = false;
        for (int i = 0; i < 6 && blocked(b, b.x, b.y, b.z); i++) { b.y += 0.5; moved = true; }
        if (moved) b.teleport = true;
    }
}
