# mcb.b2p: plan traces, the plan validator, metrics, the fuzz corpus, and "MCB today"

Stage 1 ("measure") of the b2parity work: the tools of SPEC §2.3, §8, §9.1 and §10.1, with no new planner and no
change to what the bot does. Plain Java with no library (no Minecraft, no fastutil), so it runs anywhere a JDK 25 runs.

| class | what |
|---|---|
| `B2p` | a B2P trace (SPEC §2.3): header, steps, meta; reader (also `.gz`) and writer |
| `World` | the binary world of SPEC §1 over the working box: stance, walk-graph edges, BFS, the openness flood (§8.4), gate box and sky box |
| `Model` | what a replay derives from the header (shape/attached cells, slices, gate counts) and the advisory seal check V-L3 |
| `Validator` | the plan validator (§8): fail-fast or count-all, every V-* check, failure lines as in §8.6 |
| `Metrics` | the one shared counter of §10.1 (taken during the validator's replay) |
| `Check` | CLI: one line, VALID/INVALID plus all metrics |
| `Corpus` | the fuzz generators F1-F5 (§9.1) and their CLI |
| `ExecReport` | the "today" report: replays an execution trace of MCB's old planner and counts invariant breaks per build |

The converter from MCB's replay traces (`.mcbt`) to execution traces is `tools/b2p_fromtrace.py` (Python 3, stdlib).

## Running

Build the classes once (or let `tools/test.sh b2p` do it, into `build/test/b2p/main`):

```
javac -d build/b2p core/src/mcb/b2p/*.java
```

Validate a trace (fail-fast; exit 1 on INVALID, 2 on an unreadable file):

```
java -cp build/b2p mcb.b2p.Check plan.b2p
VALID steps=4 put_schem=3 put_struct=0 attach=0 lift_up=0 lift_down=0 lifts=0 lifts_under=0 lifts_side1=0 lifts_side2=0 lift_cells_reused=0 jump_places=3 edge_places=0 moves=1 walk_dist=4 returns=0 returns_drop=0 returns_flat=0 drop_sum=0 drop_max=0 peak_y=4 final_y=4 outcome=SOLVED warn_l3=0
```

`--count-all` replays on after a failure (best effort), prints every `PLANCHECK FAIL ...` line and the
`PLANCHECK SUMMARY ...` line to stderr (`--quiet`: not), adds `fails=k` and `fail.<V-id>=n` to the line and exits 0.
`--strict` makes the advisory V-L3 (pending work sealed) a failure; otherwise it is counted as `warn_l3`.

Write a fuzz corpus (planning inputs: a B2P trace with no steps; skipped seeds are listed on stdout):

```
java -cp build/b2p mcb.b2p.Corpus F3 0 300 /tmp/corpus      # -> /tmp/corpus/F3-0.b2p ... F3-299.b2p
```

MCB today, per build (one `.mcbt` per build, e.g. a dev130 depot rung's traces):

```
tools/b2p_today.sh TRACE_DIR OUT_DIR [JOBS]       # converts every .mcbt, then OUT_DIR/today.tsv
# or by hand:
python3 tools/b2p_fromtrace.py RUN.mcbt OUT.b2p.gz --summary
java -cp build/b2p mcb.b2p.ExecReport OUT/*.b2p.gz > today.tsv      # one row per build, then TOTAL and BUILDS
```

dev130 depot (130 builds) converts in about 30 s with 4 jobs and replays in about 2 minutes.

Tests: `tools/test.sh b2p` (the worked examples of §11, the tamper suite of §9.6, the corpus, the format, the
today counters; about a second of test time).

## Trace format notes

The header records and step kinds are those of SPEC §2.3; lines starting with `#` and text after ` #` are comments.
`meta` lines are kept for tools but never read by the validator (the today report reads `kind=preplaced`). Two step
kinds are MCB extensions for **execution traces** only (a plan never has them):

- `step i BREAK x y z`: a durable block taken down (the validator fails it as V-U1: INV-2, add-only);
- `step i PLACE x y z`: a durable block put into a cell that is no schematic cell (a stray; V-F3 at the end).

## Execution traces (`tools/b2p_fromtrace.py`)

| MCB event in the `.mcbt` | B2P step |
|---|---|
| block placed into a solid-class schematic cell | `PUT x y z SCHEM` |
| block placed into an attached-class schematic cell (torch, button, sign, ...) | `ATTACH x y z sx sy sz` (support from the state's facing / face) |
| temporary block put up (the blocks row the planner flagged with `Trace.Sink.temp`, or a `temp_up` plan row for that cell within 40 ticks: a scaffolding piece that appears on top of its column is an `env` change the TraceWriter does not flag) | `LIFT_UP x y z` + `meta i kind=mcbscaf` |
| temporary block gone (taken down, collapsed) | `LIFT_DOWN x y z` + `meta i kind=mcbscaf` |
| durable block gone | `BREAK x y z` + `meta i what=schem\|attach\|terrain\|other` |
| durable block put outside the schematic | `PLACE x y z` |
| the bot's feet cell changed while on the ground | `MOVE x y z` (x, z floored, y = ceil(feet y - 0.001): partial blocks are full cubes) |
| a schematic cell solid at tick 0 | `PUT` / `ATTACH` with `meta i kind=preplaced`, first |

Every non-MOVE step carries `meta i t=<tick>`. Excluded-class cells (doors, beds, two-part plants, fluids, pistons,
TNT, ceiling mounts, game-master blocks) are `excl` lines and their events are dropped. The classes come from the
block state **names** (the trace has no StateInfo tables), so they approximate SPEC §1.6.

## The today report's columns (`ExecReport`)

Invariant breaks (each counted on its own):

| column | invariant | counts |
|---|---|---|
| `inv3_p6` | INV-3 layer gate | PUTs with a pending shape cell in the gate box (V-P6) |
| `inv3_s5` | INV-3 | scaffold pieces put up with a pending cell in their gate box (V-S5) |
| `inv4_p6` | INV-4 | PUTs whose only pending gate-box cells are attached cells |
| `inv4_overtaken` | INV-4 | attached cells with a block placed in their sky box before they were placed ("stranded torch") |
| `inv4_a1` | INV-4 | ATTACH not the step right after its support's PUT (V-A1, strict: a MOVE in between counts) |
| `inv5_l3`, `inv5_cells` | INV-5 | seal events (V-L3: a pending cell whose gate box is complete, whose flood cannot get out of R, and from whose legal stances no walk meets a stance with an open flood; this replaces V-L3's "a legal stance connected to the feet"), and the distinct cells ever sealed |
| `inv6_p7`, `inv6_s6` | INV-6 | V-P7 / V-S6 as the spec has them: after a PUT / scaffold piece, the flood from the top of that cell does not get out of R |
| `inv6_feet` | INV-6 | after a PUT, the flood from the bot's real feet does not get out of R (the flood is flat: a bot in a pit one block deep counts as sealed) |
| `inv8_move_temp` | INV-8 | MOVE steps while scaffold stands |
| `inv8_pieces_moved`, `inv8_pieces_multi` | INV-8 | scaffold pieces that stood across a MOVE / across 2 or more PUTs |
| `inv8_s2` | INV-8 | scaffold put into a schematic cell (V-S2) |
| `inv9_left` | INV-9 | scaffold standing at the end |
| `inv2_schem`, `inv2_attach`, `inv2_terrain`, `inv2_other` | INV-2 | durable blocks broken |
| `strays` | (V-F3) | durable blocks put outside the schematic |

Movement and reach that MCB's richer moves break by design (climbing, pillaring, long reach), apart:
`mv_m1` (feet cell not a model stance), `mv_m2` (not connected to the last feet cell in the model's walk graph),
`mv_m2_budget` (the search gave up after 4,096 stances: unknown), `mv_outside` (feet outside the working box: not
checked), `mv_p2` (PUT not from a legal stance), `mv_s3` (scaffold not at the feet), `mv_u2` (scaffold removal out of
the model's reach). `unplaced`: schematic cells not placed at the end.

The feet in an execution trace are where the bot stands, not the top of the last cell (MCB places from up to 4.5
blocks away): `inv6_feet` uses the bot's real position, `inv6_p7` / `inv6_s6` the spec's (the top of the cell).
