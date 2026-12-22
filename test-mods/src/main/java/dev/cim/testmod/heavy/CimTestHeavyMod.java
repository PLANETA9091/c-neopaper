package dev.cim.testmod.heavy;

import com.mojang.brigadier.Command;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tier-1 cimtest-heavy (MODPACK.md "Planned additions"): the allocation and
 * tick-load generator the profiling budget gate measures against. A command
 * arms a deterministic bounded load for N server ticks; the tick handler
 * burns the configured budget every tick while armed and logs the
 * deterministic markers the CI greps.
 *
 * <p>Determinism contract: the load is pure work (an integer mix loop plus a
 * bounded allocation the JIT cannot elide — the mix result feeds a
 * volatile sink), no world/random access, so the profile deltas measure the
 * load itself, never environment noise. Markers:
 *
 * <pre>
 * [cimtest_heavy] load armed: msPerTick=12 ticks=200
 * [cimtest_heavy] load running: tick=100/200 spentMs=12.4
 * [cimtest_heavy] load done: ticks=200 overMsTotal=2480 avgOverMsPerTick=12.40
 * [cimtest_heavy] load cadence: ticks=200 gaps=199 periodTotalMs=10050 avgPeriodMsPerTick=50.50 maxPeriodMs=52.10
 * </pre>
 *
 * <p>The cadence line is the 20-TPS law's own datum (owner directive
 * 2026-12-21): the period between consecutive server-tick event entries
 * while armed is the server's REAL inter-tick schedule cost — if the mean
 * period exceeds the 50 ms schedule budget, the server is no longer running
 * 20 TPS under the known load. It is measured from the tick event itself on
 * both stacks (real NeoForge 1.21.1 and the c-imagine layer), never from the
 * burn's self-timing; the worst single period rides the receipt ungated
 * (GC pauses are receipted, not budgeted).
 *
 * <p>Server-side only (no client classes). The heavy mod must behave
 * identically on a real NeoForge 1.21.1 server and inside the c-imagine
 * layer — the tick handler rides NeoForge's server-tick event on both.
 */
@Mod(CimTestHeavyMod.MOD_ID)
public final class CimTestHeavyMod {

    public static final String MOD_ID = "cimtest_heavy";
    public static final Logger LOGGER = LoggerFactory.getLogger("cimtest_heavy");

    /** The workload result sink: volatile so the JIT cannot elide the mix. */
    private static volatile long SINK;

    private int remainingTicks;
    private long budgetNanosPerTick;
    private int totalTicks;
    private long totalOverNanos;
    private int overTicks;

    // The 20-TPS cadence receipt: the period between consecutive tick-event
    // entries while armed (the first armed tick has no predecessor and starts
    // the chain, never contributes a gap). Measured at handler ENTRY — before
    // the burn — so the period carries the whole tick's schedule cost.
    private boolean cadenceStarted;
    private long cadenceStampNanos;
    private long cadenceTotalNanos;
    private long cadenceMaxNanos;
    private int cadenceGaps;

    public CimTestHeavyMod(IEventBus modBus) {
        NeoForge.EVENT_BUS.register(this);
        LOGGER.info("[cimtest_heavy] mod constructed (load generator armed, no load by default)");
    }

    @SubscribeEvent
    public void onServerStarted(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        // THE SELF-ARM CONTRACT (the profiling budget job): a marker file
        // mods/cimtest-heavy.selfarm ("msPerTick ticks") arms the load on
        // world start — the budget job touches it ONLY in the modded boot,
        // so the bare-vs-modded comparison needs no console interaction.
        // Absent file = no load (the CI gallery boots stay clean).
        try {
            java.nio.file.Path marker = event.getServer()
                    .getServerDirectory().resolve("mods/cimtest-heavy.selfarm");
            if (!java.nio.file.Files.isRegularFile(marker)) {
                LOGGER.info("[cimtest_heavy] no selfarm marker — the load stays disarmed");
                return;
            }
            String[] parts = java.nio.file.Files.readString(marker).trim().split("\\s+");
            int ms = Integer.parseInt(parts[0].trim());
            int ticks = Integer.parseInt(parts[1].trim());
            LOGGER.info("[cimtest_heavy] selfarm: arming from {} (msPerTick={} ticks={})",
                    marker.getFileName(), ms, ticks);
            arm(ms, ticks, event.getServer());
        } catch (Throwable t) {
            LOGGER.info("[cimtest_heavy] selfarm failed (the load stays disarmed): {}", t.toString());
        }
    }

    @SubscribeEvent
    public void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cimheavy")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("load")
                        .then(Commands.argument("msPerTick", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 50))
                                .then(Commands.argument("ticks", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 12000))
                                        .executes(ctx -> {
                                            int ms = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "msPerTick");
                                            int ticks = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ticks");
                                            arm(ms, ticks,
                                                    ctx.getSource().getServer());
                                            return Command.SINGLE_SUCCESS;
                                        })))));
    }

    /** Arm the load: msPerTick of burn per server tick, for ticks ticks. */
    private void arm(int msPerTick, int ticks, MinecraftServer server) {
        this.remainingTicks = ticks;
        this.totalTicks = ticks;
        this.budgetNanosPerTick = msPerTick * 1_000_000L;
        this.totalOverNanos = 0;
        this.overTicks = 0;
        this.cadenceStarted = false;
        this.cadenceStampNanos = 0;
        this.cadenceTotalNanos = 0;
        this.cadenceMaxNanos = 0;
        this.cadenceGaps = 0;
        LOGGER.info("[cimtest_heavy] load armed: msPerTick={} ticks={}", msPerTick, ticks);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.displayClientMessage(Component.literal(
                    "[cimtest_heavy] load armed: msPerTick=" + msPerTick + " ticks=" + ticks), false);
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        if (remainingTicks <= 0) {
            return;
        }
        int tick = totalTicks - remainingTicks + 1;
        long start = System.nanoTime();
        if (cadenceStarted) {
            // The real inter-tick period: this tick's entry stamp minus the
            // previous tick's entry stamp. System.nanoTime is monotonic per
            // JLS; a defensive guard keeps a negative reading out of the sum
            // without ever inventing data.
            long period = start - cadenceStampNanos;
            if (period >= 0) {
                cadenceTotalNanos += period;
                cadenceMaxNanos = Math.max(cadenceMaxNanos, period);
                cadenceGaps++;
            }
        }
        cadenceStarted = true;
        cadenceStampNanos = start;
        burn(budgetNanosPerTick);
        long spent = System.nanoTime() - start;
        // overMs: the tick's own wall cost of the burn loop (the burn self-
        // paces to the budget; the overshoot measures the allocator/JIT
        // overhead the profiling budget cares about)
        long overNanos = Math.max(0, spent - budgetNanosPerTick);
        totalOverNanos += overNanos;
        if (overNanos > 0) {
            overTicks++;
        }
        remainingTicks--;
        if (tick % 100 == 0 || remainingTicks == 0) {
            LOGGER.info("[cimtest_heavy] load running: tick={}/{} spentMs={}.{}",
                    tick, totalTicks, spent / 1_000_000, (spent / 100_000) % 10);
        }
        if (remainingTicks == 0) {
            double avgMs = totalTicks > 0 ? (totalOverNanos / (double) totalTicks) / 1_000_000.0 : 0.0;
            LOGGER.info("[cimtest_heavy] load done: ticks={} overMsTotal={} avgOverMsPerTick={}",
                    totalTicks, totalOverNanos / 1_000_000, String.format("%.2f", avgMs));
            // The cadence receipt rides AFTER the completion line (the
            // consumer requires the completed load before its cadence). A
            // single-tick arm has no observable gap and emits no cadence line
            // — an honest absence, never a zero dressed as a datum.
            if (cadenceGaps > 0) {
                double avgPeriodMs = (cadenceTotalNanos / (double) cadenceGaps) / 1_000_000.0;
                LOGGER.info("[cimtest_heavy] load cadence: ticks={} gaps={} periodTotalMs={} avgPeriodMsPerTick={} maxPeriodMs={}",
                        totalTicks, cadenceGaps, cadenceTotalNanos / 1_000_000,
                        String.format("%.2f", avgPeriodMs), String.format("%.2f", cadenceMaxNanos / 1_000_000.0));
            }
        }
    }

    /** Burn the budget: an integer mix loop (cheap, predictable) until the
     *  deadline passes, allocating one small object per 4096 iterations —
     *  the allocation rate rides the loop, bounded by the same deadline. */
    private static void burn(long budgetNanos) {
        long deadline = System.nanoTime() + budgetNanos;
        long mix = 0x9E3779B97F4A7C15L;
        Object keep = null;
        int sinceAlloc = 0;
        while (System.nanoTime() < deadline) {
            mix ^= mix << 13;
            mix ^= mix >>> 7;
            mix ^= mix << 17;
            if (++sinceAlloc >= 4096) {
                sinceAlloc = 0;
                keep = new byte[256];
                keep.hashCode();
            }
        }
        SINK = mix + (keep == null ? 0 : 1);
    }
}
