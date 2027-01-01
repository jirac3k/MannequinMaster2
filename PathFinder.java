package dev.mannequinmaster;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.World;

/** Small A* search (as in ArmyBots): walks around walls, steps up 1, drops up to 3. */
final class PathFinder {
    private record Pos(int x, int y, int z) {}
    private record Node(Pos pos, Node parent, int cost, double score) {}
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    static List<Location> find(Location from, Location to) {
        World w = from.getWorld();
        Pos start = new Pos(from.getBlockX(), from.getBlockY(), from.getBlockZ());
        Pos goal = new Pos(to.getBlockX(), to.getBlockY(), to.getBlockZ());
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Set<Pos> seen = new HashSet<>();
        Node best = new Node(start, null, 0, dist(start, goal));
        open.add(best);
        while (!open.isEmpty() && seen.size() < 700) {
            Node n = open.poll();
            if (!seen.add(n.pos())) continue;
            if (dist(n.pos(), goal) < dist(best.pos(), goal)) best = n;
            if (dist(n.pos(), goal) <= 1.5) break;
            for (int[] s : SIDES) {
                for (int dy = 1; dy >= -3; dy--) {
                    Pos p = new Pos(n.pos().x() + s[0], n.pos().y() + dy, n.pos().z() + s[1]);
                    if (!standable(w, p)) continue;
                    int cost = n.cost() + 1 + Math.abs(dy);
                    open.add(new Node(p, n, cost, cost + dist(p, goal)));
                    break;
                }
            }
        }
        LinkedList<Location> out = new LinkedList<>();
        for (Node n = best; n.parent() != null; n = n.parent())
            out.addFirst(new Location(w, n.pos().x() + 0.5, n.pos().y(), n.pos().z() + 0.5));
        return new ArrayList<>(out);
    }

    private static double dist(Pos a, Pos b) { return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z()); }

    private static boolean standable(World w, Pos p) {
        if (!w.isChunkLoaded(p.x() >> 4, p.z() >> 4)) return false;
        return w.getBlockAt(p.x(), p.y(), p.z()).isPassable() && w.getBlockAt(p.x(), p.y() + 1, p.z()).isPassable()
            && w.getBlockAt(p.x(), p.y() - 1, p.z()).getType().isSolid();
    }
}
