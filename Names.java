package dev.mannequinmaster;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Turns skin text into a list of usernames.
 * Tokens: a username, @online (players online now), @seen (everyone who has ever joined this server),
 * @file (plugins/MannequinMaster/usernames.txt), @random (online + seen + file, or a tiny built-in list).
 */
final class Names {
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_]{1,16}");
    // Short common words are almost always real accounts, so each gives a different player's skin.
    // Kept to about 120 names so the server does not hit Mojang's skin lookup rate limit.
    // Common words are almost always real accounts, so each gives a different skin. The server caches them.
    private static final String[] SKIN_POOL = ("Shadow Wolf Ghost Ninja Dragon Frost Blaze Storm Raven Viper Hunter Phantom Reaper Falcon Tiger Panda Fox "
        + "Bear Shark Cobra Phoenix Knight Wizard Rogue Archer Viking Samurai Pirate Zombie Creeper Ender Nether "
        + "Diamond Emerald Ruby Iron Gold Steel Stone Flame Ice Thunder Lightning Night Dark Light Moon Sun Star Sky "
        + "Ocean River Forest Desert Snow Rain Cloud Smoke Ash Ember Spark Pixel Glitch Cyber Neon Toxic Venom Chaos "
        + "Rage Fury Havoc Doom Rex Max Leo Ace Jack Alex Sam Luke Finn Kai Zed Nova Orion Atlas Apollo Zeus Thor "
        + "Loki Odin Hades Titan Goblin Troll Demon Angel Spirit Skull Bone Blade Arrow Sniper Tank Scout Medic "
        + "Captain King Adam Ben Carl Dan Eric Fred George Harry Ivan Jake Kevin Liam Mike Nick Oliver Paul Quinn "
        + "Ryan Steve Tom Victor Will Xander Yuri Zack Anna Bella Clara Diana Emma Fiona Grace Hanna Ivy Julia Kate "
        + "Lily Mia Nina Olivia Penny Rose Sara Tina Luna Aurora Banana Apple Mango Cookie Waffle Pancake Potato "
        + "Taco Pizza Donut Muffin Noodle Pickle Carrot Melon Peach Cherry Lemon Toast Bacon Cheese Honey Duck Goose "
        + "Penguin Otter Koala Sloth Llama Camel Moose Badger Beaver Hawk Eagle Owl Crow Bat Rat Cat Dog Frog Toad "
        + "Snake Lizard Turtle Whale Squid Rocket Comet Meteor Galaxy Cosmos Vortex Quartz Obsidian Amber Jade Onyx "
        + "Crystal Marble Copper Silver Bronze Cobalt Crimson Scarlet Azure Violet ").trim().split(" ");
    // first halves of made-up names
    private static final String[] PARTS_A = ("Dark Shadow Frost Mr The Just Its xX Crazy Lazy Silent Red Blue Toxic Epic Tiny Big Cool Salty Sneaky "
        + "Mystic Turbo Nova Iron Lil Happy Sad Angry Funny Sleepy Hungry Fast Slow Wild Calm Royal Super Mega Ultra "
        + "Hyper Pro Noob Real Not Only True Mad Bad Good Lucky Golden Silver Frozen Burning ").trim().split(" ");
    // second halves
    private static final String[] PARTS_B = ("Wolf Fox Steve Ninja Blade Panda Creeper Gamer Dragon Jake Lucas Matej Tomas Noah Ethan Sniper Potato "
        + "Waffle Duck Knight Ghost Storm Pickle Miner Bacon Kuba Leo Max Mango Reaper Kubik Vortex Pepa Danek "
        + "Ragnar Mikee Wolfik Toxa Bramble Zed Honza Ondra Filip Vojta Adam David Jirka Marek Petr Dominik Matyas "
        + "Stepan Alex Sam Finn Kai Liam Owen Mason Logan Hunter Viper Raven Falcon Tiger Bear Shark Cobra Phoenix "
        + "Wizard Archer Viking Samurai Pirate Zombie Builder Slayer Warrior Crafter Lord Boy Guy Dude Kid Cat Dog "
        + "Frog Penguin Koala Llama Moose Badger Owl Toast Cookie Noodle Melon ").trim().split(" ");

    /** A made-up gamer name that looks like a real player's and is not already in {@code used}. */
    static String randomName(Set<String> used) {
        for (int tries = 0; ; tries++) {
            String a = PARTS_A[Util.RND.nextInt(PARTS_A.length)], b = PARTS_B[Util.RND.nextInt(PARTS_B.length)];
            int num = Util.RND.nextInt(tries > 20 ? 10000 : 100);
            if (Util.RND.nextInt(5) == 0) num += 2000 + Util.RND.nextInt(20);
            String n = switch (Util.RND.nextInt(6)) {
                case 0 -> a + b;
                case 1 -> a + "_" + b;
                case 2 -> b + num;
                case 3 -> b.toLowerCase(Locale.ROOT) + a.toLowerCase(Locale.ROOT) + num;
                case 4 -> a + b + num;
                default -> "x" + b + "x" + num;
            };
            if (n.length() <= 16 && used.add(n)) return n;
        }
    }
    private Names() {}

    static List<String> resolve(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank() || raw.trim().equals("-")) return out;
        for (String tok : raw.split(",")) {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            switch (tok.toLowerCase(Locale.ROOT)) {
                case "@online" -> out.addAll(shuffled(online()));
                case "@seen" -> out.addAll(shuffled(seen()));
                case "@file" -> out.addAll(shuffled(fromFile()));
                case "@random" -> {     // random accounts from all of Minecraft, not just this server
                    Set<String> pool = new LinkedHashSet<>(Arrays.asList(SKIN_POOL));
                    pool.addAll(fromFile());
                    out.addAll(shuffled(new ArrayList<>(pool)));
                }
                default -> {
                    if (!VALID.matcher(tok).matches()) throw new IllegalArgumentException("bad skin name '" + tok + "'");
                    out.add(tok);
                }
            }
        }
        return out;
    }

    static boolean valid(String s) { return s != null && VALID.matcher(s).matches(); }

    private static List<String> shuffled(List<String> l) { List<String> c = new ArrayList<>(l); Collections.shuffle(c); return c; }

    private static List<String> online() {
        List<String> n = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (valid(p.getName())) n.add(p.getName());
        return n;
    }

    private static List<String> seen() {
        List<String> n = new ArrayList<>();
        for (OfflinePlayer p : Bukkit.getOfflinePlayers()) if (p.getName() != null && valid(p.getName())) n.add(p.getName());
        return n;
    }

    private static List<String> fromFile() {
        List<String> n = new ArrayList<>();
        Path f = MannequinMasterPlugin.get().getDataFolder().toPath().resolve("usernames.txt");
        try { for (String l : Files.readAllLines(f)) if (valid(l.trim())) n.add(l.trim()); } catch (IOException ignored) {}
        return n;
    }
}
