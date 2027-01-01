package dev.mannequinmaster;

import java.util.*;
import org.bukkit.entity.Player;

/** Per-player settings (GUI choices, waypoints, hunter loadout). Lives in memory only. */
final class Session {
    private static final Map<UUID, Session> ALL = new HashMap<>();

    int count = 8;
    Formation formation = Formation.WEDGE;
    double spacing = 2.0;
    int kit = 6;                          // index into Kits.MATS (6 = netherite)
    int skinMode = 0;                     // 0 @random, 1 @online, 2 @seen, 3 default skin
    final List<double[]> path = new ArrayList<>();
    Fighter.Kind[] kinds = {Fighter.Kind.MACE, Fighter.Kind.CART, Fighter.Kind.SWORD};
    int[] skills = {3, 3, 3};            // pro
    UUID target;
    boolean trim = true;
    boolean hitMode = false;             // army kills whoever you hit
    int warArmy = 1, warCount = 5, warSkill = 3;     // armies menu
    Fighter.Kind warKind = Fighter.Kind.MACE;

    static Session of(Player p) { return ALL.computeIfAbsent(p.getUniqueId(), k -> new Session()); }
    static void forget(UUID id) { ALL.remove(id); }

    String skinSpec() {
        return switch (skinMode) { case 1 -> "@online"; case 2 -> "@seen"; case 3 -> ""; default -> "@random"; };
    }
}
