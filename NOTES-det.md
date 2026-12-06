# NOTES-det: Java survival env determinism (simsurv DET side task, 12-06)

Goal: two identical runs of the Java survival env (MCB_SURVIVAL, restored terrain, stage-A switches) give identical
rows; mobs off first, then mobs on. Baseline: j0b vs j0c exact rows 1/43 (MCB_DETRAND + MCB_SURV_NOMOBS + terrain).

## Tools (tools/)
- `detjob.sh <list> <rung>`: survjob.sh for these tests (stage-A switches, restored terrain, DETRAND with
  AG=/work/bin/detrand-det.jar, MOBS=1 for mobs on, MCB_DETPROBE probes in /work/tr/<rung>/probe).
- `rowcmp.py <rungA> <rungB>`: rows column by column (wall_ms, rung ignored).
- `probecmp.py a.probe b.probe`: first tick each hidden-state column differs (DetProbe: level random seed, randValue,
  player random, loaded chunks, entities, scheduled block/fluid ticks, player position).
- `trdiff.py a.mcbt b.mcbt`: first differing row per trace stream.
- `gendiff.py a.bin.gz b.bin.gz`: cell diffs of two block dumps (MCB_DETPROBE_DUMP=1: area dump after generation
  (gen0) and after loadAll's 40 ticks (gen1)).

## Findings, in the order found
1. Baseline (DETRAND, no sync), probe on e4c79621: hidden state differs already at the bot's tick 0: entities 9 vs 21
   (worldgen animals outside the cleared box), scheduled block ticks 3861 vs 3965, fluid ticks 511 vs 573; loaded
   chunks differ from tick 5 (1521 vs 1548: async loading of the player's view). First visible effect: an `env`
   block change (grass -> dirt, random tick) at tick 216 in one run only.
2. Worldgen is not deterministic with worker threads: features of neighbouring chunks overlap (ore blobs: diorite vs
   granite vs andesite, coal ore vs stone) and the order in which the threads decorate neighbours varies.
3. Fix A (agent, MCB_SURV_DET): `net.minecraft.TracingExecutor` (Util.backgroundExecutor and Util.ioPool: worldgen,
   light, chunk loading, IO, the chunk task dispatchers) runs every task at once on the submitting thread
   (DetRandHook.exec). Details that mattered:
   - a queueing trampoline deadlocks (IOWorker.isOldChunkAround and the Blender join IO / background futures from
     inside worldgen tasks): tasks must run nested;
   - running nested, AbstractConsecutiveExecutor re-submits itself after every task (run -> registerForExecution ->
     execute(this)): a runnable already running on this thread is flagged and re-run when it returns (flat stack);
   - `TracingExecutor.forName(name)` returns the raw ExecutorService (outside IDE/Tracy): noise filling and biome
     init still ran on Worker-Main-1 until forName was patched to return the TracingExecutor itself.
   With A, generation is identical cell for cell (gen0 dumps: 0 cells differ, same scheduled ticks).
4. Level.randValue (random-tick LCG) starts from a thread-local random and the level random is reset only at the bot's
   start (DetRand): the 40 settle ticks of loadAll and the terrain restore ran with differing random ticks (6 cells
   differed after them, outside the restored box; the level random then diverged at tick 55). Fix B (Env, MCB_SURV_DET):
   both fixed from the world seed right after initServer, before any tick.
5. With A+B: small5 repeat 4/5 exact rows, 4/5 probes identical tick for tick (s7). The odd one (abd9b6) came from a
   generation that still differed in 1 run of ~5 (two discrete variants, ore-blob order again). Only the main thread
   runs game code now (jstack), so the order itself varied: `DistanceManager.chunksToUpdateFutures` is a
   ReferenceOpenHashSet of ChunkHolders iterated in identity-hash order, and that order decides in which order chunk
   futures (generation steps) are scheduled. Identity hashes differ run to run. Fix C (agent): in DistanceManager,
   ServerLevel (navigatingMobs), ServerChunkCache (chunkHoldersToBroadcast), and for mobs Brain and GateBehavior, the
   hash sets/maps created are swapped for their insertion-ordered (Linked) variants. Also the two thread-local randoms
   left (PlayerSpawnFinder's start offset, Level.randValue's initial value) come from a fixed counter.
   abd9b6 generation 6/6 identical after C (before: variants in 2/6 and 1/6).
6. Speed: chunk saving now runs on the server thread, and the GameTestServer forces synchronous (DSYNC) region-file
   writes (MinecraftServer.forceSynchronousWrites = true): RegionFile.write/writeHeader were ~60 % of main-thread
   samples. Fix D (agent, MCB_SURV_DET): forceSynchronousWrites false (durability only; no game logic reads it).
   Per tick vs j0b on the first builds: x2.6 before D, x1.55 after. The rest of the cost is world generation on one
   thread (noise fill, surface, biomes dominate samples during loadAll).
7. 43-build repeat (sv43, mobs off) with A+B+C (det2 jar, before D): 13/13 exact before it was stopped for D; rerun
   with D (det3) as det-q43{a,b}{0,1}.
8. sv43 repeat with A+B+C+D (det3 jar, svd5 classes; rungs det-q43{a,b}{0,1}): **41/43 exact rows**, mobs off.
   Per tick x1.85 vs j0b/j0c (wall 6369 s vs 3457 s over 43 builds). The two misses (32cf56, 95ff4e) both: generation
   identical (gen0), divergence during loadAll's 40 settle ticks: a worldgen villager's own random drew differently at
   settle tick 5 (entity AI), then the level random.
9. Root of the misses: identity hash codes. `System.identityHashCode(new Object())` on the server thread, logged at
   probe points: equal in runs that repeat, different in runs that do not, already at the first line of bootSurvival.
   HotSpot hands identity hashes out of a per-thread xorshift generator; its start state is fixed, but the number of
   hashes the server thread asks for during library init varies (SharedConstants.<clinit>: netty / logging; then
   PackRepository.reload), about every other run under the Ladder (1 in 10 in a bare harness). Every identity-hash
   ordered collection (Brain, POI sections, gossip, enum-keyed maps ...) then iterates differently. Moving the init to
   a helper thread fixed stage 1 but the pack discovery still varied (objects first hashed on the helper).
   Fix E (DetHash, server module): the server thread's generator state (_hashStateW..Z in the native thread, found at
   run time by diffing the thread's memory around one identity hash: int offset 270 on this JDK) is re-seeded from
   fixed values after SharedConstants init, after pack discovery, after boot, and at the start of every server tick.
   Boot idh stages then identical 8/8 (before: 2-3 variants in 8).
10. With E (det4 + svd12) small5 mobs ON: **5/5 exact rows, probes identical tick for tick** (det-m2). But the
    32cf56 settle check still varied: the identity hash sequence also shifted inside world generation (pinSite's
    getChunk of the 19th chunk, in about half the runs). Hash-step tracer (agent, MCB_DET_HTRACE=owner#method,...:
    counts the xorshift steps each traced call consumed): ChunkStatusTasks.generateFeatures asked for 2 more identity
    hashes in some runs, outside the feature placements. Cause: GC-dependent caches of objects without their own
    hashCode: ResourceKey interns keys in a weak-valued map (a collected key comes back as a new object = a new identity
    hash); likewise TagKey's weak interner, EncoderCache (soft values), Block's weak-keyed shape cache. Fix F (agent):
    made strong (all bounded). (Note: the order of agent log lines in merged stdout/stderr is not meaningful.)
11. sv43 repeat with A-E (det4 jar + svd12, rungs det-h43*): **41/43 exact rows** again, the same two builds
    (32cf56, 95ff4e: both village sites), each flipping between the same two outcomes as in q43 (e.g. 32cf56 ticks
    25700 or 24236 in both campaigns): a binary branch. With F (det5) the 32cf56 settle check still split (gB: 2
    outcomes in 4; gC 3/3 one outcome). What is left: worldgen villagers' AI during the first settle ticks (a
    villager's own random draws once more or less at settle tick 5); the identity-hash sequence is not the cause
    there any more (runs with identical hash sequences still split). Not found within the time box.
12. Mobs on (det5 + svd15): **fast16 16/16 exact** (det-mF), **4 long night builds 4/4 exact** (det-mL: 47k-108k
    ticks, skeletons/zombies seen, engagements, a death), small5 5/5 (det-m2, det4). Mobs off, the two village builds
    with det5 (det-v{a,b,c}, 3 runs): 32cf56 1 of 3 pairs exact (two outcomes), 95ff4e three outcomes.
13. Speed, concurrent A/B on small5 (det-spbase vs det-spdet, same host load): SurvivalRun wall x1.16, whole JVM
    x1.07 (boot is a little slower, generation about the same). sv43 campaigns vs j0b/j0c (run earlier, other host
    load): x1.85 (q43) and x2.1 (h43, host load ~70-130): the long builds pay for light and chunk work on the server
    thread.

## How to use
- Agent: `adapter/detrand/build.sh "$(/work/mcb-sim/harness/mc-classpath.sh)" /work/bin/detrand-det5.jar` (built).
- Classes: built from this branch (e.g. /work/bin/svd15).
- Env: `MCB_DETRAND=1 MCB_SURV_DET=1` and `java -javaagent:/work/bin/detrand-det5.jar ...` (as survjob.sh with
  AG=-javaagent:/work/bin/detrand-det5.jar). MCB_SURV_DET without the agent fails loudly (Env.detLevels).
  Without MCB_SURV_DET the agent behaves exactly as the old detrand.jar (all new patches are gated).
- Diagnostics (off by default): MCB_DETPROBE=<dir> (per-tick hidden-state lines, gen dumps with
  MCB_DETPROBE_DUMP=1, settle lines, boot-stage identity hashes "detidh" on stderr), MCB_DET_HTRACE=owner#method,...
  (identity hashes per call), MCB_SURV_DET_NOORDER=1 (ablation: no insertion-ordered collections).
