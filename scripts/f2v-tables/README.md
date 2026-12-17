# F2V table snapshots for the engine e2e

These files are **synced snapshots** of canonical copies that live in the
`PLANETA9091/c-imagine` lab:

| file here | canonical in c-imagine |
|---|---|
| `scripts/census-diff.py` (one level up) | `scripts/cimscene/census-diff.py` |
| `visual-items.tsv` | `scripts/f2v/visual-items.tsv` |
| `visual-equipment.tsv` | `scripts/f2v/visual-equipment.tsv` |
| `visual-blocks.tsv` | `scripts/f2v/visual-blocks.tsv` |

`integration.yml` (this repo's engine end-to-end) boots the full production
stack: the module + the Paper bridge plugin + the F2V pack built from these
translation tables, then asserts boot markers, mod discovery, the restart
contract and registry-census parity.

Do not edit the snapshots here to change behavior — the canonical copies live
in `c-imagine` (see AGENTS.md: "must not diverge silently"). Sync = copy the
canonical files over these in the same commit that changes the engine's
expectations.
