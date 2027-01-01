package dev.mannequinmaster;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Soldiers building walls and tearing things down (from ArmyBots). Every changed block is remembered for /mm reset. */
final class Works {
    record Job(Location at, boolean place) {}

    private final MannequinMasterPlugin plugin;
    private final Map<Location, BlockData> originals = new LinkedHashMap<>();
    Works(MannequinMasterPlugin plugin) { this.plugin = plugin; }

    static boolean breakable(Block b) {
        float h = b.getType().getHardness();
        return !b.isEmpty() && !b.isLiquid() && h >= 0 && h < 20 && !(b.getState() instanceof TileState);
    }

    void wall(Player p, List<Bot> crew) {
        Deque<Job> jobs = new ArrayDeque<>();
        Location base = p.getLocation().getBlock().getLocation();
        var dir = p.getFacing().getDirection();
        for (int y = 0; y < 3; y++)
            for (int side = -5; side <= 5; side++)
                jobs.add(new Job(base.clone().add(dir.getX() * 4 - dir.getZ() * side, y, dir.getZ() * 4 + dir.getX() * side), true));
        assign(crew, jobs);
    }

    void demolish(Player p, List<Bot> crew) {
        Block t = p.getTargetBlockExact(40);
        if (t == null) throw new IllegalArgumentException("look at the thing you want torn down");
        Deque<Job> jobs = new ArrayDeque<>();
        for (int y = 3; y >= -1; y--)
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++)
                    if (breakable(t.getRelative(x, y, z))) jobs.add(new Job(t.getRelative(x, y, z).getLocation(), false));
        assign(crew, jobs);
    }

    private void assign(List<Bot> crew, Deque<Job> jobs) {
        if (crew.isEmpty()) throw new IllegalArgumentException("you have no soldiers for that");
        for (Bot b : crew) {
            if (b.ai instanceof Fighter f) { f.release(b); f.cleanup(); }
            b.ai = new Worker(jobs);
        }
    }

    private void remember(Block b) { originals.putIfAbsent(b.getLocation(), b.getBlockData()); }

    int reset() {
        List<Map.Entry<Location, BlockData>> all = new ArrayList<>(originals.entrySet());
        Collections.reverse(all);
        for (var e : all) e.getKey().getBlock().setBlockData(e.getValue(), false);
        originals.clear();
        return all.size();
    }

    private final class Worker implements Behavior {
        private final Deque<Job> jobs;
        private Job job; private int time;
        Worker(Deque<Job> jobs) { this.jobs = jobs; }

        @Override public void tick(Bot b) {
            if (job == null) {
                job = jobs.poll();
                time = 0;
                if (job == null) { Body.idle(b); b.ai = new Behaviors.Follow(); return; }
            }
            Location at = job.at();
            double cx = at.getX() + 0.5, cz = at.getZ() + 0.5, d = Math.hypot(cx - b.x, cz - b.z);
            b.yaw = (float) Util.yawTo(cx - b.x, cz - b.z);
            b.pitch = (float) Util.pitchTo(at.getY() + 0.5 - (b.y + 1.6), d);
            if (d > 4 && time < 100) { time++; Body.go(b, cx, at.getY(), cz, 0.22); return; }
            Body.idle(b);
            Block block = at.getBlock();
            if (job.place()) {
                if (block.isPassable()) {
                    remember(block);
                    b.e.getEquipment().setItemInMainHand(new ItemStack(Material.COBBLESTONE));
                    b.e.swingMainHand();
                    block.setType(Material.COBBLESTONE, false);
                    block.getWorld().playSound(at, "minecraft:block.stone.place", 1f, 0.9f);
                }
                job = null;
            } else if (!breakable(block)) job = null;
            else {
                if (time++ % 4 == 0) b.e.swingMainHand();
                if (time > 100) time = 0;
                if (time >= 20) {
                    remember(block);
                    block.getWorld().playSound(at, block.getBlockData().getSoundGroup().getBreakSound(), 1f, 0.9f);
                    block.setType(Material.AIR, false);
                    job = null;
                }
            }
        }
    }
}
