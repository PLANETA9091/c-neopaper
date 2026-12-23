package dev.cim.paper;

import java.util.*;
import java.util.function.Function;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.event.*;
import org.bukkit.event.world.*;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.persistence.PersistentDataType;

/** Loaded display anchors in the primary world. The layer owns the live block entities. */
final class LayerBlocks implements Listener {
    private final CimPlugin plugin;
    private final NamespacedKey state, data;
    private final Set<UUID> pending;
    private final Map<Block, ItemDisplay> loaded = new HashMap<>();
    private final Set<Block> adopted = new HashSet<>();
    private final Set<Block> changed = new HashSet<>();
    private final Set<Block> removed = new HashSet<>();
    private int ticks;
    private boolean ready;
    private String previousError;

    LayerBlocks(CimPlugin plugin, NamespacedKey state, NamespacedKey data, Set<UUID> pending) {
        this.plugin = plugin;
        this.state = state;
        this.data = data;
        this.pending = pending;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
    }

    private static String at(Block b) {
        return b.getX() + "\t" + b.getY() + "\t" + b.getZ();
    }

    @SuppressWarnings("unchecked")
    private String call(String query) {
        Object live = System.getProperties().get("cim.live");
        if (!(live instanceof Function<?, ?>)) return "";
        String reply = ((Function<String,String>) live).apply(query);
        if (reply.startsWith("error") && !reply.equals(previousError)) {
            previousError = reply;
            plugin.getLogger().warning("NeoForge block update failed: " + reply.lines().findFirst().orElse(""));
        }
        return reply;
    }

    void track(ItemDisplay d) {
        if (!d.getWorld().equals(Bukkit.getWorlds().getFirst()) || !d.getPersistentDataContainer().has(state)) return;
        Block b = d.getLocation().getBlock();
        loaded.put(b, d);
        changed.add(b);
    }

    private void save(ItemDisplay d, String reply) {
        if (reply.startsWith("be\t")) {
            d.getPersistentDataContainer().set(data, PersistentDataType.STRING, reply.lines().findFirst().orElseThrow().substring(3));
        }
    }

    void forget(ItemDisplay d) {
        var b = d.getLocation().getBlock();
        if (!loaded.remove(b, d)) return;
        changed.remove(b);
        if (adopted.remove(b)) removed.add(b);
    }

    @EventHandler public void load(EntitiesLoadEvent event) {
        for (var entity : event.getEntities()) if (entity instanceof ItemDisplay d) track(d);
    }

    @EventHandler public void unload(EntitiesUnloadEvent event) {
        for (var entity : event.getEntities()) {
            if (!(entity instanceof ItemDisplay d)) continue;
            var b = d.getLocation().getBlock();
            if (!loaded.remove(b, d)) continue;
            changed.remove(b);
            if (adopted.remove(b)) {
                if (pending.isEmpty()) save(d, call("release\t" + at(b)));
                else removed.add(b);
            }
        }
    }

    @EventHandler public void disable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin || !pending.isEmpty()) return;
        for (var b : adopted) save(loaded.get(b), call("release\t" + at(b)));
    }

    private void tick() {
        // Cold menu mapping holds the live protocol lock. Never block Paper waiting for it.
        if (!pending.isEmpty()) return;
        if (!ready) {
            if (Bukkit.getWorlds().isEmpty() || !call("ready").startsWith("ready")) return;
            ready = true;
            for (var d : Bukkit.getWorlds().getFirst().getEntitiesByClass(ItemDisplay.class)) track(d);
        }
        if (loaded.isEmpty() && removed.isEmpty()) return;
        var query = new StringBuilder("tick\t-");
        for (var b : removed) {
            call("release\t" + at(b) + "\tgone");
            query.append("\nneighbour\t").append(at(b)).append("\tminecraft:air");
        }
        removed.clear();
        for (var b : changed) {
            var d = loaded.get(b);
            if (d == null || !d.isValid() || b.getType() != Material.BARRIER) continue;
            var tags = d.getPersistentDataContainer();
            String text = tags.get(state, PersistentDataType.STRING);
            String id = LayerPlacement.blockId(text);
            String be = adopted.contains(b) ? null : tags.get(data, PersistentDataType.STRING);
            var result = call("adopt\t" + at(b) + "\t" + id + "\t" + text + (be == null ? "" : "\nbe\t" + be));
            if (result.startsWith("adopted")) {
                adopted.add(b);
                query.append("\nneighbour\t").append(at(b)).append('\t').append(id);
            }
        }
        changed.clear();
        String reply = call(query.toString());
        if (++ticks == 1 || ticks % 1200 == 0) {
            plugin.getLogger().info("NeoForge loaded blocks=" + adopted.size() + " " + reply.lines().findFirst().orElse(""));
        }
        if (reply.contains("\nplaced\t")) {
            var world = Bukkit.getWorlds().getFirst();
            for (String line : reply.split("\n")) {
                if (!line.startsWith("placed\t")) continue;
                var f = line.split("\t", 6);
                if (f.length != 6) continue;
                var block = world.getBlockAt(Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]));
                var d = loaded.get(block);
                if (d == null) continue;
                var tags = d.getPersistentDataContainer();
                if (f[1].equals(LayerPlacement.blockId(tags.get(state, PersistentDataType.STRING)))) {
                    tags.set(state, PersistentDataType.STRING, f[5]);
                }
            }
        }
        if (ticks % 100 == 0) {
            for (var b : List.copyOf(adopted)) {
                var d = loaded.get(b);
                if (!d.isValid() || b.getType() != Material.BARRIER) {
                    forget(d);
                    d.remove();
                } else save(d, call("save\t" + at(b)));
            }
        }
    }
}
