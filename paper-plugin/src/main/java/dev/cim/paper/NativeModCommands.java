package dev.cim.paper;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import dev.cim.paper.CimPlugin;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.event.server.ServerLoadEvent;

final class NativeModCommands
implements Listener {
    private static final String ID = "[a-z0-9_.-]+:[a-z0-9_./-]+";
    private static final Pattern LOCATE_BIOME = Pattern.compile("(?:minecraft:)?locate +biome +(" + ID + ") *");
    /** Senders with a modded locate still running: one at a time per sender (main thread only). */
    private final java.util.Set<String> locating = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final CimPlugin plugin;
    private final List<String> biomes;
    private final List<String> structures;

    NativeModCommands(CimPlugin plugin) {
        this.plugin = plugin;
        TreeSet<String> biomeIds = new TreeSet<>();
        TreeSet<String> structureIds = new TreeSet<>();
        Path mods = Path.of("mods", new String[0]);
        if (Files.isDirectory(mods, new LinkOption[0])) {
            try (Stream<Path> files = Files.list(mods);){
                for (Path jar : files.filter(p -> p.toString().endsWith(".jar")).toList()) {
                    try (ZipFile zip = new ZipFile(jar.toFile());){
                        zip.stream().forEach(entry -> {
                            NativeModCommands.addResource(entry.getName(), "worldgen/biome", biomeIds);
                            NativeModCommands.addResource(entry.getName(), "worldgen/structure", structureIds);
                        });
                    }
                    catch (IOException e) {
                        plugin.getLogger().warning("Could not scan command resources in " + String.valueOf(jar) + ": " + String.valueOf(e));
                    }
                }
            }
            catch (IOException e) {
                plugin.getLogger().warning("Could not list mod jars for command suggestions: " + String.valueOf(e));
            }
        }
        this.biomes = List.copyOf(biomeIds);
        this.structures = List.copyOf(structureIds);
    }

    private static void addResource(String name, String directory, Collection<String> ids) {
        if (!name.startsWith("data/") || !name.endsWith(".json")) {
            return;
        }
        int slash = name.indexOf(47, "data/".length());
        if (slash < 0 || !name.startsWith("/" + directory + "/", slash)) {
            return;
        }
        String namespace = name.substring("data/".length(), slash);
        if (!namespace.equals("minecraft")) {
            ids.add(namespace + ":" + name.substring(slash + directory.length() + 2, name.length() - 5));
        }
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        try {
            Server craft = this.plugin.getServer();
            Object server = craft.getClass().getMethod("getServer", new Class[0]).invoke((Object)craft, new Object[0]);
            Object commands = server.getClass().getMethod("getCommands", new Class[0]).invoke(server, new Object[0]);
            CommandDispatcher dispatcher = (CommandDispatcher)commands.getClass().getMethod("getDispatcher", new Class[0]).invoke(commands, new Object[0]);
            Field suggestions = ArgumentCommandNode.class.getDeclaredField("customSuggestions");
            suggestions.setAccessible(true);
            // The vanilla biome argument already suggests the live Paper registry.
            NativeModCommands.install(dispatcher.getRoot(), suggestions, this.structures, new String[]{"locate", "structure", "structure"});
            this.plugin.getServer().getOnlinePlayers().forEach(player -> player.updateCommands());
        }
        catch (ReflectiveOperationException | RuntimeException e) {
            this.plugin.getLogger().warning("Could not install modded command suggestions: " + String.valueOf(e));
        }
    }

    private static <S> void install(CommandNode<S> root, Field field, Collection<String> ids, String ... path) throws IllegalAccessException {
        if (ids.isEmpty()) {
            return;
        }
        CommandNode node = root;
        for (String segment : path) {
            if ((node = node.getChild(segment)) == null) {
                throw new IllegalStateException("Missing vanilla command argument " + String.join((CharSequence)" ", path));
            }
            if (node.getRedirect() == null) continue;
            node = node.getRedirect();
        }
        if (!(node instanceof ArgumentCommandNode)) {
            throw new IllegalStateException("Expected vanilla command argument " + String.join((CharSequence)" ", path));
        }
        ArgumentCommandNode argument = (ArgumentCommandNode)node;
        SuggestionProvider vanilla = argument.getCustomSuggestions();
        if (vanilla instanceof ModSuggestions) {
            return;
        }
        if (vanilla == null) {
            vanilla = (arg_0, arg_1) -> ((ArgumentType)argument.getType()).listSuggestions(arg_0, arg_1);
        }
        field.set(argument, new ModSuggestions(vanilla, ids));
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled=true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        String raw = event.getMessage().substring(1);
        if (interceptLocate(event.getPlayer(), raw)) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled=true)
    public void onServerCommand(ServerCommandEvent event) {
        if (interceptLocate(event.getSender(), event.getCommand())) {
            event.setCancelled(true);
            return;
        }
    }

    /**
     * {@code /locate biome <id>} for a MODDED biome: the vanilla command searches
     * the world generator's biome source, which knows only vanilla biomes, so it
     * could never find one. The layer's biome source (the same map the chunks
     * get) answers instead, through the worldgen channel.
     *
     * <p>The layer search takes seconds, so it runs on an async task, never on the
     * server thread (a blocked server thread trips the Paper watchdog). The sender
     * location is read here, on the server thread; the answer is delivered back on
     * the server thread. One locate per sender at a time.
     */
    private boolean interceptLocate(org.bukkit.command.CommandSender sender, String command) {
        Matcher match = LOCATE_BIOME.matcher(command);
        if (!match.matches() || !sender.hasPermission("minecraft.command.locate")) {
            return false;
        }
        String id = match.group(1);
        if (!biomes.contains(id)) {
            return false; // a vanilla biome: the server's own search is correct
        }
        String senderKey = sender instanceof org.bukkit.entity.Player player
                ? player.getUniqueId().toString() : "console";
        if (!this.locating.add(senderKey)) {
            sender.sendMessage(Component.text("A locate is already running for you; wait for its answer.",
                    net.kyori.adventure.text.format.NamedTextColor.RED));
            return true;
        }
        org.bukkit.Location at = sender instanceof org.bukkit.entity.Player player
                ? player.getLocation()
                : org.bukkit.Bukkit.getWorlds().get(0).getSpawnLocation();
        String request = "locate\t" + id + "\t" + at.getBlockX() + "\t" + at.getBlockZ() + "\t" + 6400
                + "\t" + at.getWorld().getSeed();
        sender.sendMessage(Component.text("Locating...", net.kyori.adventure.text.format.NamedTextColor.GRAY));
        org.bukkit.Bukkit.getScheduler().runTaskAsynchronously(this.plugin, () -> {
            String answer;
            try {
                answer = dev.cim.worldgen.ModWorldgen.ask(request);
            } catch (RuntimeException e) {
                answer = null;
            }
            String finalAnswer = answer;
            org.bukkit.Bukkit.getScheduler().runTask(this.plugin, () -> {
                this.locating.remove(senderKey);
                if (sender instanceof org.bukkit.entity.Player player && !player.isOnline()) {
                    return;
                }
                sender.sendMessage(locateMessage(id, finalAnswer));
            });
        });
        return true;
    }

    /** The answer text of a locate; the same wording as the vanilla command. */
    private static Component locateMessage(String id, String answer) {
        if (answer == null || answer.startsWith("wait")) {
            return Component.text("The layer is not ready yet; try again in a moment.",
                    net.kyori.adventure.text.format.NamedTextColor.RED);
        }
        if (answer.startsWith("found\t")) {
            String[] f = answer.trim().split("\t");
            if (f.length >= 3) {
                return Component.text("The nearest " + id + " is at [" + f[1] + ", ~, " + f[2] + "]");
            }
        }
        return Component.text("Could not find " + id + " within 6400 blocks",
                net.kyori.adventure.text.format.NamedTextColor.RED);
    }

    private record ModSuggestions<S>(SuggestionProvider<S> vanilla, Collection<String> ids) implements SuggestionProvider<S>
    {
        public CompletableFuture<Suggestions> getSuggestions(CommandContext<S> context, SuggestionsBuilder builder) throws CommandSyntaxException {
            String prefix = builder.getRemainingLowerCase();
            SuggestionsBuilder modded = builder.createOffset(builder.getStart());
            for (String id : this.ids) {
                if (!id.startsWith(prefix) && (prefix.contains(":") || !id.substring(id.indexOf(58) + 1).startsWith(prefix))) continue;
                modded.suggest(id);
            }
            return this.vanilla.getSuggestions(context, builder).thenApply(original -> Suggestions.merge((String)builder.getInput(), List.of(original, modded.build())));
        }
    }
}
