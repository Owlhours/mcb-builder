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
