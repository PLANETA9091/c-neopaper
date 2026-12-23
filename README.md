# c-neopaper

![ci](https://github.com/PLANETA9091/c-neopaper/actions/workflows/ci.yml/badge.svg)
![integration](https://github.com/PLANETA9091/c-neopaper/actions/workflows/integration.yml/badge.svg)
![profiling](https://github.com/PLANETA9091/c-neopaper/actions/workflows/profiling.yml/badge.svg)
![package](https://github.com/PLANETA9091/c-neopaper/actions/workflows/package.yml/badge.svg)

**Run NeoForge 1.21.1 mods inside Paper 26.3 — one process, one server, one world.**

`c-neopaper` is a [CRUSSTY](https://github.com/PLANETA9091/CRUSSTY) native module that
embeds a *mini NeoForge 1.21.1* runtime into a **Paper 26.3** server. Paper stays the
kernel (authoritative world, ticks, network); the embedded layer executes real NeoForge
mods in an isolated class space while sharing the host JVM's heap, threads and scheduler.

This is the engine of record for mod launching. It was extracted from
[`PLANETA9091/c-imagine`](https://github.com/PLANETA9091/c-imagine)
(snapshot `f4271e7f`, main). The **F2V v2** visual-translation research — the
modded→vanilla visual parity lab that builds on this engine — lives in
`c-imagine`.

```
┌─────────────────────────────────────────────────────────────────┐
│                     Paper 26.3 (kernel, Java 25)                │
│                                                                 │
│   ┌────────────────────────── CRUSSTY runtime (JVMTI) ───────┐  │
│   │  modules/imagine — this module (Rust, cdylib)            │  │
│   │                                                          │  │
│   │  ┌───────────────┐  ┌──────────────┐                     │  │
│   │  │ mod loader    │  │ mini-NeoForge│                     │  │
│   │  │ mods/*.jar    │  │ 1.21.1 layer │                     │  │
│   │  │ scan/sort/    │  │ (shadow ns,  │                     │  │
│   │  │ load order    │  │  isolated)   │                     │  │
│   │  └───────┬───────┘  └──────┬───────┘                     │  │
│   │          └─────────┬───────┘                             │  │
│   │             cim-bridge (zero-copy ring, native)           │  │
│   └──────────────────────────┬────────────────────────────────┘  │
│                              │ state bridge (registry/entity/bk) │
│   ┌──────────────────────────┴────────────────────────────────┐  │
│   │        Paper world state (single source of truth)         │  │
│   └───────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────┘
```

## Why one process

Classic "hybrid" servers run two kernels side by side and pay twice: two heaps,
two tick loops, duplicated world state. `c-neopaper` refuses that model:

| Resource | Hybrid servers | c-neopaper |
|---|---|---|
| Heap | 2 JVM heaps | 1 shared heap, modded layer capped by budget |
| World state | duplicated, sync fights | Paper only; 1.21.1 layer is a facade |
| Threads | 2 schedulers | Paper scheduler; modded work scheduled onto it |
| Ticks | 2 tick loops | 1 loop; layer hooks ride the kernel tick |

The performance budget is enforced in CI: `profiling.yml` boots Paper bare and
Paper + the module, compares boot time and resident memory, and fails the run
when the module exceeds its budget. Criterion benchmarks guard the hot native
paths (varint codec, registry remaps, bridge ring).

## Repository layout

```
crates/
  cim-core/       ids, ResourceLocation, versions, shared errors
  cim-bus/        event bus (priorities, cancellation) for the mini-NeoForge layer
  cim-proto/      Minecraft protocol primitives: varint, framing, compression (+cimbot)
  cim-modscan/    jar scanner: neoforge.mods.toml, @Mod bytecode scan, jar-in-jar,
                  dependency graph + deterministic load order
  cim-registry/   registry snapshots, diffing, modded id allocation, 1.21.1↔26.3 remaps
  cim-bridge/     versioned native ABI + SPSC zero-copy ring (Paper plugin ↔ Rust)
  cim-biome/      modded-biome wire channel: registry extension + chunk biome palettes
  cim-classgraph/ fast class-hierarchy index over jar files
  cim-enchant/    modded enchantments: 1.21.1 JSON -> 26.3 definitions
  cim-damage/     modded damage types: 1.21.1 JSON -> 26.3 definitions
  cim-reloc/      shadow-namespace relocation tables + JVM class-file rewriter
  imagine/        the CRUSSTY module itself (cplugin_init, bootstrap loader,
                  mods/ watcher) — packaged as modules/imagine/
java/cim-bootstrap/   Java bootstrap loaded into the host JVM by the module
paper-plugin/         Paper-side plugin (bridge lifecycle, /cim command)
test-mods/            first-party NeoForge 1.21.1 test mod (cimtest)
live-mod/             cimlive (NeoForge 1.21.1) — shipped inside the module bundle
third_party/          vendored cplug-abi + cplug-sdk (MIT, from CRUSSTY)
docs/                 ARCHITECTURE / ROADMAP
scripts/              builds, packaging, integration checks and performance budgets
```

## Install on a CRUSSTY server

The [`package` workflow](https://github.com/PLANETA9091/c-neopaper/actions/workflows/package.yml)
builds the installable module and attaches it to a GitHub Release, so a normal
CRUSSTY server installs it by name:

```bash
npm i -g crussty
crussty init --platform paper --version 26.3 --dir my-server
cd my-server

# 1) the module: reads module.json from this repo, then downloads
#    imagine-v<ver>-linux-x64.tar.gz into modules/imagine/
crussty install PLANETA9091/c-neopaper

# 2) the Paper bridge plugin ships in the bundle but Paper only reads plugins/
mkdir -p plugins mods
cp modules/imagine/cim-paper-plugin.jar plugins/
```

The packaged module id stays `imagine` (existing CRUSSTY servers keep
`modules/imagine/` working unchanged).

## External NeoForge mods

Install the NeoForge 21.1.265 server libraries into `layer1211/` and set
`crus/c-imagine.json` to `{"layerDir":"layer1211/libraries","bundledMods":true}`.
Place the actual NeoForge 1.21.1 mod jars in `mods/`. The bridge requires
the matching cimlive build. Replace any old copy in `mods/` when upgrading.

The Paper plugin ships no visual translator or pack generator. For example,
to run a separately installed F2V mod with its own item conversion method,
set these environment variables before starting CRUSSTY.

```bash
export CIM_MOD_COMMANDS=f2v
export CIM_ITEM_MAPPER='dev.f2v.bridge.VanillaItemMapper#mapStack'
crussty run
```

Only enable trusted player commands. The comma-separated roots must exist
in the real NeoForge dispatcher. The optional mapper is a public static
method accepting and returning a NeoForge ItemStack. The bridge supports
text replies, standard chest grids and creative grants. Arbitrary custom
payloads, client HUDs and complete inventory synchronization remain open.

### Creative block bridge

On the primary Paper world, a mapped block item placed in creative mode
runs its NeoForge `useOn` with the nearby block states. Paper keeps the
accepted position as a barrier and a persistent item display. The display
stores the NeoForge state and block entity data across world saves.
Loaded positions are registered with the layer for block entity ticks,
scheduled ticks, random ticks and neighbor updates. An empty hand or
non-block tool can invoke the placed block's NeoForge interaction.
Opening a cold item grid runs its mapping off the Paper thread. The block
bridge pauses while that session lock is busy.

This is a partial world bridge. A barrier has full-cube collision and the
display uses the inventory model. It does not reproduce animated machinery,
arbitrary multi-block writes, survival drops, or custom machine screens.
Only use this feature on a test world. Removing the plugin leaves the
barriers and displays in the save.

For a local 26.3 client, configure the external mod's HTTP listener on
`127.0.0.1:25582` and set Paper's `resource-pack` to
`http://127.0.0.1:25582/f2v-26_2.zip`. Wait for HTTP publication before
joining. Remote players need a reachable URL. Confirm the pack reload in
the client log. A protocol bot can acknowledge a pack without rendering it.

## Relationship to other repos

- `PLANETA9091/c-imagine` — the **F2V visual-parity lab**: real-mod parity
  (MODPACK ladder), gallery/orbit instruments, the F2V v2 Rust crate and the
  deep upstream analysis corpus. It builds on this engine and consumes it.
- `PLANETA9091/CRUSSTY` — the engine platform; vendored `cplug-abi`/`cplug-sdk`
  under `third_party/` (MIT, notices kept). Engine bugs → upstream repo, not here.
- `jefthebuilder/F2V` — read-only reference (mirrored under c-imagine's docs).

## Conventions

See [AGENTS.md](AGENTS.md). Repo language: EN; conventional commits;
author `PLANETA9091 <247359227+PLANETA9091@users.noreply.github.com>`.
