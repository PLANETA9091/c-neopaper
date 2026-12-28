package dev.cim.live;

import java.util.UUID;

/**
 * Registry codec, not a guessed particle name or sampled screenshot. Each bridge
 * request owns its events; outside the synchronous bridge there is no routing
 * context and an emission must not be reported as a successful delivery.
 *
 * particle TAB recipient(* or UUID) TAB force TAB x TAB y TAB z TAB count
 *          TAB dx TAB dy TAB dz TAB speed TAB native registry-coded JSON
 *
 * Offsets and speed use the same float conversion as the native particle packet.
 * Codec failures propagate as failures, rather than silently substituting dust.
 */
final class ParticleReceipts {
    private static final class State {
        final StringBuilder events = new StringBuilder();
        boolean active;
    }
    private static final ThreadLocal<State> CURRENT = ThreadLocal.withInitial(State::new);
    private ParticleReceipts() {}

    static void begin() {
        State state = CURRENT.get();
        if (state.active) throw new IllegalStateException("nested particle receipt request");
        state.active = true;
    }

    static void clear() {
        State state = CURRENT.get();
        state.events.setLength(0);
        state.active = false;
    }

    static String finish(String response) {
        State state = CURRENT.get();
        if (!state.active || state.events.isEmpty()) return response;
        return response + (response.endsWith("\n") || response.isEmpty() ? "" : "\n") + state.events;
    }

    static void record(UUID recipient, boolean force, double x, double y, double z, int count,
                       double dx, double dy, double dz, double speed, String payload) {
        State state = CURRENT.get();
        if (!state.active) throw new IllegalStateException("particle emission outside live bridge request");
        append(state.events, recipient, force, x, y, z, count, dx, dy, dz, speed, payload);
    }

    /** Actual native audiovisual events in the same request envelope. */
    static void sound(UUID except,String id,String source,double x,double y,double z,float volume,float pitch,long seed){
        State state=CURRENT.get();if(!state.active)return;
        state.events.append("sound\t").append(except==null?"*":except).append('\t').append(id).append('\t').append(source)
            .append('\t').append(x).append('\t').append(y).append('\t').append(z).append('\t').append(volume).append('\t').append(pitch).append('\t').append(seed).append('\n');
    }
    static void blockBreak(UUID except,String stateText,String sound,float volume,float pitch,int x,int y,int z){
        State state=CURRENT.get();if(!state.active)return;
        state.events.append("block-break\t").append(except==null?"*":except).append('\t').append(stateText).append('\t')
            .append(sound).append('\t').append(volume).append('\t').append(pitch).append('\t').append(x).append('\t').append(y).append('\t').append(z).append('\n');
    }
    /** Actual native state and shape at the break event. A source-world shape failure
     * is a visual gap and must not cancel an otherwise valid block transaction. */
    static void blockDebris(String payload){
        State state=CURRENT.get();if(!state.active)return;
        state.events.append("block-debris\t").append(payload).append('\n');
    }
    static void levelEvent(UUID except,int type,int data,int x,int y,int z){
        State state=CURRENT.get();if(!state.active)return;
        state.events.append("level-event\t").append(except==null?"*":except).append('\t').append(type).append('\t').append(data)
            .append('\t').append(x).append('\t').append(y).append('\t').append(z).append('\n');
    }

    static void append(StringBuilder out, UUID recipient, boolean force, double x, double y, double z,
                       int count, double dx, double dy, double dz, double speed, String payload) {
        out.append("particle\t").append(recipient == null ? "*" : recipient).append('\t')
                .append(force).append('\t').append(x).append('\t').append(y).append('\t').append(z)
                .append('\t').append(count).append('\t').append((float) dx).append('\t').append((float) dy)
                .append('\t').append((float) dz).append('\t').append((float) speed).append('\t')
                .append(payload).append('\n');
    }
}
