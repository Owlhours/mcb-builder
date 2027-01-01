package mcbc;

import java.util.ArrayDeque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The client mod's game client: the planner's {@link mcb.game.Client}, backed by the real {@code Minecraft} client and its {@code LocalPlayer}. Same
 * interface as the headless one: turn the view, hold movement keys, left/right click, pick a hotbar slot, click
 * slots in an open screen; one call to {@link #tick()} is (at least) one client tick of the real game.
 *
 * Threads. The bot runs on its own thread and the game on its render thread, in strict alternation: at the start of
 * every client tick ({@code Minecraft.tick}, after the queued packets are handled) the game hands the turn to the bot
 * and waits; the bot looks at the world, decides, sets its inputs and calls {@link #tick()}, which hands the turn
 * back and waits for the next tick. So the bot only ever reads the client's world while the game thread waits.
 * The game thread applies the inputs (see {@code mcbc.Driver}): view angles on the player, a movement input in
 * place of the keyboard's, the hotbar slot, screen clicks through {@code MultiPlayerGameMode.handleContainerInput},
 * and attack/use through the vanilla {@code Minecraft.startAttack / startUseItem / continueAttack} at the point of
 * the tick where the keyboard's clicks are handled. Nothing is sent that a vanilla client would not send.
 *
 * Beyond the headless client, three rules keep the clicks honest on a real server:
 *  - a click is only made with a view direction the server already has: if the angles changed since the last
 *    movement packet, the game first runs a tick that only turns the view (and the click is dropped if the
 *    crosshair no longer rests on the same face after it);
 *  - after a click that changed the world on the client (a placement, a finished break), the bot waits until the
 *    server has answered it (its block-changed acknowledgement), so what it sees afterwards is the server's world;
 *  - at most one use per tick.
 */
public final class LocalClient implements mcb.game.Client {
    public final Minecraft mc;
    public final LocalPlayer player;

    // ---- inputs for the next tick (bot thread) ----
    private float yaw, pitch;
    private boolean kForward, kBack, kLeft, kRight, kJump, kSneak, kSprint;
    private boolean useHeld, attackHeld;
    private boolean useClick, attackClick;
    private int wantSlot = -1;
    private final ArrayDeque<int[]> screenClicks = new ArrayDeque<>();
    private boolean wantCloseScreen, wantOpenInventory;

    /** The frame the game thread applies at its next tick (written by the bot thread during its turn). */
    public static final class Frame {
        public float yaw, pitch;
        public boolean forward, back, left, right, jump, sneak, sprint;
        public boolean attackClick, useClick, attackHeld;
        /** (MCB_EAT) the item in hand is being used (eaten): Driver starts it with MultiPlayerGameMode.useItem and keeps
         *  the vanilla client from releasing it while this is set. */
        public boolean eatHeld;
        /** (survival3, MCB_FIGHT) entity to attack at this tick's keybinds point; -1 none. */
        public int attackEntity = -1;
        public BlockPos expectPos; public int expectFace = -1;
        /** ANYFACE: the hit the click is made with, whatever the crosshair rests on (null: the crosshair's). */
        public BlockHitResult forced;
        public int slot = -1;
        public boolean closeScreen, openInventory;
        public int[] slotClick;
        public boolean waitFrame;
    }
    public final Frame frame = new Frame();
    /** (trace only) what the bot is doing, set by the planner's movement skills. */
    public volatile String note = "";
    /** What the bot is doing, for the status display. */
    @Override public void note(String what) { note = what; }

    // ---- turn taking ----
    private final Semaphore botTurn = new Semaphore(0), gameTurn = new Semaphore(0);
    /** Set by the game thread: the build is to end; the next tick() throws {@link Stop}. */
    public volatile boolean stopAsked;
    /** Thrown inside the bot thread to end the build (an Error: the bot's own catch blocks let it through). */
    public static final class Stop extends Error { public Stop() { super("build stopped", null, false, false); } }

    // ---- counters ----
    public long ticks;            // bot ticks (calls of tick())
    public long realTicks;        // game ticks the bot was given (settle and wait ticks included)
    public long settleTicks, ackWaitTicks, droppedClicks, uses, attacks, breakHolds;
    public long thinkNanos;       // time the bot thread held the turn

    // ---- observations (written by the game thread, read by the bot thread in its turn) ----
    private int[] changes = new int[256];
    private int nChanges;
    private boolean suppress;
    private final it.unimi.dsi.fastutil.longs.LongArrayList loadedChunks = new it.unimi.dsi.fastutil.longs.LongArrayList();
    /** Set by the game thread during a tick: a block use was made / a block broke on the client. */
    public boolean usedThisTick, brokeThisTick;

    public LocalClient(Minecraft mc) {
        this.mc = mc;
        this.player = mc.player;
        yaw = player.getYRot();
        pitch = player.getXRot();
    }

    // ------------------------------------------------------------------ turn taking
    /** Bot thread: wait for the first turn. */
    public void awaitFirstTurn() throws InterruptedException {
        botTurn.acquire();
        turnStart = System.nanoTime();
        if (stopAsked) throw new Stop();
    }
    private long turnStart;

    /** Game thread: give the turn to the bot. After {@link #stopAsked} always, also when it was late: it may have come to its end since and wait
     *  here; if it still thinks, the turn is one too many and never used ({@link #handOff} ends it first). */
    public void giveTurn() { botTurn.release(); }
    /** Game thread: wait for the bot to hand the turn back (true), or give up after ms (false: it is still thinking). */
    public boolean awaitTurn(long ms) throws InterruptedException { return gameTurn.tryAcquire(ms, TimeUnit.MILLISECONDS); }

    /** Bot thread: hand the prepared frame to the game and wait for the next tick. */
    void handOff() {
        // (a stopped thread gets no more turns: a tick in a finally on the way out must not wait for one)
        if (stopAsked) throw new Stop();
        thinkNanos += System.nanoTime() - turnStart;
        gameTurn.release();
        try { botTurn.acquire(); } catch (InterruptedException e) { throw new Stop(); }
        turnStart = System.nanoTime();
        realTicks++;
        if (stopAsked) throw new Stop();
    }

    /** Bot thread, last act: give the turn back for good. */
    public void finish() { gameTurn.release(); }

    // ------------------------------------------------------------------ observation
    @Override public double x() { return player.getX(); }
    @Override public double y() { return player.getY(); }
    @Override public double z() { return player.getZ(); }
    @Override public mcb.game.Vec3 velocity() { Vec3 v = player.getDeltaMovement(); return new mcb.game.Vec3(v.x, v.y, v.z); }
    @Override public boolean onGround() { return player.onGround(); }
    @Override public boolean horizontalCollision() { return player.horizontalCollision; }
    @Override public float yaw() { return yaw; }
    @Override public float pitch() { return pitch; }
    @Override public mcb.game.Vec3 eye() { Vec3 e = player.getEyePosition(); return new mcb.game.Vec3(e.x, e.y, e.z); }
    @Override public double reach() { return player.blockInteractionRange(); }
    @Override public boolean sneaking() { return player.isShiftKeyDown(); }
    @Override public float health() { return player.getHealth(); }
    @Override public boolean burning() { return player.isOnFire(); }
    @Override public boolean waterStays() { return !mc.level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.WATER_EVAPORATES, player.blockPosition()); }
    @Override public boolean dead() { return player.isDeadOrDying(); }
    // (survival) hunger, time of day, sleep, eating: what MCB_EAT / MCB_SLEEP read (all synced to the client by vanilla)
    @Override public int food() { return player.getFoodData().getFoodLevel(); }
    // (survival3, MCB_FIGHT / MCB_REPAIR) what the client sees of hostile mobs; the attack is the vanilla client's own
    // (MultiPlayerGameMode.attack + swing), only on the entity the game's own crosshair pick hits
    /** An animal the bot hunts: it counts as a hostile mob for the builder's fight; -1: none. */
    public int prey = -1;
    @Override public double[] hostiles(double r) {
        java.util.List<net.minecraft.world.entity.Entity> es = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) if ((Hooks.foe.test(e) || e.getId() == prey) && e.isAlive() && e.distanceTo(player) <= r) es.add(e);
        double[] out = new double[es.size() * 8];
        int k = 0;
        for (var e : es) {
            int kind = mcb.game.MobKind.of(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath());
            int flags = (e instanceof net.minecraft.world.entity.monster.Creeper cr && cr.getSwellDir() > 0 ? 1 : 0) | (e.isOnFire() ? 2 : 0);
            out[k++] = e.getId(); out[k++] = kind; out[k++] = e.getX(); out[k++] = e.getY(); out[k++] = e.getZ(); out[k++] = e.getBbWidth(); out[k++] = e.getBbHeight(); out[k++] = flags;
        }
        return out;
    }
    private int pendingAttack = -1;
    @Override public boolean attackEntity(int id) { pendingAttack = id; return true; }
    /** (MCB_FIGHT) attack clicks Driver dropped because the crosshair was not on the entity. */
    public long attackMisses;
    @Override public long attackMisses() { return attackMisses; }
    @Override public int crosshairEntity() {
        return mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult eh ? eh.getEntity().getId() : -1;
    }
    @Override public float attackStrength() { return player.getAttackStrengthScale(0.5f); }
    @Override public int[] durability(int slot) {
        ItemStack st = slot == 40 ? player.getOffhandItem() : slot < 36 ? player.getInventory().getItem(slot)
            : player.getItemBySlot(new net.minecraft.world.entity.EquipmentSlot[] {net.minecraft.world.entity.EquipmentSlot.FEET, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.HEAD}[slot - 36]);
        if (st.isEmpty() || !st.isDamageableItem()) return new int[] {0, 0};
        return new int[] {st.getDamageValue(), st.getMaxDamage()};
    }
    /** (MCB_TOOLS) The player's own tools, as the game rates them for the block: drops something first (stone wants a
     *  pickaxe), then silk touch as asked (only for blocks that drop something else without it), then speed. Hotbar
     *  slots before the inventory; a tool about to break (10 uses left) is left alone. */
    @Override public int toolSlot(int state, boolean silk) {
        BlockState bs = Block.stateById(state);
        var inv = player.getInventory();
        int best = -1;
        double bestScore = toolScore(ItemStack.EMPTY, bs, state, silk);
        int sel = inv.getSelectedSlot();
        for (int k = -1; k < 36; k++) {
            int i = k < 0 ? sel : k;   // (the hand first: it keeps a tie)
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || st.isDamageableItem() && st.getMaxDamage() - st.getDamageValue() <= 10) continue;
            double sc = toolScore(st, bs, state, silk);
            if (sc > bestScore) { best = i; bestScore = sc; }
        }
        return best;
    }
    private static double toolScore(ItemStack st, BlockState bs, int state, boolean silk) {
        boolean drops = !bs.requiresCorrectToolForDrops() || st.isCorrectToolForDrops(bs);
        boolean hasSilk = false;
        for (var e : st.getEnchantments().keySet()) if (e.is(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH)) hasSilk = true;
        boolean silkRight = !mcb.build.StateInfo.silk[state] || hasSilk == silk;
        return (drops ? 1e6 : 0) + (drops && silkRight ? 1e5 : 0) + st.getDestroySpeed(bs);
    }
    @Override public boolean ownTool(int slot) { ItemStack st = player.getInventory().getItem(slot); return !st.isEmpty() && st.isDamageableItem(); }
    @Override public long dayTime() { return Math.floorMod(mc.level.getOverworldClockTime(), 24000L); }
    @Override public boolean thunder() { return mc.level.isThundering(); }
    @Override public boolean sleeping() { return player.isSleeping(); }
    @Override public boolean usingItem() { return player.isUsingItem(); }
    @Override public int hostilesNear(double r) {
        int n = 0;
        for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) if (Hooks.foe.test(e) && e.isAlive() && e.distanceTo(player) <= r) n++;
        return n;
    }
    @Override public int blockLight(int x, int y, int z) { return mc.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, new BlockPos(x, y, z)); }

    public BlockState block(BlockPos pos) { return mc.level.getBlockState(pos); }
    @Override public int blockAt(int x, int y, int z) { return Block.getId(mc.level.getBlockState(new BlockPos(x, y, z))); }
    public ClientLevel level() { return mc.level; }
    @Override public boolean loaded(int x, int z) { return loaded(mc.level, x, z); }
    @Override public boolean neighborSignal(int x, int y, int z) { return mc.level.hasNeighborSignal(new BlockPos(x, y, z)); }

    public static boolean loaded(ClientLevel level, int x, int z) {
        var ch = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        return ch instanceof LevelChunk lc && !(lc instanceof net.minecraft.world.level.chunk.EmptyLevelChunk);
    }

    @Override public int changeCount() { return nChanges; }
    @Override public int[] changes() { return changes; }
    @Override public void clearChanges() { nChanges = 0; }

    /** Game thread (ClientLevel.sendBlockUpdated): a block changed in the client's world. */
    public void addChange(BlockPos pos, BlockState state) {
        if (suppress) return;
        if (nChanges * 4 + 4 > changes.length) changes = java.util.Arrays.copyOf(changes, changes.length * 2);
        int i = nChanges++ * 4;
        changes[i] = pos.getX(); changes[i + 1] = pos.getY(); changes[i + 2] = pos.getZ(); changes[i + 3] = Block.getId(state);
    }
    /** The oracle's scratch placements (client copy only) are not world changes. */
    void suppressChanges(boolean s) { suppress = s; }

    /** Game thread: a chunk arrived. */
    public void chunkLoaded(int cx, int cz) { loadedChunks.add(net.minecraft.world.level.ChunkPos.pack(cx, cz)); }
    /** Bot thread: the chunks that arrived since the last call. */
    @Override public long[] takeLoadedChunks() { long[] r = loadedChunks.toLongArray(); loadedChunks.clear(); return r; }

    @Override public int[] lyingItems(double r) {
        var list = mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, player.getBoundingBox().inflate(r), e -> e.isAlive() && e.onGround());
        int[] out = new int[list.size() * 5];
        int k = 0;
        for (var e : list) {
            net.minecraft.core.BlockPos p = e.blockPosition();
            out[k++] = p.getX(); out[k++] = p.getY(); out[k++] = p.getZ();
            out[k++] = mcb.mc.BlockFacts.itemId(e.getItem().getItem()); out[k++] = e.getItem().getCount();
        }
        return out;
    }
    /** (logistics) a shulker box item's contents as {item, count, ...}, read from its container component (the server
     *  sends it with the item); null if the slot holds no container item. */
    @Override public int[] containerItems(int i) {
        ItemStack st = player.getInventory().getItem(i);
        var cc = st.get(net.minecraft.core.component.DataComponents.CONTAINER);
        if (cc == null) return null;
        java.util.List<ItemStack> l = cc.nonEmptyItemCopyStream().toList();
        int[] r = new int[l.size() * 2];
        for (int k = 0; k < l.size(); k++) { r[2 * k] = mcb.mc.BlockFacts.itemId(l.get(k).getItem()); r[2 * k + 1] = l.get(k).getCount(); }
        return r;
    }
    @Override public mcb.game.Stack inventorySlot(int i) { return mcb.mc.Convert.stack(player.getInventory().getItem(i)); }
    @Override public int count(int item) { return mcb.mc.Convert.count(player.getInventory(), item); }
    @Override public java.util.Map<String, Integer> enchantments(int i) { return mcb.mc.Convert.enchantments(player.getInventory().getItem(i)); }
    @Override public int selectedSlot() { return player.getInventory().getSelectedSlot(); }
    @Override public boolean screenOpen() { return mc.gui.screen() != null; }
    @Override public boolean ownServer() { return mc.getSingleplayerServer() != null; }
    /** The id of the container whose contents the server sent last (set on the game thread by the packet mixin). */
    public static volatile int contentsArrived = -1;
    /** A container's screen is open and its contents have arrived. The server sends the contents in a packet of
     *  their own after the one that opens the screen; until it is handled every slot of the new menu reads empty,
     *  and the planner, which reads and takes from the slots at once, would take an empty slot for a used-up one. */
    @Override public boolean containerOpen() {
        var m = player.containerMenu;
        return m != player.inventoryMenu && m.containerId == contentsArrived;
    }
    public AbstractContainerMenu menu() { return player.containerMenu; }
    @Override public int menuSize() { return player.containerMenu.slots.size(); }
    @Override public mcb.game.Stack menuSlot(int slot) { return mcb.mc.Convert.stack(player.containerMenu.getSlot(slot).getItem()); }
    @Override public mcb.game.Stack cursor() { return mcb.mc.Convert.stack(player.containerMenu.getCarried()); }
    @Override public String menuName() { return player.containerMenu.getClass().getSimpleName(); }

    @Override public boolean plain(int menuSlot) { return mcb.mc.Convert.plain(player.containerMenu.getSlot(menuSlot).getItem()); }
    @Override public boolean plainInventory(int i) { return mcb.mc.Convert.plain(player.getInventory().getItem(i)); }
    @Override public int[] carts(int x0, int y0, int z0, int x1, int y1, int z1) { return mcb.mc.Convert.carts(mc.level, x0, y0, z0, x1, y1, z1); }

    /** The block face under the crosshair (blocks only, as the headless client), from the current eye and view. */
    @Override public mcb.game.Hit lastHit() { BlockHitResult h = lastBlockHit(); return h == null ? null : mcb.mc.Convert.hit(h); }
    BlockHitResult lastBlockHit() {
        if (screenOpen()) return null;
        Vec3 eye = player.getEyePosition(), view = ClientOracle.viewVector(player.getXRot(), player.getYRot());
        double r = reach();
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(view.x * r, view.y * r, view.z * r), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }
    private BlockHitResult pickAt(float yaw, float pitch) {
        Vec3 eye = player.getEyePosition(), view = ClientOracle.viewVector(pitch, yaw);
        double r = reach();
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(view.x * r, view.y * r, view.z * r), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }
    @Override public boolean isBreaking() { return mc.gameMode != null && mc.gameMode.isDestroying(); }
    @Override public long breakHolds() { return breakHolds; }

    // ------------------------------------------------------------------ inputs
    @Override public void look(float yaw, float pitch) {
        this.yaw = yaw;
        this.pitch = Math.max(-90.0f, Math.min(90.0f, pitch));
    }
    @Override public void keys(boolean forward, boolean back, boolean left, boolean right, boolean jump, boolean sneak, boolean sprint) {
        kForward = forward; kBack = back; kLeft = left; kRight = right; kJump = jump; kSneak = sneak; kSprint = sprint;
    }
    @Override public int heldKeys() {
        return (kForward ? 1 : 0) | (kBack ? 2 : 0) | (kLeft ? 4 : 0) | (kRight ? 8 : 0) | (kJump ? 16 : 0) | (kSneak ? 32 : 0) | (kSprint ? 64 : 0);
    }
    @Override public void releaseKeys() { keys(false, false, false, false, false, false, false); }
    @Override public void sneak(boolean s) { kSneak = s; }
    @Override public void jump(boolean j) { kJump = j; }
    @Override public void selectSlot(int slot) { wantSlot = slot; }
    @Override public void clickUse() { useClick = true; }
    private BlockHitResult forcedHit;
    /** ANYFACE: the next click (use or attack) is made on this block face and point, as a vanilla server accepts it. */
    @Override public void forceHit(mcb.game.Hit h) {
        forcedHit = new BlockHitResult(new net.minecraft.world.phys.Vec3(h.px, h.py, h.pz), net.minecraft.core.Direction.from3DDataValue(h.face), new BlockPos(h.x, h.y, h.z), false);
    }
    @Override public void clickAttack() { attackClick = true; }
    @Override public void holdAttack(boolean held) { attackHeld = held; }
    @Override public void holdUse(boolean held) { useHeld = held; }
    /** (MCB_EAT) holdUse uses the item in hand (eating) only while this is on; never a block. */
    private boolean itemUse;
    @Override public void allowItemUse(boolean on) { itemUse = on; }
    @Override public void openInventory() { wantOpenInventory = true; }
    @Override public void closeScreen() { wantCloseScreen = true; }
    @Override public void clickSlot(int slot, int button, mcb.game.SlotClick type) { screenClicks.add(new int[] {slot, button, ContainerInput.valueOf(type.name()).ordinal()}); }
    @Override public int queuedSlotClicks() { return screenClicks.size(); }

    /** The rotation the server last had from this client (LocalPlayer's last sent angles). */
    public static java.util.function.Function<LocalPlayer, float[]> sentRotation;
    /** Block predictions the server has not answered yet. */
    public static java.util.function.ToIntFunction<ClientLevel> pendingPredictions;

    private boolean rotationSent() {
        float[] s = sentRotation.apply(player);
        return same(s[0], yaw) && s[1] == pitch && same(player.getYRot(), yaw) && player.getXRot() == pitch && s[0] == player.getYRot();
    }

    private static boolean same(float a, float b) { return Math.abs(net.minecraft.util.Mth.wrapDegrees(a - b)) < 1e-3f; }

    private long waitStart;
    /** For waits on the server (a screen to open ...): true while the wait that began at w == 0 is under 2 seconds. */
    @Override public boolean waitingForServer(int w) {
        if (answersLate > 0) return true;   // (step clock: the callers' tick limits count, not a server busy for 2 s of wall time)
        if (w == 0) waitStart = System.currentTimeMillis();
        return System.currentTimeMillis() - waitStart < 2000;
    }

    /** Client ticks an answer of the server is seen later than at 1x; 0 unless a part that runs the client on another clock sets it, at start-up. */
    static int answersLate;
    @Override public int answerTicks(int n) { return n + answersLate; }

    private void fill(Frame f, boolean clicks, boolean moveKeys) {
        f.yaw = yaw; f.pitch = pitch;
        f.forward = moveKeys && kForward; f.back = moveKeys && kBack; f.left = moveKeys && kLeft; f.right = moveKeys && kRight;
        f.jump = moveKeys && kJump; f.sprint = moveKeys && kSprint; f.sneak = kSneak;
        f.attackClick = clicks && attackClick; f.useClick = clicks && useClick; f.attackHeld = clicks && attackHeld;
        f.eatHeld = clicks && useHeld && itemUse;
        f.attackEntity = clicks ? pendingAttack : -1; if (clicks) pendingAttack = -1;
        f.expectPos = null; f.expectFace = -1; f.forced = null;
        f.slot = -1; f.closeScreen = false; f.openInventory = false; f.slotClick = null; f.waitFrame = !clicks;
    }

    // ------------------------------------------------------------------ the tick
    @Override public void tick() {
        ticks++;
        boolean click = useClick || attackClick;
        BlockHitResult want = null;
        BlockHitResult forced = forcedHit;
        forcedHit = null;
        if (click && !screenOpen()) {
            want = forced != null ? forced : pickAt(yaw, pitch);
            if (!rotationSent() && !(attackClick && forced != null)) {   // (a break aimed by its face needs no look)
                // turn first: the server must have the view the click is made with
                fill(frame, false, false);
                if (wantSlot >= 0) { frame.slot = wantSlot; }
                usedThisTick = brokeThisTick = false;
                handOff();
                settleTicks++;
                BlockHitResult again = forced != null ? forced : pickAt(yaw, pitch);
                if (want == null || again == null || !again.getBlockPos().equals(want.getBlockPos()) || again.getDirection() != want.getDirection()) {
                    useClick = attackClick = false; droppedClicks++; want = null;
                } else want = again;
            }
        }
        fill(frame, true, true);
        if (want != null) { frame.expectPos = want.getBlockPos().immutable(); frame.expectFace = want.getDirection().get3DDataValue(); }
        frame.forced = forced;
        if (forced != null && frame.attackHeld) { frame.expectPos = forced.getBlockPos().immutable(); frame.expectFace = forced.getDirection().get3DDataValue(); }
        if (useClick) uses++;
        if (attackClick) attacks++;
        frame.slot = wantSlot;
        frame.closeScreen = wantCloseScreen;
        frame.openInventory = wantOpenInventory && !wantCloseScreen;
        frame.slotClick = wantCloseScreen ? null : screenClicks.poll();
        if (wantCloseScreen) screenClicks.clear();
        wantSlot = -1; wantCloseScreen = false; wantOpenInventory = false;
        useClick = false; attackClick = false;
        usedThisTick = brokeThisTick = false;
        handOff();
        // the server's answer to what this tick predicted, before the bot looks again
        if ((usedThisTick || brokeThisTick) && pendingPredictions != null) {
            long t0 = System.currentTimeMillis();
            int n = 0;
            while (pendingPredictions.applyAsInt(mc.level) > 0 && n < 200 && (answersLate > 0 || System.currentTimeMillis() - t0 < 3000)) {
                fill(frame, false, false);
                usedThisTick = brokeThisTick = false;
                handOff();
                ackWaitTicks++;
                n++;
            }
        }
    }
}
