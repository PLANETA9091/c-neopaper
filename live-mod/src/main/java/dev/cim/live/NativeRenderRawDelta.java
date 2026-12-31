package dev.cim.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bounded, read-only original source raw-state delta. This is the fast event
 * path for a client renderer: no mesh, culling, selected texture/animation,
 * model invocation, detached auxiliary world, NBT serialization or light
 * calculation. The heavier NativeRenderContextSnapshot is used only when a
 * source renderer actually requires extra original model/BE context.
 *
 * The facade sparse store is NOT a complete world and its light engine is
 * intentionally dummy; absent cells/light must never become fabricated air or
 * full-bright. Caller-supplied raw states and source-certified raw light have
 * explicit provenance. Original runtime registry ID is derived only after
 * exact canonical state parsing and tracked source ownership validation.
 */
final class NativeRenderRawDelta {
    private static final String SCHEMA = "cim-native-source-raw-delta-v1";
    private static final int MAX_CELLS = 256;
    private static final long MAX_VALIDITY_MS = 60_000L;

    private NativeRenderRawDelta() { }

    private static UUID canonicalUuid(String value) {
        UUID uuid = UUID.fromString(value);
        if (!uuid.toString().equals(value)) throw new IllegalArgumentException("noncanonical UUID");
        return uuid;
    }
    private static int bounded(String s, int min, int max) {
        int n = Integer.parseInt(s);
        if (n < min || n > max) throw new IllegalArgumentException("raw field bound");
        return n;
    }
    private static JsonArray xyz(BlockPos p) {
        JsonArray a = new JsonArray(); a.add(p.getX()); a.add(p.getY()); a.add(p.getZ()); return a;
    }
    private static String gap(String why) { return "gap\t" + why + "\n"; }

    /**
     * native-render-raw-delta TAB world UUID TAB request UUID TAB raw revision
     * TAB expiry millis TAB dimension TAB light revision or '-' TAB cell count
     * source-world TAB world UUID
     * cell TAB x TAB y TAB z TAB original/host canonical raw state or '-'
     *      TAB raw sky or '-' TAB raw block light or '-'
     *
     * Light revision is admitted only if it equals this exact source context
     * revision, as supplied by the existing certified source-light producer.
     */
    static String read(String[] head, String[] lines, FacadeServerLevel level,
                       Map<BlockPos, String> tracked, NativeActionWorldOwnership<BlockPos> ownership) {
        try {
            if (head.length != 8) return gap("invalid raw delta header");
            UUID world = canonicalUuid(head[1]), request = canonicalUuid(head[2]);
            long revision = Long.parseLong(head[3]), expiry = Long.parseLong(head[4]);
            long now = System.currentTimeMillis();
            if (revision <= 0 || expiry < now || expiry > now + MAX_VALIDITY_MS) return gap("stale raw source revision");
            // Existing global source facade is overworld-only. Do not mix
            // dimensions by pretending its globally keyed coordinates are separate.
            if (!"minecraft:overworld".equals(head[5])) return gap("source dimension unavailable");
            boolean lightCertified = !"-".equals(head[6]) && Long.parseLong(head[6]) == revision;
            if (!"-".equals(head[6]) && !lightCertified) return gap("raw light revision mismatch");
            int count = bounded(head[7], 1, MAX_CELLS);
            if (lines.length != count + 2 || !world.equals(NativeActionWorldOwnership.parse(lines))) {
                return gap("raw cell count or source world mismatch");
            }

            JsonArray rows = new JsonArray();
            Set<BlockPos> seen = new HashSet<>();
            int known = 0, lightKnown = 0, needsContext = 0;
            for (int i = 1; i < lines.length; i++) {
                if (lines[i].startsWith("source-world\t")) continue;
                String[] a = lines[i].split("\t", -1);
                if (a.length != 7 || !"cell".equals(a[0]) || a[4].length() > 4096) return gap("invalid raw cell");
                BlockPos p = new BlockPos(bounded(a[1], -30_000_000, 30_000_000),
                        bounded(a[2], -2048, 2048), bounded(a[3], -30_000_000, 30_000_000));
                if (!seen.add(p)) return gap("duplicate raw cell");
                // O(1) ownership check for each requested cell; do not walk
                // the entire global native ticking set at every visual event.
                boolean trackedCell = tracked.containsKey(p);
                if (!ownership.mayAdopt(p, world, trackedCell)) return gap("foreign native raw cell");
                JsonObject row = new JsonObject(); row.add("pos", xyz(p));
                if ("-".equals(a[4])) {
                    row.addProperty("known", false);
                    row.add("nativeStateId", JsonNull.INSTANCE);
                    row.add("state", JsonNull.INSTANCE);
                    row.addProperty("stateAuthority", "unavailable");
                    row.addProperty("needsNativeContext", true);
                    needsContext++;
                } else {
                    String target = Neighbour.layerState(a[4]);
                    BlockState state = BlockStates.parseExact(target);
                    if (state == null) {
                        String exactAlias = NativeSourceStateMapping.exactLayerAlias(target);
                        state = exactAlias == null ? null : BlockStates.parseExact(exactAlias);
                    }
                    if (state == null) return gap("unmapped original source state");
                    if (trackedCell && level.getBlockState(p) != state) return gap("stale tracked native raw cell");
                    int nativeId = Block.BLOCK_STATE_REGISTRY.getId(state);
                    if (nativeId < 0 || Block.BLOCK_STATE_REGISTRY.byId(nativeId) != state) return gap("native registry state identity");
                    boolean dynamic = state.hasBlockEntity() || state.hasDynamicLightEmission();
                    row.addProperty("known", true);
                    row.addProperty("state", BlockStateParser.serialize(state));
                    row.addProperty("nativeStateId", nativeId);
                    row.addProperty("stateAuthority", trackedCell ? "original-tracked-source" : "caller-raw-state-exact-original-registry");
                    row.addProperty("hasBlockEntity", state.hasBlockEntity());
                    row.addProperty("hasDynamicLightEmission", state.hasDynamicLightEmission());
                    row.addProperty("hasFluid", !state.getFluidState().isEmpty());
                    row.addProperty("air", state.isAir());
                    row.addProperty("nativeRenderShape", state.getRenderShape().name());
                    row.addProperty("needsNativeContext", dynamic);
                    if (dynamic) needsContext++;
                    known++;
                }
                // NEVER query FacadeLightEngine, whose full-light result is a
                // compatibility stub, not authoritative original world light.
                boolean sky = !"-".equals(a[5]), block = !"-".equals(a[6]);
                if (!lightCertified && (sky || block)) return gap("uncertified raw light");
                row.add("sky", sky ? new com.google.gson.JsonPrimitive(bounded(a[5], 0, 15)) : JsonNull.INSTANCE);
                row.add("block", block ? new com.google.gson.JsonPrimitive(bounded(a[6], 0, 15)) : JsonNull.INSTANCE);
                if (sky && block) lightKnown++;
                rows.add(row);
            }
            if (seen.size() != count) return gap("incomplete raw cells");
            JsonObject out = new JsonObject(); out.addProperty("schema", SCHEMA);
            out.addProperty("world", world.toString()); out.addProperty("request", request.toString());
            out.addProperty("revision", revision); out.addProperty("dimension", head[5]);
            out.addProperty("originalRegistryCount", Block.BLOCK_STATE_REGISTRY.size());
            out.addProperty("sourceCellCount", count); out.addProperty("knownStateCount", known);
            out.addProperty("knownLightPairCount", lightKnown); out.addProperty("needsNativeContextCount", needsContext);
            out.addProperty("lightAuthority", lightCertified ? "caller-certified-original-revision" : "unavailable");
            out.addProperty("completeStates", known == count);
            out.add("cells", rows);
            return out.toString();
        } catch (IllegalArgumentException | LinkageError unavailable) {
            return gap("invalid or unavailable native raw input");
        }
    }
}
