package dev.cim.paper;

import java.util.*;
import java.util.function.Function;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

/** Ask the live item's useOn implementation to validate creative single-block placement. */
final class LayerPlacement implements Listener {
    private final CimPlugin plugin;
    private final LayerBlocks blocks;
    private final Set<UUID> pending;
    private final NamespacedKey itemId, state, data;

    LayerPlacement(CimPlugin plugin, Set<UUID> pending) {
        this.plugin = plugin;
        this.pending = pending;
        itemId = new NamespacedKey(plugin, "mod_id");
        state = new NamespacedKey(plugin, "placed_state");
        data = new NamespacedKey(plugin, "placed_be");
        blocks = new LayerBlocks(plugin, state, data, pending);
    }

    private ItemDisplay display(Block block) {
        if (block.getType() != Material.BARRIER) return null;
        for (var entity : block.getWorld().getNearbyEntities(block.getLocation().add(.5,.5,.5), .45,.45,.45)) {
            if (entity instanceof ItemDisplay d && d.getPersistentDataContainer().has(state)
                    && d.getLocation().getBlock().equals(block)) return d;
        }
        return null;
    }

    private String blockState(Block block) {
        var d = display(block);
        return d == null ? block.getBlockData().getAsString()
                : d.getPersistentDataContainer().get(state, PersistentDataType.STRING);
    }

    private void appendNeighbours(StringBuilder request, Block target) {
        for (int x=-1; x<=1; x++) for (int y=-1; y<=1; y++) for (int z=-1; z<=1; z++) {
            if (x==0 && y==0 && z==0) continue;
            var b = target.getRelative(x,y,z);
            if (b.getY() < b.getWorld().getMinHeight() || b.getY() >= b.getWorld().getMaxHeight()
                    || !b.getWorld().isChunkLoaded(b.getX() >> 4,b.getZ() >> 4) || b.getType().isAir()) continue;
            request.append("\nnb\t").append(b.getX()).append('\t').append(b.getY()).append('\t')
                    .append(b.getZ()).append('\t').append(blockState(b));
        }
    }

    static String blockId(String serialized) {
        int end = serialized.indexOf('[');
        return end < 0 ? serialized : serialized.substring(0, end);
    }

    @SuppressWarnings("unchecked")
    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.useInteractedBlock() == Event.Result.DENY) return;
        var block = event.getClickedBlock();
        if (block == null || block.getType() != Material.BARRIER) return;
        var player = event.getPlayer();
        if (player.getGameMode() != GameMode.CREATIVE) return;
        var held = event.getItem();
        if (held != null && held.getType().isBlock()) return;
        var d = display(block);
        if (d == null) return;
        String stack = "-";
        if (held != null && !held.getType().isAir()) {
            String id = held.hasItemMeta() ? held.getItemMeta().getPersistentDataContainer()
                    .get(itemId, PersistentDataType.STRING) : null;
            if (id == null) id = held.getType().getKey().toString();
            if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) return;
            stack = "{\"id\":\"" + id + "\",\"count\":1}";
        }
        event.setCancelled(true);
        if (!pending.isEmpty()) return;
        Object live = System.getProperties().get("cim.live");
        if (!(live instanceof Function<?, ?>)) return;
        var tags = d.getPersistentDataContainer();
        String original = tags.get(state, PersistentDataType.STRING);
        String saved = tags.get(data, PersistentDataType.STRING);
        var feet = player.getLocation();
        var hit = event.getInteractionPoint();
        if (hit == null) hit = block.getLocation().add(.5,.5,.5);
        var request = new StringBuilder("use-on\t").append(player.getUniqueId()).append('\t')
                .append(player.getName()).append('\t').append(block.getX()).append('\t')
                .append(block.getY()).append('\t').append(block.getZ()).append('\t')
                .append(event.getBlockFace().name().toLowerCase(Locale.ROOT)).append('\t')
                .append(blockId(original)).append('\t').append(player.isSneaking() ? 1 : 0);
        for (double value : new double[]{hit.getX(),hit.getY(),hit.getZ(),feet.getX(),feet.getY(),
                feet.getZ(),feet.getYaw(),feet.getPitch()}) request.append('\t').append(value);
        request.append("\ninv\t0\t").append(stack);
        request.append("\nnb\t").append(block.getX()).append('\t').append(block.getY())
                .append('\t').append(block.getZ()).append('\t').append(original);
        if (saved != null) request.append("\nclickbe\t").append(saved);
        appendNeighbours(request, block);
        String reply = ((Function<String,String>) live).apply(request.toString());
        String next = original, nextData = saved;
        boolean primary = false;
        for (String line : reply.split("\n")) {
            if (line.startsWith("placed\t")) {
                var f = line.split("\t",6);
                primary = f.length == 6 && f[1].equals(blockId(original))
                        && Integer.parseInt(f[2]) == block.getX() && Integer.parseInt(f[3]) == block.getY()
                        && Integer.parseInt(f[4]) == block.getZ();
                if (primary) next = f[5];
            } else if (line.startsWith("usedbe\t")) nextData = line.substring(7);
            else if (primary && line.startsWith("placedbe\t")) nextData = line.substring(9);
            else if (line.startsWith("menu\t")) player.sendMessage("This mod screen is not supported yet.");
            else if (line.startsWith("error")) player.sendMessage("NeoForge could not use " + blockId(original));
        }
        if (!next.equals(original) || !Objects.equals(saved, nextData)) {
            tags.set(state, PersistentDataType.STRING, next);
            if (nextData != null) tags.set(data, PersistentDataType.STRING, nextData);
            player.sendActionBar(net.kyori.adventure.text.Component.text(next));
        }
    }

    @SuppressWarnings("unchecked")
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        var held = event.getItemInHand();
        if (!held.hasItemMeta()) return;
        String id = held.getItemMeta().getPersistentDataContainer().get(itemId, PersistentDataType.STRING);
        if (id == null) return;
        var player = event.getPlayer();
        var target = event.getBlockPlaced();
        var clicked = event.getBlockAgainst();
        // When replacing grass, Paper reports the target itself as the clicked
        // block. Seed the supporting cell below it so useOn sees a free target.
        if (clicked.equals(target) && target.getY() > target.getWorld().getMinHeight()) {
            clicked = target.getRelative(org.bukkit.block.BlockFace.DOWN);
        }
        var face = clicked.getFace(target);
        event.setCancelled(true);
        if (!target.getWorld().equals(Bukkit.getWorlds().getFirst()) || !event.canBuild() || player.getGameMode() != GameMode.CREATIVE
                || event instanceof BlockMultiPlaceEvent || face == null || !face.isCartesian()
                || !id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            player.sendMessage("This placement requires a single block in creative mode.");
            return;
        }
        if (!pending.isEmpty()) {
            player.sendMessage("Wait for the mod menu to finish loading.");
            return;
        }
        Object live = System.getProperties().get("cim.live");
        if (!(live instanceof Function<?, ?>)) return;
        var feet = player.getLocation();
        var hit = clicked.getLocation().add(.5,.5,.5).add(face.getDirection().multiply(.5));
        var request = new StringBuilder("use-on\t").append(player.getUniqueId()).append('\t')
                .append(player.getName()).append('\t').append(clicked.getX()).append('\t')
                .append(clicked.getY()).append('\t').append(clicked.getZ()).append('\t')
                .append(face.name().toLowerCase(Locale.ROOT)).append("\t-\t")
                .append(player.isSneaking() ? 1 : 0);
        for (double value : new double[]{hit.getX(),hit.getY(),hit.getZ(),feet.getX(),feet.getY(),
                feet.getZ(),feet.getYaw(),feet.getPitch()}) request.append('\t').append(value);
        request.append("\ninv\t0\t{\"id\":\"").append(id).append("\",\"count\":1}");
        appendNeighbours(request, target);
        String reply = ((Function<String,String>) live).apply(request.toString());
        String placed = null, be = null;
        var neighbours = new HashMap<ItemDisplay,String>();
        boolean primary = false;
        for (String line : reply.split("\n")) {
            if (line.startsWith("placed\t")) {
                var fields = line.split("\t", 6);
                if (fields.length != 6) return;
                int dx = Integer.parseInt(fields[2]) - target.getX();
                int dy = Integer.parseInt(fields[3]) - target.getY();
                int dz = Integer.parseInt(fields[4]) - target.getZ();
                primary = dx == 0 && dy == 0 && dz == 0;
                if (primary && placed == null && !fields[1].startsWith("minecraft:")) {
                    placed = fields[5];
                    continue;
                }
                // A fence or pane updates the connection flags of adjacent blocks.
                // Accept state changes only for the same existing mod block.
                if (!primary && Math.abs(dx) <= 1 && Math.abs(dy) <= 1 && Math.abs(dz) <= 1) {
                    var adjacent = target.getRelative(dx, dy, dz);
                    var other = display(adjacent);
                    if (other != null && blockId(blockState(adjacent)).equals(fields[1])) {
                        neighbours.put(other, fields[5]);
                        continue;
                    }
                }
                player.sendMessage("Unsupported multi-block or redirected placement.");
                return;
            } else if (primary && line.startsWith("placedbe\t")) be = line.substring(9);
        }
        if (placed == null) {
            player.sendMessage("NeoForge did not place " + id + " here.");
            if (reply.startsWith("error")) plugin.getLogger().warning("Placement of " + id + " failed: " + reply.lines().findFirst().orElse(""));
            return;
        }
        var model = held.clone();
        model.setAmount(1);
        String saved = placed, entityData = be;
        target.setType(Material.BARRIER, false);
        event.setCancelled(false);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (event.isCancelled() || target.getType() != Material.BARRIER || display(target) != null) return;
            var anchor = target.getWorld().spawn(target.getLocation().add(.5,.5,.5), ItemDisplay.class, d -> {
                d.setItemStack(model);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.getPersistentDataContainer().set(state, PersistentDataType.STRING, saved);
                if (entityData != null) d.getPersistentDataContainer().set(data, PersistentDataType.STRING, entityData);
            });
            blocks.track(anchor);
            neighbours.forEach((other, next) -> {
                if (other.isValid()) {
                    other.getPersistentDataContainer().set(state, PersistentDataType.STRING, next);
                    blocks.track(other);
                }
            });
            plugin.getLogger().fine("NeoForge placed " + saved + " at " + target.getLocation());
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent event) {
        var d = display(event.getBlock());
        if (d != null) Bukkit.getScheduler().runTask(plugin, () -> {
            if (!event.isCancelled() && event.getBlock().getType() != Material.BARRIER) {
                blocks.forget(d);
                d.remove();
            }
        });
    }
}
