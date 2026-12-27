package dev.cim.live;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ParticleReceiptsSelfTest {
    @Test
    void requestScopePreservesEmissionAndNoEventFastPath() {
        String nativePayload = "{\"type\":\"example:custom\",\"radius\":0.25}";
        UUID recipient = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        ParticleReceipts.begin();
        try {
            String noEvents = "ticked\t2";
            assertSame(noEvents, ParticleReceipts.finish(noEvents));
            ParticleReceipts.record(null, false, 31.5,-56.5,9.5,20,0,0,0,1,nativePayload);
            ParticleReceipts.record(recipient, true, 1,2,3,0,0.1,0.2,0.3,0.4,nativePayload);
            assertEquals("ticked\t2\nparticle\t*\tfalse\t31.5\t-56.5\t9.5\t20\t0.0\t0.0\t0.0\t1.0\t"+nativePayload+
                    "\nparticle\t"+recipient+"\ttrue\t1.0\t2.0\t3.0\t0\t0.1\t0.2\t0.3\t0.4\t"+nativePayload+"\n",
                    ParticleReceipts.finish(noEvents));
            assertThrows(IllegalStateException.class, ParticleReceipts::begin);
        } finally { ParticleReceipts.clear(); }
        ParticleReceipts.begin();
        try { assertEquals("ticked\t3",ParticleReceipts.finish("ticked\t3")); }
        finally { ParticleReceipts.clear(); }
        assertThrows(IllegalStateException.class,()->ParticleReceipts.record(null,false,0,0,0,1,0,0,0,0,nativePayload));
    }
}
