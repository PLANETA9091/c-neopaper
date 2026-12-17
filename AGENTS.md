# c-neopaper repo conventions (for humans and agents)

## Language / commits
- Repo language: **EN**. Code, docs, logs, commit messages.
- Commits: conventional (`feat:`, `fix:`, `docs:`, `ci:`, `test:`, `perf:`, `refactor:`).
- Author: `PLANETA9091 <247359227+PLANETA9091@users.noreply.github.com>` (noreply).
- Do not publish tokens, do not commit server logs or world data.

## Scope
- This repo is the **mod-launching engine**: mini NeoForge 1.21.1 runtime inside
  Paper 26.3 (CRUSSTY module, bootstrap, Paper bridge plugin, test mods).
- The **F2V visual-parity lab** (gallery/orbit instruments, parity program,
  F2V v2 Rust crate, upstream analysis corpus) lives in
  `PLANETA9091/c-imagine` and builds on this engine. Visual-parity work goes
  there; engine boot/load/registry/bridge work goes here.

## The working loop (mandatory)
1. **Analyze first** — before writing: read the relevant docs + code, re-check
   upstream NeoForge behavior, write down the expected observable behavior.
2. **Implement** the smallest correct slice.
3. **Test** — unit + the CI matrix; `scripts/local-check.sh` is the zero-minutes
   local guard (fmt + clippy + tests + release build).
4. **Re-analyze** — what regressed, what the profiling report shows; fix before moving on.
5. Nothing advances while the matrix is red. A bug found in any subsystem blocks all
   forward progress until fixed (project rule from the owner).

## Real-mod parity law (owner directive 2026-10-29)
- First-party rigs are scaffolding, **not proof**. Features are proven on REAL
  mods — Tier 0 of `c-imagine`'s `docs/MODPACK.md`: Create first (**100%
  identical is the top priority**), then Biomes O' Plenty, Dynamic Trees,
  Combat Roll, then the full Aged modpack. Every mod is supported in the end state.
- The dual-stack visual comparisons and the census-driven per-mod coverage run
  in the `c-imagine` lab (its `mod-matrix` workflow). Engine-side, `integration.yml`
  proves boot markers, mod discovery, clean logs and the restart contract.
- CI budget is not a constraint (owner, 2026-10-29). Still: a red matrix blocks
  all forward progress.

## Performance law
- The module must not charge Paper extra: measure (profiling.yml) before and after any
  change that touches hot paths (codec, registry, bridge ring, net hooks).
- Budgets live in `docs/ARCHITECTURE.md` §4.6; tightening a budget in CI counts as a
  feature; exceeding one is a `fix:` blocker.
- Prefer zero-copy native paths; allocations in per-packet code are review blockers.

## Code style
- Rust: clippy clean at `-D warnings`; no `unsafe` without a `# Safety` contract;
  every crate has tests; tests must not require a JDK (fixtures are hand-assembled).
- Java (bootstrap + plugin): minimal surface, `-release 21` bytecode, no dependencies
  beyond JDK unless reviewed.
- Mods (test-mods): server-side first, deterministic `[cimtest]` log markers, no
  client classes until M5.

## CI artifacts ownership
- `boot.log`, criterion reports, RSS samples, visual diffs: artifacts only, never
  committed.
- Baselines (criterion) live in the Actions cache; `perf:` PRs must state baseline deltas.

## Relationship to other repos
- `PLANETA9091/CRUSSTY` — the engine platform; vendored `cplug-abi`/`cplug-sdk`
  under `third_party/` (MIT, notices kept). Engine bugs → upstream repo, not here.
- `PLANETA9091/c-imagine` — the F2V visual-parity lab on top of this engine.
  Its `scripts/cimscene/census-diff.py` and `scripts/f2v/visual-*.tsv` are the
  canonical copies; the synced snapshots under `scripts/` here exist only for
  the engine e2e (`integration.yml`) and must not diverge silently.
- `jefthebuilder/F2V` — read-only reference. **Never** push code, tests, or issues
  there.
