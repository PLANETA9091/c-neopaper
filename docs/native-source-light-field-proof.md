# Native source lighting field (proof, not live deployment)

CIM's prior facade light engine exposes constant brightness; Paper
propagates the lighting of substitute carrier blocks, not original
modded geometry. The independent source light engine needs full original
source states, not that facade's sparse store/default-air fallback.

`NativeSourceLightField` accepts strict original registry state palettes
for 3×3 full-height chunks, creates native 1.21.1 ProtoChunks, propagates
the original LevelLightEngine without any render/GPU access, and returns
native sky/block nibble layers for the core column only. Unknown states,
missing/duplicate boundaries and dynamic emissions without original
block-entity context are rejected. The session persists the source
engine, decodes only changed section palettes, applies native block
light checks and refreshes source height data for affected columns.

The separate CIM probe captured actual original Create burner state
with and without adjacent torch in the real NeoForge source client.
Two snapshots contained 216 actual full source sections and 884,736
source block states. The dedicated headless NeoForge 21.1.265 fixture
with the actual source mod set received only state palettes (no light
arrays). Its output:
- Initial no-torch field: 147,456/147,456 comparable light cells exact;
  303.18 ms initial lighting solve (not snapshot import).
- Actual torch added: one changed state, 1,607 native updates, 5.615 ms
  including delta decoding/detection and native solve; 147,456/147,456
  cells exact.
- Repeating same snapshot: no changed states, zero native updates,
  1.076 ms; same exact field.

All three source comparisons cover comparable native layers in the core
column, not every world/dimension, dynamic block entity light, resource
pack/geometry or production network path. Actual target transport is a
separate verified CIM proof: native 26.3 light-only packets, eight source
sections changed after a torch, 16,384 raw bytes, no chunk resends.

The optional `CimLiveMod` test driver is enabled only with explicit
private fixture properties; normal live protocol and facade behavior
are unchanged. Next: bridge complete authoritative Paper chunk state
snapshots with CIM original state mapping, bound/cache overlapping
source neighborhoods and revisions, handle source BE context, and
publish validated source light changes through the native packet lane.
No guessed unknown state and no whole-world re-solve per tick.

## Binary boundary proof

The opt-in `NativeLightBridge` publishes a bounded in-JVM byte[] request
seam only on explicit source-server activation. Full source palettes,
monotone revision deltas and drop requests are validated. Missing or
stale revisions never return a purported source field. The frontend
wire implementation in CIM was compiled against the actual target
environment, then run in the actual separate headless original NeoForge
server using original captured source-state input. The first field,
the real torch change (one input section / one source state), and an
unchanged revision each matched 147,456/147,456 comparable native source
light cells exactly. Source engine wire update 2.60 ms; unchanged 0.39 ms.
The stale revision was rejected. No target production integration yet.

## Source-owned visual callbacks

An isolated client-side facade (separate source state, strict reads,
world writes refused) captures actual original registered particle
options, not guessed events. Actual dedicated source visual tick test
correctly reported Create's `shouldTickAnimation()` is stripped by the
server distribution (NoSuchMethodError); zero particle success claimed.
A general CPU client-distribution callback worker or verified original
callback decomposition is required for client-only mod particles.
Vanilla `Block.animateTick` probe completed for the observed state but
did not produce the burner BE particle. Normal authoritative facade
constructor and gameplay protocol remain unchanged.
