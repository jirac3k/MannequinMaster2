package dev.mannequinmaster;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Registry of every mannequin the plugin controls; also the per-tick driver. */
final class Bots {
    private final MannequinMasterPlugin plugin;
    private final NamespacedKey key;
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();

    Bots(MannequinMasterPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "bot");
    }

    Bot spawn(Player owner, String group, String name, String skin, Location loc, boolean showName) {
        int max = plugin.getConfig().getInt("limits.max-bots", 0);   // 0 = no limit
        if (max > 0 && count(owner.getUniqueId()) >= max) throw new IllegalArgumentException("bot limit reached (" + max + ")");
        Mannequin m = loc.getWorld().spawn(loc, Mannequin.class, e -> {
            e.setImmovable(false);          // real physics, like ArmyBots
            e.setDescription(null);
            e.setPersistent(false);
            e.setRemoveWhenFarAway(false);
            e.setCanPickupItems(false);
            e.getPersistentDataContainer().set(key, PersistentDataType.STRING, group);
            if (skin != null) e.setProfile(ResolvableProfile.resolvableProfile().name(skin).build());
            if (name != null && showName) { e.customName(Component.text(name)); e.setCustomNameVisible(true); }
        });
        Bot b = new Bot(m, owner.getUniqueId(), group, name);
        b.yaw = loc.getYaw();
        bots.put(m.getUniqueId(), b);
        return b;
    }

    // ---------- lookups ----------
    int count(UUID owner) { int n = 0; for (Bot b : bots.values()) if (b.owner.equals(owner)) n++; return n; }

    List<Bot> of(UUID owner, String group) {
        List<Bot> l = new ArrayList<>();
        for (Bot b : bots.values()) if (b.owner.equals(owner) && b.group.equals(group)) l.add(b);
        return l;
    }

    List<Bot> all(UUID owner) {
        List<Bot> l = new ArrayList<>();
        for (Bot b : bots.values()) if (b.owner.equals(owner)) l.add(b);
        return l;
    }

    Bot actor(UUID owner, String name) {
        for (Bot b : bots.values()) if (b.owner.equals(owner) && b.group.equals("actor") && b.name != null && b.name.equalsIgnoreCase(name)) return b;
        return null;
    }

    Bot find(Entity e) { return bots.get(e.getUniqueId()); }

    List<String> actorNames(UUID owner) {
        List<String> l = new ArrayList<>();
        for (Bot b : bots.values()) if (b.owner.equals(owner) && b.group.equals("actor") && b.name != null) l.add(b.name);
        return l;
    }

    // ---------- removal ----------
    void remove(Bot b) {
        bots.remove(b.e.getUniqueId());
        if (b.ai instanceof Fighter f) f.cleanup();
        if (b.e.isValid()) b.e.remove();
    }

    /** Unregister without touching the entity (used when it already died). */
    void forget(Bot b) { bots.remove(b.e.getUniqueId()); if (b.ai instanceof Fighter f) f.cleanup(); }

    void removeGroup(UUID owner, String group) { for (Bot b : of(owner, group)) remove(b); }
    void removeAll(UUID owner) { for (Bot b : all(owner)) remove(b); }
    void removeEverything() { for (Bot b : new ArrayList<>(bots.values())) remove(b); bots.clear(); }

    /** Removes mannequins left behind by a crash (they carry our tag). */
    void sweepOrphans() {
        for (World w : plugin.getServer().getWorlds())
            for (Mannequin m : w.getEntitiesByClass(Mannequin.class))
                if (m.getPersistentDataContainer().has(key, PersistentDataType.STRING) && !bots.containsKey(m.getUniqueId())) m.remove();
    }

    // ---------- tick ----------
    /** Fighters shove each other apart a little, so a melee looks like a crowd of players and not one blob. */
    private void separate() {
        Map<Long, List<Bot>> grid = new HashMap<>();
        for (Bot b : bots.values())
            if (b.ai instanceof Fighter) grid.computeIfAbsent(cell((int) Math.floor(b.x), (int) Math.floor(b.z)), x -> new ArrayList<>()).add(b);
        for (List<Bot> list : grid.values()) {
            for (Bot b : list) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    for (Bot o : grid.getOrDefault(cell((int) Math.floor(b.x) + dx, (int) Math.floor(b.z) + dz), List.of())) {
                        if (o == b || !o.world().equals(b.world()) || Math.abs(o.y - b.y) > 1) continue;
                        double ax = b.x - o.x, az = b.z - o.z, d = Math.hypot(ax, az);
                        if (d >= 0.7) continue;
                        if (d < 0.01) { ax = Util.RND.nextDouble() - 0.5; az = Util.RND.nextDouble() - 0.5; d = Math.hypot(ax, az); }
                        double push = (0.7 - Math.min(d, 0.7)) * 0.12;
                        b.vx += ax / d * push; b.vz += az / d * push;
                    }
                }
            }
        }
    }

    private static long cell(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }

    private int tickCount;

    void tick() {
        Body.pathBudget = 6;
        separate();
        tickCount++;
        for (Bot b : new ArrayList<>(bots.values())) {
            if (!b.valid()) { bots.remove(b.e.getUniqueId()); if (b.ai instanceof Fighter f) f.cleanup(); continue; }
            try {
                if ((tickCount + b.e.getEntityId()) % 20 == 0) plugin.squads().provokeMobs(b);   // once a second each, spread out
                b.pull();
                b.ai.tick(b);
                Fx.walk(plugin, b);
                b.sync();
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Bot error (" + b.group + "): " + ex);
                b.ai = Behavior.IDLE;
            }
        }
    }
}
