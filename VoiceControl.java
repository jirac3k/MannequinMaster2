package dev.mannequinmaster;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.vosk.Model;
import org.vosk.Recognizer;

/**
 * Voice orders through Simple Voice Chat. Speech is recognised ON YOUR SERVER with the offline Vosk engine
 * (nothing is sent to any online service and no audio is saved). Only players who may use /mm are listened to.
 */
final class VoiceControl implements VoicechatPlugin {
    private static final class Talk {
        OpusDecoder decoder; Recognizer recognizer; long last; boolean open;
    }

    private final MannequinMasterPlugin plugin;
    private final Map<String, String> phrases = new LinkedHashMap<>();
    private final Map<UUID, Talk> talks = new HashMap<>();             // only touched on the worker thread
    private final Set<UUID> allowed = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private VoicechatApi api;
    private Model model;

    private VoiceControl(MannequinMasterPlugin plugin) { this.plugin = plugin; }

    /** Returns null (and says why in the log) if voice control can't start. */
    static VoiceControl start(MannequinMasterPlugin plugin) {
        if (!plugin.getConfig().getBoolean("voice.enabled", true)) return null;
        File dir = new File(plugin.getDataFolder(), plugin.getConfig().getString("voice.model-folder", "voice-model"));
        if (!new File(dir, "am").isDirectory()) {
            plugin.getLogger().warning("Voice control is off: put a Vosk model in " + dir.getPath() + " (see GUIDE.md).");
            return null;
        }
        BukkitVoicechatService service = plugin.getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) return null;
        VoiceControl v = new VoiceControl(plugin);
        try { v.model = new Model(dir.getAbsolutePath()); }
        catch (Exception | UnsatisfiedLinkError e) { plugin.getLogger().warning("Voice model failed to load: " + e); return null; }
        v.loadPhrases();
        service.registerPlugin(v);
        v.worker.scheduleAtFixedRate(v::finishQuiet, 200, 200, TimeUnit.MILLISECONDS);
        Bukkit.getScheduler().runTaskTimer(plugin, v::refreshAllowed, 1L, 40L);   // permissions are checked on the main thread
        plugin.getLogger().info("Voice control ready with " + v.phrases.size() + " phrases.");
        return v;
    }

    private void loadPhrases() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("voice.phrases");
        if ((s == null || s.getKeys(false).isEmpty()) && plugin.getConfig().getDefaults() != null)
            s = plugin.getConfig().getDefaults().getConfigurationSection("voice.phrases");
        if (s != null) for (String k : s.getKeys(false)) phrases.put(k.toLowerCase(Locale.ROOT), s.getString(k));
    }

    void refreshAllowed() {
        Set<UUID> now = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("mannequinmaster.use")) now.add(p.getUniqueId());
        allowed.retainAll(now);
        allowed.addAll(now);
    }

    void stop() { worker.shutdownNow(); }

    @Override public String getPluginId() { return "mannequinmaster"; }
    @Override public void initialize(VoicechatApi api) { this.api = api; }
    @Override public void registerEvents(EventRegistration registration) { registration.registerEvent(MicrophonePacketEvent.class, this::onMic); }

    private void onMic(MicrophonePacketEvent event) {
        VoicechatConnection c = event.getSenderConnection();
        if (c == null) return;
        UUID id = c.getPlayer().getUuid();
        if (!allowed.contains(id)) return;
        byte[] data = event.getPacket().getOpusEncodedData();
        byte[] copy = data.clone();
        worker.execute(() -> hear(id, copy));
    }

    private void hear(UUID id, byte[] opus) {
        try {
            Talk t = talks.get(id);
            if (t == null) {
                t = new Talk();
                t.decoder = api.createDecoder();
                t.recognizer = recognizer();
                talks.put(id, t);
            }
            if (opus.length == 0) { finish(id, t); return; }           // push-to-talk released
            short[] pcm = t.decoder.decode(opus);                       // 48 kHz
            short[] small = new short[pcm.length / 3];                  // 16 kHz for the recogniser
            for (int i = 0; i < small.length; i++) small[i] = (short) ((pcm[i * 3] + pcm[i * 3 + 1] + pcm[i * 3 + 2]) / 3);
            t.last = System.currentTimeMillis();
            t.open = true;
            if (t.recognizer.acceptWaveForm(small, small.length)) run(id, t.recognizer.getResult());
        } catch (Exception e) { plugin.getLogger().warning("Voice: " + e); }
    }

    private Recognizer recognizer() throws Exception {
        StringBuilder grammar = new StringBuilder("[");
        for (String p : phrases.keySet()) grammar.append('"').append(p.replace("\"", "")).append("\",");
        grammar.append("\"[unk]\"]");
        try { return new Recognizer(model, 16000f, grammar.toString()); }
        catch (Exception e) { return new Recognizer(model, 16000f); }   // some models don't support a fixed word list
    }

    private void finishQuiet() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Talk> e : talks.entrySet())
            if (e.getValue().open && now - e.getValue().last > 600) finish(e.getKey(), e.getValue());
    }

    private void finish(UUID id, Talk t) {
        if (!t.open) return;
        t.open = false;
        run(id, t.recognizer.getFinalResult());
        t.decoder.resetState();
    }

    private void run(UUID id, String json) {
        int a = json.indexOf("\"text\"");
        if (a < 0) return;
        int from = json.indexOf('"', json.indexOf(':', a) + 1), to = json.indexOf('"', from + 1);
        if (from < 0 || to < 0) return;
        String heard = " " + json.substring(from + 1, to).toLowerCase(Locale.ROOT) + " ";
        String best = null;
        for (String p : phrases.keySet())
            if (heard.contains(" " + p + " ") && (best == null || p.length() > best.length())) best = p;
        if (best == null) return;
        String phrase = best, command = phrases.get(best);
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.hasPermission("mannequinmaster.use")) return;
            p.sendActionBar(net.kyori.adventure.text.Component.text("Heard: " + phrase));
            plugin.command().run(p, command.split(" "));
        });
    }
}
