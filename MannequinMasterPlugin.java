package dev.mannequinmaster;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Team;

public final class MannequinMasterPlugin extends JavaPlugin implements Listener {
    private static MannequinMasterPlugin instance;
    private Bots bots;
    private Squads squads;
    private Actors actors;
    private Recorder recorder;
    private Scripts scripts;
    private MmCommand command;
    private Gui gui;
    private Works works;
    private Runnable stopVoice;

    static MannequinMasterPlugin get() { return instance; }
    Bots bots() { return bots; }
    Squads squads() { return squads; }
    Actors actors() { return actors; }
    Recorder recorder() { return recorder; }
    Scripts scripts() { return scripts; }
    MmCommand command() { return command; }
    Gui gui() { return gui; }
    Works works() { return works; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        for (String s : new String[]{"example-smp", "hunter-ambush"}) {
            if (!new File(getDataFolder(), "scripts/" + s + ".txt").exists()) saveResource("scripts/" + s + ".txt", false);
        }

        bots = new Bots(this);
        squads = new Squads(this);
        actors = new Actors(this);
        recorder = new Recorder(this);
        scripts = new Scripts(this);
        command = new MmCommand(this);
        gui = new Gui(this);
        works = new Works(this);
        if (getServer().getPluginManager().getPlugin("voicechat") != null) {
            VoiceControl voice = VoiceControl.start(this);
            if (voice != null) stopVoice = voice::stop;
        }
        bots.sweepOrphans();

        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(recorder, this);
        getServer().getPluginManager().registerEvents(gui, this);

        // one tick loop drives every bot and the recorder
        getServer().getScheduler().runTaskTimer(this, () -> { recorder.tick(); bots.tick(); }, 1L, 1L);

        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
            event.registrar().register("mm", "MannequinMaster: armies, pro hunters, recordings and actors", List.of("mannequin", "army"), command));
        getLogger().info("MannequinMaster ready. Use /mm help or /mm gui.");
    }

    @Override
    public void onDisable() {
        if (stopVoice != null) stopVoice.run();
        if (bots != null) bots.removeEverything();
        try {
            for (Team t : new ArrayList<>(Bukkit.getScoreboardManager().getMainScoreboard().getTeams()))
                if (t.getName().startsWith("mm_")) t.unregister();
        } catch (RuntimeException ignored) {}
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Session.forget(e.getPlayer().getUniqueId());
        if (getConfig().getBoolean("bots.remove-on-owner-quit", true)) bots.removeAll(e.getPlayer().getUniqueId());
    }

    private static Entity attacker(Entity d) {
        return d instanceof Projectile pr && pr.getShooter() instanceof Entity shooter ? shooter : d;
    }

    /** Soldiers of one army can't hurt each other. You CAN hit your own army (turn that off with army.owner-can-hit). */
    @EventHandler(ignoreCancelled = true)
    public void onFriendlyFire(EntityDamageByEntityEvent e) {
        Bot soldier = bots.find(attacker(e.getDamager()));
        if (soldier != null && soldier.group.equals("army") && e.getEntity() instanceof Player mate && squads.onSide(mate, soldier.team)) { e.setCancelled(true); return; }
        Bot victim = bots.find(e.getEntity());
        if (victim == null || !victim.group.equals("army")) return;
        Entity d = attacker(e.getDamager());
        Bot by = bots.find(d);
        if ((d.getUniqueId().equals(victim.owner) && !getConfig().getBoolean("army.owner-can-hit", true))
            || (by != null && by.group.equals("army") && by.owner.equals(victim.owner) && by.team.equals(victim.team))) e.setCancelled(true);
    }

    /** Hit a soldier and the soldiers around him fight back (never against their owner). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSoldierAttacked(EntityDamageByEntityEvent e) {
        if (!getConfig().getBoolean("army.defend-itself", true)) return;
        Bot b = bots.find(e.getEntity());
        if (b == null || !b.group.equals("army")) return;
        if (!(attacker(e.getDamager()) instanceof LivingEntity foe) || foe.getUniqueId().equals(b.owner)) return;
        Bot by = bots.find(foe);
        if (by != null && by.owner.equals(b.owner) && by.team.equals(b.team)) return;
        if (foe instanceof Player && foe.hasPermission("mannequinmaster.immune")) return;
        squads.defend(b, foe);
    }

    /** "Kill who I hit" mode. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnerHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim)) return;
        if (!(attacker(e.getDamager()) instanceof Player p) || victim.equals(p) || !Session.of(p).hitMode) return;
        Bot b = bots.find(victim);
        if (b != null && b.group.equals("army") && b.owner.equals(p.getUniqueId())) return;
        if (victim.hasPermission("mannequinmaster.immune") && victim instanceof Player) return;
        squads.assault(p, victim);
    }

    /** Let vanilla knockback play out for a few ticks when a bot is hit. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBotHurt(EntityDamageByEntityEvent e) {
        Bot b = bots.find(e.getEntity());
        if (b == null) return;
        if (getConfig().getBoolean("fx.knockback", true)) b.knock = 6;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        Bot b = bots.find(e.getEntity());
        if (b == null) return;
        if (!getConfig().getBoolean("bots.drop-items", false)) { e.getDrops().clear(); e.setDroppedExp(0); }
        if (getConfig().getBoolean("bots.broadcast-deaths", true) && !b.silentDeath) {
            Component victim = actors.nameOf(b);
            Component killer = null;
            if (e.getEntity().getLastDamageCause() instanceof EntityDamageByEntityEvent hit) {
                Entity d = attacker(hit.getDamager());
                Bot by = bots.find(d);
                if (by != null) killer = actors.nameOf(by);
                else if (d instanceof Player kp) killer = kp.name();
            }
            Bukkit.broadcast(killer != null
                ? Component.translatable("death.attack.player", victim, killer)
                : Component.translatable("death.attack.generic", victim));
        }
        actors.dropFromTeams(b);
        bots.forget(b);
    }
}
