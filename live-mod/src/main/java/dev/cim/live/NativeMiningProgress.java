package dev.cim.live;

/** Native ServerPlayerGameMode uses progress >=1 for immediate completion.
 * Zero-hardness original blocks (including scaffolding) can produce +Infinity.
 * Encode that as the equivalent finite threshold over the Paper transport;
 * other invalid values remain invalid and are refused by LiveProtocol. */
final class NativeMiningProgress {
    private NativeMiningProgress(){}
    static float transport(float progress){
        return progress==Float.POSITIVE_INFINITY?1f:progress;
    }
}
