package dev.cim.paper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.*;
import java.util.function.Function;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.scheduler.BukkitRunnable;

/** Opt-in command roots owned by mods in the isolated server. */
final class LayerCommands implements Listener {
    private final CimPlugin plugin;
    private final Map<Inventory, View> views = new HashMap<>();
    private final Set<UUID> pending = new HashSet<>();
    private CompletableFuture<Void> queue = CompletableFuture.completedFuture(null);
    private record View(String root, int id, UUID owner) {}

    LayerCommands(CimPlugin plugin) {
        this.plugin = plugin;
    }

    void start() {
        var roots = new HashSet<String>();
        for (String root : System.getenv().getOrDefault("CIM_MOD_COMMANDS", "").split(",")) {
            if (root.matches("[a-z][a-z0-9_-]{0,63}")) roots.add(root);
        }
        if (roots.isEmpty()) return;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getPluginManager().registerEvents(new LayerPlacement(plugin, pending), plugin);
        new BukkitRunnable() {
            int retries = 0;
            @Override public void run() {
                roots.removeIf(LayerCommands.this::install);
                if (roots.isEmpty() || ++retries >= 180) {
                    if (!roots.isEmpty()) plugin.getLogger().warning("Unavailable NeoForge commands " + roots);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 20, 20);
    }

    @SuppressWarnings("unchecked")
    private JsonObject call(String request) {
        Object live = System.getProperties().get("cim.live");
        if (!(live instanceof Function<?, ?>)) return new JsonObject();
        String reply = ((Function<String, String>) live).apply("mod-command\t" + request);
        if (!reply.startsWith("{")) {
            plugin.getLogger().warning("NeoForge command failed: " + reply);
            return new JsonObject();
        }
        return JsonParser.parseString(reply).getAsJsonObject();
    }

    private boolean install(String root) {
        var map = Bukkit.getCommandMap();
        if (map.getCommand(root) != null) {
            plugin.getLogger().warning("Command already owned by Paper or a plugin: " + root);
            return true;
        }
        var info = call(root);
        if (!info.has("children")) return false;
        var names = new ArrayList<String>();
        info.getAsJsonArray("children").forEach(e -> names.add(e.getAsString()));
        map.register("neoforge", new Command(root) {
            @Override public boolean execute(CommandSender sender, String label, String[] args) {
                if (!(sender instanceof Player p) || args.length == 0
                        || (args.length == 1 && args[0].equalsIgnoreCase("help") && !names.contains("help"))) {
                    sender.sendMessage("NeoForge /" + root + " " + names);
                    return true;
                }
                String line = String.join(" ", args);
                if (line.chars().anyMatch(Character::isISOControl)) return false;
                if (pending.contains(p.getUniqueId())) {
                    p.sendMessage("A mod request is still running.");
                    return true;
                }
                p.closeInventory();
                request(p, root, "execute\t" + line, null);
                return true;
            }
            @Override public List<String> tabComplete(CommandSender sender, String label, String[] args) {
                return args.length == 1 ? names.stream().filter(n -> n.startsWith(args[0])).toList() : List.of();
            }
        });
        Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
        plugin.getLogger().info("Registered NeoForge /" + root + " " + names);
        return true;
    }

    // Queue closes behind any click already in flight and before the next command.
    private void enqueue(Runnable action) {
        queue = queue.handleAsync((ignored, failure) -> {
            if (failure != null) plugin.getLogger().log(java.util.logging.Level.WARNING, "Mod task failed", failure);
            action.run();
            return null;
        }, task -> Bukkit.getScheduler().runTaskAsynchronously(plugin, task));
    }

    // Snapshot Bukkit state on the main thread. The live protocol serializes access to
    // the isolated session, and mapping a cold menu can take many seconds.
    private void request(Player p, String root, String action, Inventory source) {
        UUID id = p.getUniqueId();
        if (!pending.add(id)) return;
        String query = root + "\t" + p.getUniqueId() + "\t" + p.getName() + "\t"
                + (p.getGameMode() == GameMode.CREATIVE ? "creative" : "survival")
                + "\t" + (p.isOp() ? "op" : "player") + "\t" + action;
        var original = p.getOpenInventory().getTopInventory();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pending.contains(id) && p.isOnline()) p.sendMessage("Loading /" + root + "…");
        }, 20);
        enqueue(() -> {
            JsonObject response;
            try {
                response = call(query);
            } catch (RuntimeException ex) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Mod command failed", ex);
                response = new JsonObject();
            }
            var reply = response;
            Bukkit.getScheduler().runTask(plugin, () -> {
                pending.remove(id);
                if (!p.isOnline() || !original.equals(p.getOpenInventory().getTopInventory())
                        || (source != null && !views.containsKey(source))) return;
                if (source != null && !reply.has("slots")) {
                    views.remove(source);
                    p.closeInventory();
                }
                display(p, root, reply);
            });
        });
    }

    private ItemStack stack(JsonObject item) {
        String host = item.get("host").getAsString();
        Material type = host.startsWith("minecraft:") ? Material.matchMaterial(host) : null;
        if (type == null || !type.isItem() || type.isAir()) return null;
        var stack = new ItemStack(type, Math.max(1, Math.min(type.getMaxStackSize(), item.get("count").getAsInt())));
        var meta = stack.getItemMeta();
        meta.displayName(net.kyori.adventure.text.Component.text(item.get("name").getAsString()));
        if (item.has("model")) {
            var model = meta.getCustomModelDataComponent();
            model.setFloats(List.of(item.get("model").getAsFloat()));
            meta.setCustomModelDataComponent(model);
        }
        String id = item.get("id").getAsString();
        if (!id.startsWith("minecraft:")) {
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "mod_id"),
                    org.bukkit.persistence.PersistentDataType.STRING, id);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private void display(Player p, String root, JsonObject result) {
        if (!result.has("messages")) {
            p.sendMessage("NeoForge command unavailable. Check the server log.");
            return;
        }
        result.getAsJsonArray("messages").forEach(e -> p.sendMessage(e.getAsString()));
        if (result.has("grants") && p.getGameMode() == GameMode.CREATIVE) {
            for (var entry : result.getAsJsonArray("grants")) {
                var grant = stack(entry.getAsJsonObject());
                if (grant == null) p.sendMessage("The mod did not provide a vanilla item.");
                else if (!p.getInventory().addItem(grant).isEmpty()) p.sendMessage("Inventory full.");
            }
        }
        if (!result.has("slots")) return;
        var slots = result.getAsJsonArray("slots");
        if (slots.isEmpty() || slots.size() > 54 || slots.size() % 9 != 0) {
            p.sendMessage("Unsupported NeoForge menu layout.");
            return;
        }
        var current = p.getOpenInventory().getTopInventory();
        var next = new View(root, result.get("id").getAsInt(), p.getUniqueId());
        boolean refresh = next.equals(views.get(current)) && current.getSize() == slots.size();
        var inventory = refresh ? current : Bukkit.createInventory(null, slots.size(), "/" + root);
        for (int i = 0; i < slots.size(); i++) {
            var item = slots.get(i).getAsJsonObject();
            inventory.setItem(i, item.has("id") ? stack(item) : null);
        }
        if (refresh) return;
        views.remove(current);
        views.put(inventory, next);
        if (p.openInventory(inventory) == null) views.remove(inventory);
    }

    @EventHandler public void click(InventoryClickEvent e) {
        var inv = e.getView().getTopInventory();
        var view = views.get(inv);
        if (view == null) return;
        e.setCancelled(true);
        int index = e.getRawSlot();
        if (!(e.getWhoClicked() instanceof Player p) || !p.getUniqueId().equals(view.owner())
                || index < 0 || index >= inv.getSize() || !e.isLeftClick()) return;
        String action = "click\t" + view.id() + "\t" + index + "\t" + (e.isShiftClick() ? "shift" : "normal");
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (views.get(inv) != view || !p.isOnline()) return;
            request(p, view.root(), action, inv);
        });
    }

    @EventHandler public void drag(InventoryDragEvent e) {
        if (views.containsKey(e.getView().getTopInventory())) e.setCancelled(true);
    }

    @EventHandler public void close(InventoryCloseEvent e) {
        var view = views.remove(e.getInventory());
        if (view == null) return;
        String query = view.root() + "\t" + view.owner() + "\t" + e.getPlayer().getName()
                + "\t" + (e.getPlayer().getGameMode() == GameMode.CREATIVE ? "creative" : "survival")
                + "\tplayer\tclose";
        enqueue(() -> call(query));
    }
}
