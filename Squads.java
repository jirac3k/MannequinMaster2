package dev.mannequinmaster;

import java.util.*;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.PigZombie;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;

/** Spawning and commanding groups: the army (formations) and hunter squads. */
final class Squads {
    record Spec(Fighter.Kind kind, int count, int skill) {}

    private final MannequinMasterPlugin plugin;
    private final Map<UUID, String> playerTeams = new HashMap<>();   // real players fighting in an army

    void join(Player p, String team) { if (team == null) playerTeams.remove(p.getUniqueId()); else playerTeams.put(p.getUniqueId(), team); }
    boolean onSide(Player p, String team) { return team.equals(playerTeams.get(p.getUniqueId())); }
    Squads(MannequinMasterPlugin plugin) { this.plugin = plugin; }

    // ---------------------------------------------------------------- army
    void summonArmy(Player p, int n, Formation f, double spacing, String kit, String weapon, List<String> skins) {
        Bots bots = plugin.bots();
        for (Bot old : team(p, "main")) bots.remove(old);   // other armies (red, blue...) stay
        boolean names = plugin.getConfig().getBoolean("bots.show-army-names", false);
        double yr = Math.toRadians(p.getLocation().getYaw());
        Set<String> used = new HashSet<>();
        for (int i = 0; i < n; i++) {
            double[] s = f.slot(i, n, spacing);
            double x = p.getX() + Math.cos(yr) * s[0] - Math.sin(yr) * s[1];
            double z = p.getZ() + Math.sin(yr) * s[0] + Math.cos(yr) * s[1];
            Location loc = new Location(p.getWorld(), x, p.getY(), z, p.getLocation().getYaw(), 0);
            String skin = skins.isEmpty() ? null : skins.get(i % skins.size());
            Bot b = bots.spawn(p, "army", Names.randomName(used), skin, loc, names);
            b.formation = f; b.slot = i; b.slots = n; b.spacing = spacing;
            Body.unstick(b);
            if (!kit.equals("none")) Kits.armor(b.e, kit, false, 0, 0, 0);
            if (weapon != null && !weapon.isBlank() && !weapon.equals("-")) {
                b.e.getEquipment().setItemInMainHand(new ItemStack(Kits.material(weapon)));
                Kits.noDrops(b.e);
            }
        }
        reindex(p);
    }

    // ---------------------------------------------------------------- several armies, specialists, battles
    List<Bot> team(Player p, String team) {
        List<Bot> l = new ArrayList<>();
        for (Bot b : plugin.bots().of(p.getUniqueId(), "army")) if (b.team.equals(team)) l.add(b);
        return l;
    }

    private void reindex(Player p) {
        List<Bot> all = plugin.bots().of(p.getUniqueId(), "army");
        for (int i = 0; i < all.size(); i++) { all.get(i).slot = i; all.get(i).slots = all.size(); }
    }

    /** Adds specialists (mace, sword, bow...) to an army, lined up in ranks behind where you stand. */
    int addToArmy(Player p, String team, List<Spec> specs, boolean trim) {
        int n = 0;
        for (Spec s : specs) n += s.count();
        int before = team(p, team).size();
        Set<String> used = new HashSet<>();
        for (Bot b : plugin.bots().all(p.getUniqueId())) if (b.name != null) used.add(b.name);
        List<String> skins = Names.resolve("@random");
        double yr = Math.toRadians(p.getLocation().getYaw());
        int i = 0;
        for (Spec spec : specs) {
            for (int c = 0; c < spec.count(); c++, i++) {
                double[] s = Formation.GRID.slot(i, n, 2.0);
                double back = s[1] - (before > 0 ? 6 : 0);
                Location loc = new Location(p.getWorld(), p.getX() + Math.cos(yr) * s[0] - Math.sin(yr) * back, p.getY(),
                    p.getZ() + Math.sin(yr) * s[0] + Math.cos(yr) * back, p.getLocation().getYaw(), 0);
                Bot b = plugin.bots().spawn(p, "army", Names.randomName(used), skins.get(i % skins.size()), loc, true);
                b.team = team; b.role = spec.kind(); b.skill = spec.skill(); b.formation = Formation.GRID; b.spacing = 2.0;
                Body.unstick(b);
                equipHunter(b.e, spec.kind(), spec.skill(), trim);
                if (NamedTextColor.NAMES.value(team) != null) plugin.actors().color(b, team, null);
            }
        }
        reindex(p);
        return n;
    }

    /** Makes sure a soldier has the weapon for its role before fighting. */
    void arm(Bot b) {
        EntityEquipment eq = b.e.getEquipment();
        if (eq.getItemInMainHand().getType() != Material.AIR) return;
        eq.setItemInMainHand(new ItemStack(switch (b.role) {
            case SWORD -> Material.NETHERITE_SWORD; case AXE -> Material.NETHERITE_AXE; case MACE, ELYMACE -> Material.MACE;
            case CART -> Material.FLINT_AND_STEEL; case CRYSTAL -> Material.END_CRYSTAL; case BOW -> Material.BOW;
        }));
        if (b.role == Fighter.Kind.ELYMACE) eq.setChestplate(new ItemStack(Material.ELYTRA));
        Kits.noDrops(b.e);
    }

    private void engage(Bot b, int skill, Fighter.Targets targets) {
        if (b.ai instanceof Fighter f) { f.release(b); f.cleanup(); }
        arm(b);
        b.ai = new Fighter(b.role, skill, targets);
    }

    private void standDown(Bot b, Behavior next) {
        if (b.ai instanceof Fighter f) { f.release(b); f.cleanup(); }
        b.assault = null;
        b.ai = next;
    }

    void battle(Player p, String a, String b) {
        List<Bot> first = team(p, a), second = team(p, b);
        if (a.equals(b) || first.isEmpty() || second.isEmpty())
            throw new IllegalArgumentException("need two different armies with soldiers (use /mm add red ... and /mm add blue ...)");
        boolean[] over = {false};
        for (Bot x : first) engage(x, x.skill, nearest(p.getUniqueId(), b, a, over));
        for (Bot x : second) engage(x, x.skill, nearest(p.getUniqueId(), a, b, over));
    }

    private Fighter.Targets nearest(UUID owner, String enemy, String mine, boolean[] over) {
        return new Fighter.Targets() {
            private Bot current; private int wait; private LivingEntity foe;
            @Override public LivingEntity get(Bot self) {
                if (foe instanceof Player && !foe.isDead() && --wait > 0) return foe;
                if (current != null && current.valid() && current.e.getHealth() > 0 && --wait > 0) return current.e;
                current = null;
                foe = null;
                double best = Double.MAX_VALUE;
                for (Bot o : plugin.bots().of(owner, "army")) {
                    if (!o.team.equals(enemy) || !o.valid() || o.e.getHealth() <= 0 || !o.world().equals(self.world())) continue;
                    double d = Util.sq(o.x - self.x) + Util.sq(o.y - self.y) + Util.sq(o.z - self.z);
                    if (d < best) { best = d; current = o; }
                }
                wait = 30 + Util.RND.nextInt(20);
                for (Player q : Bukkit.getOnlinePlayers()) {          // real players who joined the enemy army
                    if (!onSide(q, enemy) || q.isDead() || !q.getWorld().equals(self.world())) continue;
                    if (q.getGameMode() != org.bukkit.GameMode.SURVIVAL && q.getGameMode() != org.bukkit.GameMode.ADVENTURE) continue;
                    double d = Util.sq(q.getX() - self.x) + Util.sq(q.getY() - self.y) + Util.sq(q.getZ() - self.z);
                    if (d < best) { best = d; current = null; wait = 10; foe = q; }
                }
                if (current != null) foe = current.e;
                return foe;
            }
            @Override public void lost(Bot self) {
                standDown(self, Behavior.IDLE);
                if (over[0]) return;
                over[0] = true;
                Bukkit.broadcast(Component.text("The " + mine + " army wins!", NamedTextColor.GOLD));
            }
        };
    }

    /** Soldiers within 12 blocks of one that was hit go after the attacker, then go back to what they were doing. */
    void defend(Bot hit, LivingEntity foe) {
        UUID id = foe.getUniqueId();
        for (Bot b : plugin.bots().of(hit.owner, "army")) {
            if (b.ai instanceof Fighter || !b.team.equals(hit.team) || !b.world().equals(hit.world())) continue;
            if (Util.sq(b.x - hit.x) + Util.sq(b.z - hit.z) > 144) continue;
            Behavior before = b.ai;
            engage(b, b.skill, new Fighter.Targets() {
                @Override public LivingEntity get(Bot self) { return Bukkit.getEntity(id) instanceof LivingEntity l ? l : null; }
                @Override public void lost(Bot self) { standDown(self, before); }
            });
            b.assault = id;
        }
    }

    /** Vanilla mobs ignore mannequins, so point nearby hostile ones at our bots. */
    void provokeMobs(Bot b) {
        if (!plugin.getConfig().getBoolean("mobs.attack-bots", true) || b.e.isInvulnerable()) return;
        boolean creepers = plugin.getConfig().getBoolean("mobs.creepers", false);
        for (Entity e : b.e.getNearbyEntities(16, 8, 16)) {
            if (!(e instanceof Mob mob) || !(e instanceof Enemy)) continue;
            if (e instanceof Enderman || e instanceof PigZombie || (!creepers && e instanceof Creeper)) continue;
            LivingEntity current = mob.getTarget();
            if (current != null && current.isValid() && !current.isDead()) continue;   // already busy
            if (mob.hasLineOfSight(b.e)) mob.setTarget(b.e);
        }
    }

    /** "Kill who I hit": the whole army goes after that one, then comes back to you. */
    void assault(Player p, LivingEntity victim) {
        UUID id = victim.getUniqueId();
        for (Bot b : plugin.bots().of(p.getUniqueId(), "army")) {
            if (b.e.getUniqueId().equals(id) || (id.equals(b.assault) && b.ai instanceof Fighter)) continue;
            if (victim instanceof Player mate && onSide(mate, b.team)) continue;
            engage(b, b.skill, new Fighter.Targets() {
                @Override public LivingEntity get(Bot self) { return Bukkit.getEntity(id) instanceof LivingEntity l ? l : null; }
                @Override public void lost(Bot self) { standDown(self, new Behaviors.Follow()); }
            });
            b.assault = id;
        }
    }

    void command(Player p, Function<Bot, Behavior> ai) {
        List<Bot> army = plugin.bots().of(p.getUniqueId(), "army");
        if (army.isEmpty()) throw new IllegalArgumentException("you have no army (use /mm army <count>)");
        for (Bot b : army) { if (b.ai instanceof Fighter f) f.release(b); b.ai = ai.apply(b); }
    }

    void reform(Player p, Formation f) {
        List<Bot> army = plugin.bots().of(p.getUniqueId(), "army");
        if (army.isEmpty()) throw new IllegalArgumentException("you have no army");
        double yr = Math.toRadians(p.getLocation().getYaw());
        for (Bot b : army) {
            b.formation = f;
            double[] s = f.slot(b.slot, b.slots, b.spacing);
            b.warp(p.getX() + Math.cos(yr) * s[0] - Math.sin(yr) * s[1], p.getY(), p.getZ() + Math.sin(yr) * s[0] + Math.cos(yr) * s[1]);
            Body.unstick(b);
        }
    }

    // ---------------------------------------------------------------- hunters
    void launchHunters(Player owner, Player target, List<Spec> specs, String skins, boolean trim) {
        if (target.hasPermission("mannequinmaster.immune")) throw new IllegalArgumentException(target.getName() + " is immune to hunters");
        Bots bots = plugin.bots();
        bots.removeGroup(owner.getUniqueId(), "hunter");
        List<String> names = Names.resolve(skins);
        int total = 0;
        for (Spec s : specs) total += s.count();
        if (total <= 0) throw new IllegalArgumentException("no hunters requested");
        double base = Util.RND.nextDouble() * Math.PI * 2;
        Set<String> used = new HashSet<>();
        int idx = 0;
        for (Spec spec : specs) {
            for (int c = 0; c < spec.count(); c++, idx++) {
                double a = base + 2 * Math.PI * idx / total + Util.RND.nextDouble() * 0.4, r = 16 + 3 * (idx % 4);
                double x = target.getX() + Math.sin(a) * r, z = target.getZ() + Math.cos(a) * r;
                int hy = target.getWorld().getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z)) + 1;
                double y = hy <= target.getY() + 3 ? hy : target.getY();
                String skin = names.isEmpty() ? null : names.get(idx % names.size());
                String label = Names.randomName(used);
                Bot b = bots.spawn(owner, "hunter", label, skin, new Location(target.getWorld(), x, y, z), true);
                b.yaw = (float) Util.yawTo(target.getX() - x, target.getZ() - z);
                Body.unstick(b);
                equipHunter(b.e, spec.kind(), spec.skill(), trim);
                b.ai = new Fighter(spec.kind(), spec.skill(), target.getUniqueId());
            }
        }
    }

    private void equipHunter(Mannequin e, Fighter.Kind kind, int k, boolean trim) {
        int unb = Fighter.UNB[k], en = Fighter.ENCH[k];
        Kits.armor(e, "netherite", trim, Fighter.PROT[k], unb, k >= 3 ? 4 : 0);
        EntityEquipment eq = e.getEquipment();
        switch (kind) {
            case SWORD -> eq.setItemInMainHand(Kits.enchanted(Material.NETHERITE_SWORD, Enchantment.SHARPNESS, en, unb));
            case AXE -> eq.setItemInMainHand(Kits.enchanted(Material.NETHERITE_AXE, Enchantment.SHARPNESS, en, unb));
            case MACE -> eq.setItemInMainHand(Kits.enchanted(Material.MACE, Enchantment.DENSITY, en, unb));
            case ELYMACE -> {
                eq.setItemInMainHand(Kits.enchanted(Material.MACE, Enchantment.DENSITY, en, unb));
                eq.setChestplate(Kits.enchanted(Material.ELYTRA, null, 0, unb));
            }
            case CART -> eq.setItemInMainHand(new ItemStack(Material.FLINT_AND_STEEL));
            case CRYSTAL -> eq.setItemInMainHand(new ItemStack(Material.END_CRYSTAL));
            case BOW -> eq.setItemInMainHand(Kits.enchanted(Material.BOW, Enchantment.POWER, en, unb));
        }
        boolean melee = kind == Fighter.Kind.SWORD || kind == Fighter.Kind.AXE;
        if (melee) eq.setItemInOffHand(k >= 2 ? new ItemStack(Material.SHIELD) : null);
        else eq.setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        Kits.noDrops(e);
    }

    /** "mace:pro", "mace:3:pro", "elymace:god" ... */
    static Spec parseSpec(String s) {
        String[] p = s.split(":");
        if (p.length == 2) return new Spec(Fighter.Kind.parse(p[0]), 1, Fighter.skill(p[1]));
        if (p.length == 3) return new Spec(Fighter.Kind.parse(p[0]), Util.clamp(Integer.parseInt(p[1]), 1, 500), Fighter.skill(p[2]));
        throw new IllegalArgumentException("squad format is kind:skill or kind:count:skill, e.g. mace:pro or sword:4:good");
    }
}
