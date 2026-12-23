package dev.cim.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** Dispatch explicitly enabled mod roots through NeoForge's own command tree. */
final class ModCommands {
    // A mod can supply a public static ItemStack -> ItemStack conversion for vanilla clients.
    private static java.lang.reflect.Method mapper;

    private static JsonObject describe(ItemStack stack) throws Exception {
        JsonObject item = new JsonObject();
        if (stack.isEmpty()) return item;
        String hook = System.getenv("CIM_ITEM_MAPPER");
        ItemStack wire = stack;
        if (hook != null && !hook.isBlank()) {
            if (mapper == null) {
                int sep = hook.lastIndexOf('#');
                Class<?> owner = Class.forName(hook.substring(0, sep), true, ModCommands.class.getClassLoader());
                mapper = owner.getMethod(hook.substring(sep + 1), ItemStack.class);
            }
            wire = (ItemStack) mapper.invoke(null, stack.copy());
        }
        item.addProperty("id", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        item.addProperty("host", BuiltInRegistries.ITEM.getKey(wire.getItem()).toString());
        item.addProperty("name", wire.getHoverName().getString());
        item.addProperty("count", wire.getCount());
        var model = wire.get(DataComponents.CUSTOM_MODEL_DATA);
        if (model != null) item.addProperty("model", model.value());
        return item;
    }

    static String run(String[] head) throws Exception {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isReady()) return "{}";
        var dispatcher = server.getCommands().getDispatcher();
        var result = new JsonObject();
        var root = dispatcher.getRoot().getChild(head[1]);
        if (root == null) return "{}";
        var children = new JsonArray();
        for (var child : root.getChildren()) children.add(child.getName());
        result.add("children", children);
        if (head.length == 2) return result.toString();
        var player = LiveMenus.session(UUID.fromString(head[2]), head[3]);
        player.commandMessages.clear();
        ((SessionServerPlayer.SessionMode) player.gameMode).sync("creative".equals(head[4]) ? GameType.CREATIVE : GameType.SURVIVAL);
        int permission = "op".equals(head[5]) ? 2 : 0;
        var source = server.createCommandSourceStack().withEntity(player)
                .withPermission(permission).withSource(player);
        if ("execute".equals(head[6])) {
            player.closeContainer();
            String command = head[1] + (head.length > 7 ? " " + head[7] : "");
            try {
                result.addProperty("result", dispatcher.execute(command, source));
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
                player.commandMessages.add(ex.getMessage());
            }
        } else if ("click".equals(head[6])) {
            var menu = player.opened();
            int slot = Integer.parseInt(head[8]);
            if (menu == null || menu.containerId != Integer.parseInt(head[7])
                    || slot < 0 || slot >= menu.slots.size() - 36) return "{}";
            var inventory = player.getInventory();
            var before = inventory.items.stream().map(ItemStack::copy).toList();
            player.setShiftKeyDown("shift".equals(head[9]));
            try {
                menu.clicked(slot, 0, player.isShiftKeyDown() ? ClickType.QUICK_MOVE : ClickType.PICKUP, player);
            } finally {
                player.setShiftKeyDown(false);
            }
            // Only transfer newly granted stacks in creative. Never copy a session inventory wholesale.
            if (player.isCreative()) {
                var grants = new JsonArray();
                for (int i = 0; i < before.size(); i++) {
                    var current = inventory.items.get(i);
                    var prior = before.get(i);
                    int added = current.getCount() - prior.getCount();
                    if (added > 0 && (prior.isEmpty() || ItemStack.isSameItemSameComponents(prior, current))) {
                        grants.add(describe(current.copyWithCount(added)));
                        inventory.items.set(i, prior);
                    }
                }
                result.add("grants", grants);
            }
        } else {
            player.closeContainer();
            return "{}";
        }
        var messages = new JsonArray();
        player.commandMessages.forEach(messages::add);
        result.add("messages", messages);
        var menu = player.opened();
        if (menu != null) {
            result.addProperty("id", menu.containerId);
            var slots = new JsonArray();
            for (int i = 0; i < menu.slots.size() - 36; i++) {
                slots.add(describe(menu.getSlot(i).getItem()));
            }
            result.add("slots", slots);
        }
        return result.toString();
    }
}
