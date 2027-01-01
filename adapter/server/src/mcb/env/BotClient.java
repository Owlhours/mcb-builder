package mcb.env;

import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.core.component.DataComponents;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import java.util.ArrayDeque;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.world.level.LightLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.core.Direction;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The bot's game client for a server-side bot player (the singleplayer mod and the headless runs): the planner's
 * {@link mcb.game.Client} on a {@link BotPlayer}. This is the only way the bot may observe or affect the world, and it offers exactly what
 * a person at a keyboard and mouse has: turn the view, hold movement keys, left/right click, pick a hotbar slot,
 * click slots in an open inventory/chest screen. One call to {@link #tick()} is one client tick followed by one
 * server tick.
 *
 * Fidelity notes. Movement is computed by the vanilla player physics from the key states (see {@link BotPlayer}).
 * Clicks follow the vanilla client's Minecraft.tick/handleKeybinds/startUseItem/startAttack/continueAttack and
 * MultiPlayerGameMode block-breaking logic, and reach the server through the server's real packet handlers
 * (ServerGamePacketListenerImpl.handleUseItemOn, handlePlayerAction, handleContainerClick ...), so every server-side
 * check (reach, placement rules, break timing, container validity) applies. What the crosshair points at is found
 * with the same ray cast the client uses (Entity.pick over block outline shapes, block interaction range).
 *
 * Where the vanilla client differs between game versions (the arm-swing packets, the teleport confirmation, ...) this
 * class asks {@link ClientProtocol}, which each version implements in its own overlay (adapter/versions/&lt;mc&gt;).
 */
public final class BotClient implements mcb.game.Client {
    private final Env env;
    public final BotPlayer player;
    private final FakeConnection conn;
    private ServerGamePacketListenerImpl net;

    // ---- inputs for the next tick ----
    private float yaw, pitch;
    private boolean kForward, kBack, kLeft, kRight, kJump, kSneak, kSprint;
    private boolean useHeld, attackHeld;
    private boolean useClick, attackClick;
    private int wantSlot = -1;
    private final ArrayDeque<int[]> screenClicks = new ArrayDeque<>();
    private boolean wantCloseScreen, wantOpenInventory;

    // ---- client-side state (mirrors Minecraft / MultiPlayerGameMode fields) ----
    private int rightClickDelay, missTime;
    private boolean isDestroying;
    private BlockPos destroyPos = new BlockPos(-1, -1, -1);
    private Direction destroyFace;        // MultiPlayerGameMode.destroyDirection (only kept where the version has it)
    private ItemStack destroyingItem = ItemStack.EMPTY;
    private float destroyProgress;
    private int destroyDelay;
    private int sequence;
    private boolean inventoryScreen;      // own inventory screen (client-side only)
    private int openContainerId = -1;     // server-opened container screen
    private HitResult hit;
    public long ticks;

    // ---- observations ----
    /** Block changes the server told this client about since the last drain: {x, y, z, stateId}. */
    private int[] changes = new int[256];
    private int nChanges;
    public long teleports;

    BotClient(Env env, BotPlayer player, FakeConnection conn) {
        this.env = env;
        this.player = player;
        this.conn = conn;
        conn.sink = this::onPacket;
        // MCB_LINT: the Grim linter watches this client's packets (report only)
        if (GrimLinter.PROFILE != null) addTap(new GrimLinter(this, GrimLinter.PROFILE));
    }

    /** (survmid) MCB_LOGOFF: log off, let the server run (site unloaded) until {@code until} holds or maxTicks
     *  passed, log in again at the same spot. Returns the server ticks that passed. See {@link Env#logoff}. */
    public long logoff(java.util.function.BooleanSupplier until, long maxTicks) {
        long n = env.logoff(this, conn, until, maxTicks);
        if (timer != null) timer.gameLeft(n);   // (timer) the module resets on leaving the game; its clock follows the time offline
        return n;
    }

    /** Adds a tap beside those there (TeeTap). */
    public void addTap(TraceTap t) { tap = TeeTap.add(tap, t); }
    /** Takes a tap out (also from inside tees). */
    public void removeTap(TraceTap t) { tap = TeeTap.remove(tap, t); }

    void attach() {
        net = player.connection;
        net.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        yaw = player.getYRot();
        pitch = player.getXRot();
    }

    private final ArrayDeque<Integer> pendingTeleports = new ArrayDeque<>();

    public final java.util.TreeMap<String, Integer> packetStats = new java.util.TreeMap<>();
    public boolean collectPacketStats;

    private void onPacket(Packet<?> p) {
        if (collectPacketStats) packetStats.merge(p.getClass().getSimpleName(), 1, Integer::sum);
        if (p instanceof ClientboundBlockUpdatePacket b) {
            addChange(b.getPos(), b.getBlockState());
        } else if (p instanceof ClientboundSectionBlocksUpdatePacket s) {
            s.runUpdates(this::addChange);
        } else if (p instanceof ClientboundPlayerPositionPacket t) {
            pendingTeleports.add(t.id());
        } else if (p instanceof ClientboundChunkBatchFinishedPacket) {
            pendingBatchAcks++;
        } else if (p instanceof ClientboundOpenScreenPacket o) {
            openContainerId = o.getContainerId();
            if (tap != null) { tap.screenIsBox(o.getType() == MenuType.SHULKER_BOX); tap.screen(true, true); }
            screenLog = (screenLog + " open#" + o.getContainerId() + "@" + clientTicks).substring(Math.max(0, screenLog.length() - 200));
        } else if (p instanceof ClientboundContainerClosePacket cc) {
            openContainerId = -1;
            screenClicks.clear();   // meant for the screen that is gone
            if (tap != null) tap.screen(false, true);
            screenLog = (screenLog + " close#" + cc.getContainerId() + "@" + clientTicks).substring(Math.max(0, screenLog.length() - 200));
        }
    }

    /** (MCB_REPLAY) The replay trace writer, or null (the default): see {@link TraceTap}. */
    public TraceTap tap;
    private boolean hitForced;

    private void addChange(BlockPos pos, BlockState state) {
        if (tap != null) tap.change(pos.getX(), pos.getY(), pos.getZ(), Block.getId(state));
        if (nChanges * 4 + 4 > changes.length) changes = java.util.Arrays.copyOf(changes, changes.length * 2);
        int i = nChanges++ * 4;
        changes[i] = pos.getX(); changes[i + 1] = pos.getY(); changes[i + 2] = pos.getZ(); changes[i + 3] = Block.getId(state);
    }

    private int pendingBatchAcks;

    /**
     * Protocol housekeeping a real client does on its own: confirm teleports, and acknowledge chunk batches (the
     * server only reports block changes in chunks it has finished sending, and only sends more chunks once the
     * previous batch is acknowledged).
     */
    private void acceptTeleports() {
        while (pendingBatchAcks > 0) {
            pendingBatchAcks--;
            net.handleChunkBatchReceived(new ServerboundChunkBatchReceivedPacket(25.0f));
        }
        while (!pendingTeleports.isEmpty()) {
            // ClientPacketListener.handleMovePlayer: confirm, and (since 26.3) stop breaking
            ClientProtocol.acceptTeleport(net, pendingTeleports.poll(), player);
            if (ClientProtocol.STOP_BREAK_ON_TELEPORT) stopDestroyBlock();
            teleports++;
        }
        if (nChanges < 0) throw new IllegalStateException();
    }

    /** Administrator action (site setup only, never used by the bot): put the player somewhere. */
    public void adminTeleport(double x, double y, double z) {
        net.teleport(x, y, z, yaw, pitch);
        acceptTeleports();
        player.setDeltaMovement(Vec3.ZERO);
        env.level.getChunkSource().move(player);
    }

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
    private BlockHitResult forcedHit;
    @Override public void forceHit(mcb.game.Hit h) {
        forcedHit = new BlockHitResult(new Vec3(h.px, h.py, h.pz), Direction.from3DDataValue(h.face), new BlockPos(h.x, h.y, h.z), false);
    }
    @Override public void setReach(double r) {
        var a = player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE);
        if (a != null) a.setBaseValue(r);
    }
    @Override public boolean sneaking() { return player.isShiftKeyDown(); }
    @Override public float health() { return player.getHealth(); }
    @Override public boolean burning() { return player.isOnFire(); }
    @Override public boolean waterStays() { return !env.level.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES, player.blockPosition()); }
    @Override public boolean dead() { return player.isDeadOrDying(); }
    @Override public int food() { return player.getFoodData().getFoodLevel(); }
    @Override public long dayTime() { return Math.floorMod(env.level.getOverworldClockTime(), 24000L); }
    @Override public boolean thunder() { return env.level.isThundering(); }
    @Override public boolean sleeping() { return player.isSleeping(); }
    @Override public boolean usingItem() { return player.isUsingItem(); }
    @Override public int hostilesNear(double r) {
        return env.level.getEntities((net.minecraft.world.entity.Entity) null, player.getBoundingBox().inflate(r), e -> e instanceof net.minecraft.world.entity.monster.Enemy && e.isAlive() && e.distanceTo(player) <= r).size();
    }
    @Override public int blockLight(int x, int y, int z) { return env.level.getBrightness(LightLayer.BLOCK, new BlockPos(x, y, z)); }
    // (survival3, MCB_FIGHT) what the client sees of hostile mobs; attacks as Minecraft.startAttack's entity branch
    @Override public double[] hostiles(double r) {
        var es = env.level.getEntities((net.minecraft.world.entity.Entity) null, player.getBoundingBox().inflate(r), e -> e instanceof net.minecraft.world.entity.monster.Enemy && e.isAlive() && e.distanceTo(player) <= r);
        double[] out = new double[es.size() * 8];
        int k = 0;
        for (var e : es) {
            int kind = mcb.game.MobKind.of(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath());
            int flags = (e instanceof net.minecraft.world.entity.monster.Creeper cr && cr.getSwellDir() > 0 ? 1 : 0) | (e.isOnFire() ? 2 : 0);
            out[k++] = e.getId(); out[k++] = kind; out[k++] = e.getX(); out[k++] = e.getY(); out[k++] = e.getZ(); out[k++] = e.getBbWidth(); out[k++] = e.getBbHeight(); out[k++] = flags;
        }
        return out;
    }
    private int pendingAttack = -1;
    public long attacks;
    @Override public boolean attackEntity(int id) { pendingAttack = id; return true; }
    /** (MCB_FIGHT) keep the crosshair's entity up to date (only while fighting: the entity pick costs a little). */
    private boolean wantCrosshair;
    @Override public void trackCrosshair(boolean on) { wantCrosshair = on; }
    @Override public float attackStrength() { return player.getAttackStrengthScale(0.5f); }
    @Override public int[] durability(int slot) {
        ItemStack st = slot == 40 ? player.getOffhandItem() : slot < 36 ? player.getInventory().getItem(slot) : player.getItemBySlot(new EquipmentSlot[] {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD}[slot - 36]);
        if (st.isEmpty() || !st.isDamageableItem()) return new int[] {0, 0};
        return new int[] {st.getDamageValue(), st.getMaxDamage()};
    }
    /** The vanilla client's entity attack range check: the eye within entityInteractionRange of the box. */
    /** (MCB_FIGHT) The entity under the crosshair, as the vanilla client's GameRenderer.pick finds it: the view ray from the
     *  eye, out to the larger of the two interaction ranges, stopped by the first block it meets; the entity hit counts
     *  only within the entity interaction range and in front of that block. null if none. */
    private net.minecraft.world.entity.Entity pickEntity() {
        double br = player.blockInteractionRange(), er = player.entityInteractionRange(), max = Math.max(br, er);
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition(1f), view = player.getViewVector(1f);
        net.minecraft.world.phys.HitResult bh = player.pick(max, 1f, false);
        double maxSq = bh.getType() != HitResult.Type.MISS ? bh.getLocation().distanceToSqr(eye) : max * max;
        net.minecraft.world.phys.Vec3 end = eye.add(view.scale(max));
        net.minecraft.world.phys.AABB box = player.getBoundingBox().expandTowards(view.scale(max)).inflate(1.0);
        EntityHitResult eh = ProjectileUtil.getEntityHitResult(player, eye, end, box,
            EntitySelector.CAN_BE_PICKED, maxSq);
        if (eh == null || eh.getLocation().distanceToSqr(eye) > er * er) return null;
        return eh.getEntity();
    }
    @Override public int crosshairEntity() { var e = crosshairEntity0; return e == null ? -1 : e.getId(); }
    /** The crosshair's entity as of the last tick's pick. */
    private net.minecraft.world.entity.Entity crosshairEntity0;
    /** (MCB_FIGHT) attack clicks dropped because the crosshair was not on the entity. */
    public long attackMisses;
    @Override public long attackMisses() { return attackMisses; }
    @Override public void allowItemUse(boolean on) { itemUse = on; }
    /** (survival) A use click that hits no block uses the held item (Minecraft.startUseItem's item branch). */
    boolean itemUse;

    /** What the client knows of the world (loaded chunks around the player). */
    public BlockState block(BlockPos pos) { return env.level.getBlockState(pos); }
    @Override public int blockAt(int x, int y, int z) { return Block.getId(env.level.getBlockState(new BlockPos(x, y, z))); }
    public net.minecraft.world.level.Level level() { return env.level; }
    @Override public boolean loaded(int x, int z) { return loaded(env.level, x, z); }
    @Override public boolean neighborSignal(int x, int y, int z) { return env.level.hasNeighborSignal(new BlockPos(x, y, z)); }

    /** Whether the chunk holding (x, z) is loaded in {@code level}. */
    public static boolean loaded(net.minecraft.world.level.Level level, int x, int z) { return level.hasChunk(x >> 4, z >> 4); }
    /** Chunks that arrived since the last call, as ChunkPos longs. The server-side bot is never sent chunks it has to
     *  read again (its site is pinned): always none. */
    @Override public long[] takeLoadedChunks() { return NO_CHUNKS; }
    private static final long[] NO_CHUNKS = new long[0];

    @Override public int changeCount() { return nChanges; }
    /** Returns the backing array of {x,y,z,stateId} quadruples; valid entries: changeCount(). Call clearChanges() after. */
    @Override public int[] changes() { return changes; }
    @Override public void clearChanges() { nChanges = 0; }

    /** MCB_RECOVER: items floating in water count as lying (seen and picked up; the bot swims to them with MCB_SWIM). In the
     *  survival world only (int3: MCB_RECOVER is on by default and must leave the depot and client envs as they were). */
    static final boolean RECOVER_ON = mcb.bot.Sw.env("MCB_RECOVER") != null;
    @Override public int[] lyingItems(double r) {
        var list = player.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, player.getBoundingBox().inflate(r), e -> e.isAlive() && (e.onGround() || RECOVER_ON && env.survival && e.isInWater()));
        int[] out = new int[list.size() * 5];
        int k = 0;
        for (var e : list) {
            net.minecraft.core.BlockPos p = e.blockPosition();
            out[k++] = p.getX(); out[k++] = p.getY(); out[k++] = p.getZ();
            out[k++] = mcb.mc.BlockFacts.itemId(e.getItem().getItem()); out[k++] = e.getItem().getCount();
        }
        return out;
    }
    public static String lastUseDebug = "";
    String screenLog = ""; long clientTicks;
    @Override public String debugBlock(int x, int y, int z) {
        if (x == Integer.MIN_VALUE) return lastUseDebug + " screens:" + screenLog + " now=" + clientTicks;
        BlockPos pos = new BlockPos(x, y, z);
        var be = env.level.getBlockEntity(pos);
        String r = "be=" + (be == null ? "none" : be.getClass().getSimpleName());
        if (be instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity sb) {
            var st = env.level.getBlockState(pos);
            boolean can;
            try { var m = ShulkerBoxBlock.class.getDeclaredMethod("canOpen", net.minecraft.world.level.block.state.BlockState.class, net.minecraft.world.level.Level.class, BlockPos.class, net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity.class); m.setAccessible(true); can = (boolean) m.invoke(null, st, env.level, pos, sb); }
            catch (ReflectiveOperationException e) { can = false; r += " err=" + e; }
            r += " anim=" + sb.getAnimationStatus() + " canOpen=" + can + " facing=" + st.getValue(ShulkerBoxBlock.FACING) + " playerBox=" + player.getBoundingBox() + " menu=" + player.containerMenu.getClass().getSimpleName() + " loaded=" + player.connection.hasClientLoaded();
        }
        return r;
    }
    @Override public int[] containerItems(int i) {
        ItemStack st = player.getInventory().getItem(i);
        var cc = st.get(DataComponents.CONTAINER);
        if (cc == null) return null;
        java.util.List<ItemStack> l = cc.nonEmptyItemCopyStream().toList();
        int[] r = new int[l.size() * 2];
        for (int k = 0; k < l.size(); k++) { r[2 * k] = mcb.mc.BlockFacts.itemId(l.get(k).getItem()); r[2 * k + 1] = l.get(k).getCount(); }
        return r;
    }
    @Override public mcb.game.Stack inventorySlot(int i) { return stack(player.getInventory().getItem(i)); } // 0-8 hotbar, 9-35 main
    @Override public int count(int item) { return mcb.mc.Convert.count(player.getInventory(), item); }
    @Override public java.util.Map<String, Integer> enchantments(int i) { return mcb.mc.Convert.enchantments(player.getInventory().getItem(i)); }
    @Override public int selectedSlot() { return player.getInventory().getSelectedSlot(); }
    @Override public boolean screenOpen() { return inventoryScreen || openContainerId >= 0; }
    @Override public boolean containerOpen() { return openContainerId >= 0; }
    public AbstractContainerMenu menu() { return player.containerMenu; }
    @Override public int menuSize() { return player.containerMenu.slots.size(); }
    @Override public mcb.game.Stack menuSlot(int slot) { return stack(player.containerMenu.getSlot(slot).getItem()); }
    @Override public mcb.game.Stack cursor() { return stack(player.containerMenu.getCarried()); }
    @Override public boolean plain(int menuSlot) { return mcb.mc.Convert.plain(player.containerMenu.getSlot(menuSlot).getItem()); }
    @Override public boolean plainInventory(int i) { return mcb.mc.Convert.plain(player.getInventory().getItem(i)); }
    @Override public int[] carts(int x0, int y0, int z0, int x1, int y1, int z1) { return mcb.mc.Convert.carts(env.level, x0, y0, z0, x1, y1, z1); }
    @Override public String menuName() { return player.containerMenu.getClass().getSimpleName(); }
    /** The block face under the crosshair as of the last tick's pick (null if none within reach). */
    @Override public mcb.game.Hit lastHit() { return hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK ? mcb.mc.Convert.hit(b) : null; }
    @Override public boolean isBreaking() { return isDestroying; }
    @Override public long breakHolds() { return breakHolds; }

    static mcb.game.Stack stack(ItemStack s) { return mcb.mc.Convert.stack(s); }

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

    /** Number key 1-9. */
    @Override public void selectSlot(int slot) { wantSlot = slot; }
    /** One press of the use button (right click) during the next tick. */
    @Override public void clickUse() { useClick = true; }
    /** One press of the attack button (left click) during the next tick. */
    @Override public void clickAttack() { attackClick = true; }
    @Override public void holdAttack(boolean held) { attackHeld = held; }
    @Override public void holdUse(boolean held) { useHeld = held; }

    /** 'E': open the own-inventory screen. While any screen is open, movement keys and world clicks are ignored. */
    @Override public void openInventory() { wantOpenInventory = true; }
    /** Esc. */
    @Override public void closeScreen() { wantCloseScreen = true; }
    /** A mouse click on a slot of the open screen (processed one per tick). */
    @Override public void clickSlot(int slot, int button, mcb.game.SlotClick type) { screenClicks.add(new int[] {slot, button, ContainerInput.valueOf(type.name()).ordinal()}); }
    @Override public int queuedSlotClicks() { return screenClicks.size(); }

    /** (the survival runner's respawn) As a real client after a respawn, which has a new player and no screen: nothing held or clicked, an open screen
     *  closed. A death during the box clear left keys and the attack button down; a chest open at the death stayed open. */
    public void resetInput() {
        releaseKeys();
        useHeld = attackHeld = useClick = attackClick = keepUseClick = itemUse = false;
        wantSlot = pendingAttack = -1;
        forcedHit = null;
        screenClicks.clear();
        wantCloseScreen = wantOpenInventory = false;
        if (screenOpen()) {
            boolean wasContainer = openContainerId >= 0;
            net.handleContainerClose(new ServerboundContainerClosePacket(wasContainer ? openContainerId : player.inventoryMenu.containerId));
            openContainerId = -1;
            inventoryScreen = false;
            if (tap != null) tap.screen(false, wasContainer);
        }
    }

    // ------------------------------------------------------------------ the tick
    /**
     * A fingerprint of everything the bot did, tick by tick: the view, the keys, the clicks, the slot and screen
     * actions it asked for, and where the player then was. Two runs with the same trace played the same course.
     * Observation only; it changes nothing.
     */
    public long trace = 0xcbf29ce484222325L;
    private void traceIn(long v) { trace = (trace ^ v) * 0x100000001b3L; }

    /** (multibot) The team this bot ticks with, and the thread its planner runs on; null: alone. */
    public Team team;
    Thread thread;

    /** (checks) Run at the end of each tick; null: nothing. */
    public Runnable afterTick;
    /** (checks) Run in each tick once the clicks are done, before the player and the server tick (in which the bot can die); null: nothing. */
    public Runnable afterInput;

    // ---- (timer, MCB_TIMER) a timer client: several sent ticks per server tick, see TimerPlan ----
    /** The timer, or null (MCB_TIMER unset: the old code path, unchanged). */
    public final TimerPlan timer = TimerPlan.parse(mcb.bot.Sw.env("MCB_TIMER"));
    /** When the timer module is switched on (owner 12-10: on trips only, off while placing, breaking or fighting); set by
     *  the runner from the bot's activity; null: always on. Off during a fight in any case (the bot tracks its crosshair). */
    public java.util.function.BooleanSupplier timerGate;
    /** (bundle 12-11) MCB_TIMER given in the environment (not only the Sw default): an env with no gate (client env,
     *  depot) runs the timer only then. With the default alone the timer acts where an env sets a gate (survival). */
    static final boolean TIMER_SET = mcb.bot.Sw.given("MCB_TIMER");
    private boolean serverThisTick = true, timerOnNow, keepUseClick;
    /** Virtual wall clock (ms) at the start of this client tick: the pacing below reads it as the client mod reads its clock. */
    private double nowMs;
    /** (timer) The wall clock (ms) at the start of this client tick, for a tap that measures as a server would; 0 without a timer. */
    public double tickStartMs() { return nowMs; }
    private double breakStartMs, breakNeedMs, lastBreakEndMs = -1e18, lastUseMs = -1e18;
    /** (timer) Ticks the timer was on, continues held back to keep breaks at real-time length / the 320 ms gap, use
     *  clicks held back to the vanilla real-time pace (4 ticks = 200 ms). */
    public long timerOnTicks, breakHolds, useHolds;
    /** (timer) off->on edges of the timer: what the client mod counts as timerToggles (one toggle() each way). */
    public long timerToggles;
    /** (timer) A server tick ran at the end of the last client tick (always true without a timer). */
    public boolean serverTickRan() { return serverThisTick; }
    /** Click pacing in wall time (Driver.holdBreak, owner 12-10 for placements): while the timer is on. */
    private boolean pacing() { return timer != null && timerOnNow; }

    private void timerStart() {
        // a team's bots share one server tick, so the timer cannot act there; with only the Sw default and no gate it stays off anyway
        if (team != null && (TIMER_SET || timerGate != null)) throw new IllegalStateException("MCB_TIMER: not with a team (multibot)");
        boolean was = timerOnNow;
        timerOnNow = !wantCrosshair && (timerGate == null ? TIMER_SET : timerGate.getAsBoolean());   // (bundle 12-11) no gate: on only if MCB_TIMER is set in the environment, not from the default (the client env has no gate; the always-on timer there held every break)
        if (timerOnNow && !was) timerToggles++;
        nowMs = timer.nowMs();
        boolean moving = !screenOpen() && (kForward || kBack || kLeft || kRight);
        serverThisTick = timer.clientTick(timerOnNow, moving, player.onGround(), player.isAlive());
        if (timerOnNow) timerOnTicks++;
    }

    /** Minecraft.startUseItem may run now: at most one use click per 200 ms of wall time while pacing. */
    private boolean usePaced() {
        if (!pacing() || nowMs - lastUseMs >= 200.0) return true;
        useHolds++;
        return false;
    }

    /** As mcbc.Driver.holdBreak (Minecraft.continueAttack HEAD): true = skip this tick's continue. A break does not
     *  finish sooner in wall time than at 20 ticks a second (+30 ms), and no new break begins within 320 ms of the last. */
    private boolean holdBreak(boolean down) {
        if (!pacing() || !down) return false;
        if (isDestroying) {
            float next = destroyProgress + env.level.getBlockState(destroyPos).getDestroyProgress(player, env.level, destroyPos);
            if (next >= 1.0f && nowMs - breakStartMs < breakNeedMs + 30) { breakHolds++; return true; }
            return false;
        }
        if (nowMs - lastBreakEndMs < 320) { breakHolds++; return true; }
        return false;
    }

    @Override public void tick() {
        if (timer != null) holdForUse();
        tickOne();
    }

    private void tickOne() {
        clientTicks++;
        tick0();
        if (tap != null) tap.tickEnd();
        if (afterTick != null) afterTick.run();
    }

    /** (timer) As the client mod (clientsurv-f3 6dd11af): a use click due sooner than 200 ms of wall time after the last
     *  one, while the timer is on, holds the whole bot. This turn's frame waits; the player gets sent ticks with no movement
     *  keys and no clicks, looking where the frame looks (sneak and held buttons stay as they are), until the gap has
     *  passed. Then the frame is applied with its click. The bot gets no turns meanwhile (as on a late tick). */
    private void holdForUse() {
        if (!useClick || !pacing() || nowMs - lastUseMs >= 200.0) return;
        boolean f = kForward, b = kBack, l = kLeft, r = kRight, j = kJump, sp = kSprint, ac = attackClick;
        kForward = kBack = kLeft = kRight = kJump = kSprint = false;
        useClick = attackClick = false;
        BlockHitResult fh = forcedHit;   // it belongs to the click held back, not to the first held tick
        forcedHit = null;
        for (int n = 0; n < 100 && pacing() && nowMs - lastUseMs < 200.0; n++) { useHolds++; tickOne(); }
        kForward = f; kBack = b; kLeft = l; kRight = r; kJump = j; kSprint = sp;
        useClick = true; attackClick = ac; forcedHit = fh;
    }

    private void tick0() {
        ticks++;
        traceIn(Float.floatToIntBits(yaw)); traceIn(Float.floatToIntBits(pitch));
        traceIn((kForward ? 1 : 0) | (kBack ? 2 : 0) | (kLeft ? 4 : 0) | (kRight ? 8 : 0) | (kJump ? 16 : 0) | (kSneak ? 32 : 0) | (kSprint ? 64 : 0)
            | (useHeld ? 128 : 0) | (attackHeld ? 256 : 0) | (useClick ? 512 : 0) | (attackClick ? 1024 : 0) | (wantCloseScreen ? 2048 : 0) | (wantOpenInventory ? 4096 : 0));
        traceIn(wantSlot); traceIn(screenClicks.size());
        if (timer != null) timerStart();
        acceptTeleports();
        // view direction: the mouse turns the player continuously; by tick time the new angles are in effect
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.setYHeadRot(yaw);

        // --- Minecraft.tick ---
        if (rightClickDelay > 0) rightClickDelay--;
        // MultiPlayerGameMode.tick -> ensureHasSentCarriedItem
        if (wantSlot >= 0 && wantSlot != player.getInventory().getSelectedSlot() && !screenOpen()) {
            net.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(wantSlot));
            if (tap != null) tap.slot(wantSlot);
        }
        wantSlot = -1;
        if (!screenOpen()) {
            hit = player.pick(player.blockInteractionRange(), 1.0f, false);
            crosshairEntity0 = pendingAttack >= 0 || wantCrosshair ? pickEntity() : null;
            hitForced = forcedHit != null;
            if (forcedHit != null) { hit = forcedHit; forcedHit = null; }
            handleKeybinds();
            if (missTime > 0) missTime--;
        } else {
            hit = null;
            crosshairEntity0 = null;
            missTime = 10000;
            handleScreen();
        }
        useClick = false;
        attackClick = false;
        if (keepUseClick) { keepUseClick = false; useClick = true; }   // (timer) a use click held back by the pacing stays queued
        if (afterInput != null) afterInput.run();

        // --- LocalPlayer tick: movement from key states (no keys reach the player while a screen is open) ---
        player.pendingKeys = screenOpen() ? Input.EMPTY : new Input(kForward, kBack, kLeft, kRight, kJump, kSneak, kSprint);
        if (serverThisTick) player.doTick(); else player.clientMoveStep();   // (timer) a sent tick without a server tick
        // On a real connection the client now reports its new position and the server's move handler updates
        // which chunks are kept loaded around the player; do that part here.
        if (!env.pinned()) env.level.getChunkSource().move(player);

        // --- the server's tick --- (multibot: once per round of the team, see Team)
        if (serverThisTick) { if (team != null) team.endTurn(this); else env.tick(player); }
        acceptTeleports();
        traceIn(Double.doubleToLongBits(player.getX())); traceIn(Double.doubleToLongBits(player.getY())); traceIn(Double.doubleToLongBits(player.getZ()));
    }

    private void handleKeybinds() {
        if (wantOpenInventory) {
            wantOpenInventory = false;
            inventoryScreen = true;
            if (tap != null) tap.screen(true, false);
            return;
        }
        wantCloseScreen = false;
        screenClicks.clear();   // no screen is open: clicks queued after the server shut it must not run in the next one
        boolean attackedInstantly = false;
        if (pendingAttack >= 0) {
            net.minecraft.world.entity.Entity e = env.level.getEntity(pendingAttack);
            pendingAttack = -1;
            // (MCB_FIGHT) the vanilla client attacks what its crosshair is on: only when this tick's pick hits that entity
            if (e != null && e != crosshairEntity0) attackMisses++;
            if (e != null && e.isAlive() && e == crosshairEntity0 && !isDestroying) {
                env.noteAction();
                net.handleAttack(new ServerboundAttackPacket(e.getId()));
                ClientProtocol.attackSwing(net);
                if (tap != null) tap.swing(true);
                attacks++;
                attackClick = false;
            }
        }
        if (attackClick) attackedInstantly = startAttack();
        if (useClick) { if (timer == null || usePaced()) startUseItem(); else keepUseClick = true; }
        if (useHeld && rightClickDelay == 0 && !player.isUsingItem() && (timer == null || usePaced())) startUseItem();
        if (itemUse && !useHeld && player.isUsingItem()) net.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        if (timer == null || !holdBreak(!attackedInstantly && attackHeld)) continueAttack(!attackedInstantly && attackHeld);
    }

    private void handleScreen() {
        env.noteAction();
        wantOpenInventory = false;
        if (wantCloseScreen) {
            wantCloseScreen = false;
            screenClicks.clear();
            boolean wasContainer = openContainerId >= 0;
            if (openContainerId >= 0) net.handleContainerClose(new ServerboundContainerClosePacket(openContainerId));
            else net.handleContainerClose(new ServerboundContainerClosePacket(player.inventoryMenu.containerId));
            openContainerId = -1;
            inventoryScreen = false;
            if (tap != null) tap.screen(false, wasContainer);
            return;
        }
        int[] c = screenClicks.poll();
        if (c != null) {
            AbstractContainerMenu menu = player.containerMenu;
            if (tap != null) tap.slotClick(c[0], c[1], c[2]);
            net.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(), (short) c[0], (byte) c[1],
                ContainerInput.values()[c[2]], Int2ObjectMaps.emptyMap(), HashedStack.EMPTY));
        }
    }

    // ---- Minecraft.startUseItem (main hand; the bot keeps its off hand empty) ----
    private void startUseItem() {
        if (isDestroying) return;
        rightClickDelay = 4;
        if (timer != null) lastUseMs = nowMs;
        // (idea-fluids) a bucket: vanilla's client goes on to the item branch when the click on the block did nothing
        // (Minecraft.startUseItem: useItemOn PASS -> useItem), and the server pours or fills along the player's own look
        boolean bucket = player.getMainHandItem().getItem() instanceof net.minecraft.world.item.BucketItem;
        if (hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) {
            env.noteAction();
            if (tap != null) tap.beforeClick(TraceTap.USE, b.getBlockPos(), b.getDirection(), b.getLocation().x, b.getLocation().y, b.getLocation().z, hitForced);
            var held = player.getMainHandItem(); var heldItem = held.getItem(); int heldCount = held.getCount();
            var menuBefore = player.containerMenu; var blockBefore = env.level.getBlockState(b.getBlockPos());
            net.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, b, ++sequence));
            if (tap != null) tap.afterClick();
            if (env.level.getBlockState(b.getBlockPos()).getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock) {
                String aw = "?";
                try { var f = net.getClass().getDeclaredField("awaitingPositionFromClient"); f.setAccessible(true); aw = String.valueOf(f.get(net)); } catch (ReflectiveOperationException e) { aw = "err " + e; }
                lastUseDebug = "use on box " + b.getBlockPos() + " face=" + b.getDirection() + " loc=" + b.getLocation() + " -> menu=" + player.containerMenu.getClass().getSimpleName() + " awaiting=" + aw + " inRange=" + player.isWithinBlockInteractionRange(b.getBlockPos(), 1.0) + " main=" + player.getMainHandItem() + " off=" + player.getOffhandItem() + " sec=" + player.isSecondaryUseActive();
            }
            // (survival3) Minecraft.startUseItem: when the block use does not consume the click (InteractionResult PASS:
            // nothing placed, no screen opened, nothing started), the vanilla client goes on to useItem for the same hand.
            // Without this an eat or a bottle throw with a block in the eye ray did nothing.
            boolean passed = (itemUse || bucket) && !held.isEmpty() && player.getMainHandItem().getItem() == heldItem && player.getMainHandItem().getCount() == heldCount
                && player.containerMenu == menuBefore && !player.isUsingItem() && !(heldItem instanceof net.minecraft.world.item.BlockItem)
                && env.level.getBlockState(b.getBlockPos()) == blockBefore;   // (seen: a door that swung took the click; the bucket in hand was emptied behind it, and the bot drowned in that)
            if (passed) {
                net.handleUseItem(new net.minecraft.network.protocol.game.ServerboundUseItemPacket(InteractionHand.MAIN_HAND, ++sequence, yaw, pitch));
            } else {
                ClientProtocol.useSwing(net);
                if (tap != null) tap.swing(false);
            }
        } else if ((itemUse || bucket) && !player.getMainHandItem().isEmpty()) {
            env.noteAction();
            net.handleUseItem(new net.minecraft.network.protocol.game.ServerboundUseItemPacket(InteractionHand.MAIN_HAND, ++sequence, yaw, pitch));
        }
    }

    // ---- Minecraft.startAttack, block case ----
    private boolean startAttack() {
        if (missTime > 0) return false;
        boolean instant = false;
        if (hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK && !env.level.getBlockState(b.getBlockPos()).isAir()) {
            startDestroyBlock(b.getBlockPos(), b.getDirection());
            if (env.level.getBlockState(b.getBlockPos()).isAir()) instant = true;
        } else {
            missTime = 10;
        }
        ClientProtocol.attackSwing(net);
        if (tap != null) tap.swing(true);
        return instant;
    }

    // ---- Minecraft.continueAttack ----
    private void continueAttack(boolean down) {
        if (!down) missTime = 0;
        if (missTime > 0 || player.isUsingItem()) return;
        if (down && hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) {
            if (!env.level.getBlockState(b.getBlockPos()).isAir()) {
                if (continueDestroyBlock(b.getBlockPos(), b.getDirection())) { ClientProtocol.attackSwing(net); if (tap != null) tap.swing(true); }
            }
            return;
        }
        stopDestroyBlock();
    }

    /** (logistics) MCB_SHULKER in a world with block drops off (the depot): a shulker box the bot breaks drops as it would
     *  on a real server (drops on for that one break). True if drops were turned on (the caller turns them off again). */
    static final boolean BOX_DROPS = mcb.bot.Sw.env("MCB_SHULKER") != null && !"0".equals(mcb.bot.Sw.env("MCB_SHULKER"));
    private boolean boxDrops(BlockPos pos) {
        if (!BOX_DROPS || !(env.level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock)) return false;
        if (env.blockDrops()) return false;
        env.setBlockDrops(true);
        return true;
    }

    // ---- MultiPlayerGameMode (survival branch) ----
    private boolean sameDestroyTarget(BlockPos pos) {
        return pos.equals(destroyPos) && ItemStack.isSameItemSameComponents(player.getMainHandItem(), destroyingItem);
    }

    private boolean startDestroyBlock(BlockPos pos, Direction face) {
        env.noteAction();
        if (player.blockActionRestricted(env.level, pos, player.gameMode.getGameModeForPlayer())) return false;
        if (!isDestroying || !sameDestroyTarget(pos)) {
            if (isDestroying) { net.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, destroyPos, face)); if (tap != null) tap.breakAbort(destroyPos); }
            BlockState state = env.level.getBlockState(pos);
            boolean instant = !state.isAir() && state.getDestroyProgress(player, env.level, pos) >= 1.0f;
            if (timer != null) {   // (timer) Driver.breakStarted / destroyed
                float dmg = state.isAir() ? 0 : state.getDestroyProgress(player, env.level, pos);
                if (instant) lastBreakEndMs = nowMs;
                else { breakStartMs = nowMs; breakNeedMs = dmg <= 0 ? 1e15 : Math.ceil(1.0 / dmg) * 50; }
            }
            if (!instant) {
                isDestroying = true;
                destroyPos = pos.immutable();
                destroyingItem = player.getMainHandItem().copy();
                destroyProgress = 0.0f;
                if (ClientProtocol.REPORTS_BREAK_FACE) destroyFace = face;
            }
            // the server destroys the block itself when it computes the same instant-break condition
            if (tap != null) tap.beforeClick(TraceTap.BREAK_START, pos, face, 0, 0, 0, hitForced);
            boolean bd = instant && boxDrops(pos);
            if (bd) try { net.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, face, ++sequence)); } finally { env.setBlockDrops(false); }
            else net.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, face, ++sequence));
            if (tap != null) tap.afterClick();
        }
        return true;
    }

    private void stopDestroyBlock() {
        if (isDestroying) {
            net.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, destroyPos, Direction.DOWN));
            if (tap != null) tap.breakAbort(destroyPos);
            isDestroying = false;
            destroyProgress = 0.0f;
        }
    }

    private boolean continueDestroyBlock(BlockPos pos, Direction face) {
        if (destroyDelay > 0) {
            destroyDelay--;
            return true;
        }
        if (sameDestroyTarget(pos)) {
            BlockState state = env.level.getBlockState(pos);
            if (state.isAir()) {
                isDestroying = false;
                return false;
            }
            destroyProgress += state.getDestroyProgress(player, env.level, pos);
            if (destroyProgress >= 1.0f) {
                env.noteAction();
                isDestroying = false;
                if (tap != null) tap.beforeClick(TraceTap.BREAK_DONE, pos, face, 0, 0, 0, hitForced);
                boolean bd = boxDrops(pos);
                net.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, face, ++sequence));
                if (bd) env.setBlockDrops(false);
                if (tap != null) tap.afterClick();
                if (ClientProtocol.REPORTS_BREAK_FACE) destroyFace = null;
                destroyProgress = 0.0f;
                destroyDelay = 5;
                if (timer != null) lastBreakEndMs = nowMs;
            } else if (ClientProtocol.REPORTS_BREAK_FACE) {
                if (destroyFace != face) {
                    destroyFace = face;
                    ClientProtocol.breakFaceChanged(net, pos, face);
                }
            }
            return true;
        }
        return startDestroyBlock(pos, face);
    }
}
