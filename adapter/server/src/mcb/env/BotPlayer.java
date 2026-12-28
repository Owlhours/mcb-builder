package mcb.env;

import com.mojang.authlib.GameProfile;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The bot's body: an ordinary server-side player entity whose movement is simulated by the unmodified vanilla
 * physics ({@code LivingEntity.aiStep/travel/move}), driven by key states exactly the way the vanilla client's
 * {@code LocalPlayer} + {@code KeyboardInput} drive it. The overrides below transcribe the client logic (26.2; 26.3 is the same here)
 * (LocalPlayer.aiStep prefix, applyInput, modifyInput, sprint/crouch state machine); nothing here adds an
 * ability the client does not have.
 */
public final class BotPlayer extends ServerPlayer {
    /** Keys held during the tick being simulated (set by {@link BotClient} before each tick). */
    Input pendingKeys = Input.EMPTY;
    /** KeyboardInput state: keys as of the last input.tick(), and the normalised move vector. */
    private Input keyPresses = Input.EMPTY;
    private Vec2 moveVector = Vec2.ZERO;
    private Input lastSentInput = Input.EMPTY;
    private boolean crouching;
    private int sprintTriggerTime;
    private static final int SPRINT_WINDOW = 7; // client option default

    public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, int viewDistance) {
        super(server, level, profile, clientInfo(viewDistance));
    }

    /** (survmid, MCB_LOGOFF) the same player logs in again after a log-off (the server read its saved data back). */
    void rejoinPrep() { unsetRemoved(); }

    /** Default client settings, except for the render distance. */
    private static ClientInformation clientInfo(int viewDistance) {
        ClientInformation d = ClientInformation.createDefault();
        return new ClientInformation(d.language(), viewDistance, d.chatVisibility(), d.chatColors(), d.modelCustomisation(), d.mainHand(), d.textFilteringEnabled(), d.allowsListing(), d.particleStatus());
    }

    private static float impulse(boolean pos, boolean neg) { return pos == neg ? 0.0f : (pos ? 1.0f : -1.0f); }

    private boolean hasForwardImpulse() { return moveVector.y > 1.0E-5f; }

    /** LocalPlayer.isMovingSlowly */
    public boolean isMovingSlowlyClient() { return crouching || isVisuallyCrawling(); }

    private boolean isSprintingPossible() {
        // LocalPlayer.isSprintingPossible(flying=false), not a passenger
        return !isMobilityRestricted() && hasEnoughFoodToDoExhaustiveManoeuvres() && !isInShallowWater();
    }

    private boolean canStartSprinting() {
        return !isSprinting() && hasForwardImpulse() && isSprintingPossible() && !isUsingItem()
            && (!isFallFlying() || isUnderWater()) && (!isMovingSlowlyClient() || isUnderWater());
    }

    private boolean shouldStopRunSprinting() {
        return !isSprintingPossible() || !hasForwardImpulse() || (horizontalCollision && !minorHorizontalCollision);
    }

    /** MCB_HARNESS_GRAZE=1: sliding along a wall at a small angle does not end a sprint, as in the client. */
    private static final boolean GRAZE = "1".equals(System.getenv("MCB_HARNESS_GRAZE"));

    /** LocalPlayer.isHorizontalCollisionMinor: the movement is within 8 degrees of where the keys point. */
    @Override
    protected boolean isHorizontalCollisionMinor(Vec3 movement) {
        if (!GRAZE) return super.isHorizontalCollisionMinor(movement);
        float yaw = getYRot() * ((float) Math.PI / 180.0f);
        double sin = Mth.sin(yaw), cos = Mth.cos(yaw);
        double kx = xxa * cos - zza * sin, kz = zza * cos + xxa * sin;
        double keys = Mth.square(kx) + Mth.square(kz), moved = Mth.square(movement.x) + Mth.square(movement.z);
        if (keys < 1.0E-5f || moved < 1.0E-5f) return false;
        return Math.acos((kx * movement.x + kz * movement.z) / Math.sqrt(keys * moved)) < 0.13962634f;
    }

    /** (javaspeed, agy) MCBX_FASTPHYS=1: exact allocation-free chunk-section collision checks in BotPlayer,
     *  boolean column cache across the 4 moveTowardsClosestSpace corners (preserving call order when suffocating),
     *  single-scan STANDING/CROUCHING pose fit check when not holding shift, and fast checkSupportingBlock.
     *  MCBX_FASTPHYS_CHECK=1 cross-checks every fast-path result against vanilla and throws on any mismatch. */
    static final boolean FAST_PHYS = System.getenv("MCBX_FASTPHYS") != null;
    static final boolean FAST_PHYS_CHECK = System.getenv("MCBX_FASTPHYS_CHECK") != null;
    private static final Direction[] HORIZ = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
    private static final VarHandle ON_GROUND_NO_BLOCKS = FAST_PHYS ? findOnGroundNoBlocks() : null;
    private static VarHandle findOnGroundNoBlocks() {
        try { return MethodHandles.privateLookupIn(Entity.class, MethodHandles.lookup()).findVarHandle(Entity.class, "onGroundNoBlocks", boolean.class); }
        catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }
    private final BlockPos.MutableBlockPos fastPos = new BlockPos.MutableBlockPos();
    private boolean chunkCacheActive;
    private Level cachedChunkLevel;
    private int cachedCx = Integer.MIN_VALUE, cachedCz = Integer.MIN_VALUE;
    private ChunkAccess cachedChunk;

    /** MCB_HARNESS_SWIM=1: the client's own water rules: sneak sinks (goDownInWater), and a swimming sprint ends by the swim rule. */
    private static final boolean CLIENT_SWIM = "1".equals(System.getenv("MCB_HARNESS_SWIM"));

    /** LocalPlayer.shouldStopSwimSprinting: neither a wall nor shallow water ends it. */
    private boolean shouldStopSwimSprinting() {
        return isMobilityRestricted() || !hasEnoughFoodToDoExhaustiveManoeuvres() || !isInWater()
            || (!hasForwardImpulse() && !onGround() && !keyPresses.shift());
    }

    @Override
    public void aiStep() {
        if (FAST_PHYS) {
            chunkCacheActive = true;
            cachedChunkLevel = null;
            cachedChunk = null;
            cachedCx = Integer.MIN_VALUE;
        }
        try {
            aiStepBody();
        } finally {
            chunkCacheActive = false;
            cachedChunkLevel = null;
            cachedChunk = null;
        }
    }

    private void aiStepBody() {
        // ---- LocalPlayer.aiStep, up to super.aiStep() ----
        if (sprintTriggerTime > 0) sprintTriggerTime--;
        boolean wasShift = keyPresses.shift();
        boolean hadForward = hasForwardImpulse();
        if (FAST_PHYS && !getAbilities().flying && !isSwimming() && !isPassenger() && !isShiftKeyDown() && !isSleeping()) {
            EntityDimensions cd = getDimensions(Pose.CROUCHING), sd = getDimensions(Pose.STANDING);
            if (cd.width() == sd.width() && cd.height() <= sd.height()) {
                // CROUCHING box is a strict vertical subset of STANDING box (same width, same world-border XZ test).
                crouching = !canPlayerFitWithinBlocksAndEntitiesWhen(Pose.STANDING)
                    && canPlayerFitWithinBlocksAndEntitiesWhen(Pose.CROUCHING);
            } else {
                crouching = canPlayerFitWithinBlocksAndEntitiesWhen(Pose.CROUCHING)
                    && !canPlayerFitWithinBlocksAndEntitiesWhen(Pose.STANDING);
            }
        } else {
            crouching = !getAbilities().flying && !isSwimming() && !isPassenger()
                && canPlayerFitWithinBlocksAndEntitiesWhen(Pose.CROUCHING)
                && (isShiftKeyDown() || (!isSleeping() && !canPlayerFitWithinBlocksAndEntitiesWhen(Pose.STANDING)));
        }
        // KeyboardInput.tick()
        keyPresses = pendingKeys;
        moveVector = new Vec2(impulse(keyPresses.left(), keyPresses.right()), impulse(keyPresses.forward(), keyPresses.backward())).normalized();
        // the client reports its key state to the server (ServerboundPlayerInputPacket); the handler sets the
        // shift flag that both sides read through isShiftKeyDown()
        if (!lastSentInput.equals(keyPresses)) {
            connection.handlePlayerInput(new ServerboundPlayerInputPacket(keyPresses));
            lastSentInput = keyPresses;
        }
        if (!noPhysics) {   // (26.3 adds "&& !isPassenger()"; this body never rides anything, so it is the same)
            double w = getBbWidth() * 0.35;
            if (FAST_PHYS) {
                double px = getX(), pz = getZ();
                double xLo = px - w, xHi = px + w, zLo = pz - w, zHi = pz + w;
                int bxLo = Mth.floor(xLo), bxHi = Mth.floor(xHi);
                int bzLo = Mth.floor(zLo), bzHi = Mth.floor(zHi);
                int by = Mth.floor(getY());
                int seenMask = 0, valMask = 0;
                // Preserve exact vanilla order of all 4 corner checks (each suffocating corner may update deltaMovement).
                for (int c = 0; c < 4; c++) {
                    double cx = (c < 2) ? xLo : xHi;
                    double cz = (c == 0 || c == 3) ? zHi : zLo;
                    int bx = (c < 2) ? bxLo : bxHi;
                    int bz = (c == 0 || c == 3) ? bzHi : bzLo;
                    int bit = 1 << ((bx == bxHi ? 1 : 0) | (bz == bzHi ? 2 : 0));
                    boolean suf;
                    if ((seenMask & bit) != 0) {
                        suf = (valMask & bit) != 0;
                    } else {
                        suf = suffocatesAtFast(bx, by, bz);
                        seenMask |= bit;
                        if (suf) valMask |= bit;
                    }
                    if (suf) pushOutOfBlock(cx, cz, bx, by, bz);
                }
            } else {
                moveTowardsClosestSpace(getX() - w, getZ() + w);
                moveTowardsClosestSpace(getX() - w, getZ() - w);
                moveTowardsClosestSpace(getX() + w, getZ() - w);
                moveTowardsClosestSpace(getX() + w, getZ() + w);
            }
        }
        if (wasShift || isUsingItem() || keyPresses.backward()) sprintTriggerTime = 0;
        if (canStartSprinting()) {
            if (!hadForward) {
                if (sprintTriggerTime > 0) setSprinting(true); else sprintTriggerTime = SPRINT_WINDOW;
            }
            if (keyPresses.sprint()) setSprinting(true);
        }
        if (isSprinting() && (CLIENT_SWIM && isSwimming() ? shouldStopSwimSprinting() : shouldStopRunSprinting())) setSprinting(false);
        if (CLIENT_SWIM && isInWater() && keyPresses.shift() && isAffectedByFluids()) goDownInWater();
        double x0 = getX(), y0 = getY(), z0 = getZ();
        if (clientOnly) moveAiStep(); else super.aiStep();   // (timer) a sent tick without a server tick: movement only
        // HARNESS_FALLS (gaps experiment, MCB_HARNESS_FALLS=1): a player is client-authoritative, so Entity.move never
        // counts its falls on the server; a real server does it from the movement packets
        // (ServerGamePacketListenerImpl.handleMovePlayer -> doCheckFallDamage). Without this the harness never hurts the
        // bot, even with the fallDamage rule on (the client env).
        if (HARNESS_FALLS) doCheckFallDamage(getX() - x0, getY() - y0, getZ() - z0, onGround());
    }

    @Override
    protected void updatePlayerPose() {
        if (!FAST_PHYS || chunkCacheActive) { super.updatePlayerPose(); return; }
        chunkCacheActive = true;
        cachedChunkLevel = null;
        cachedChunk = null;
        cachedCx = Integer.MIN_VALUE;
        try {
            super.updatePlayerPose();
        } finally {
            chunkCacheActive = false;
            cachedChunkLevel = null;
            cachedChunk = null;
        }
    }

    @Override
    protected boolean canPlayerFitWithinBlocksAndEntitiesWhen(Pose pose) {
        if (!FAST_PHYS) return super.canPlayerFitWithinBlocksAndEntitiesWhen(pose);
        AABB box = getDimensions(pose).makeBoundingBox(position()).deflate(1.0E-7);
        Level lvl = level();
        boolean fast = !hasBlockCollisionFast(lvl, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, false)
            && lvl.noEntityCollision(this, box)
            && lvl.noBorderCollision(this, box);
        if (FAST_PHYS_CHECK) {
            boolean ref = super.canPlayerFitWithinBlocksAndEntitiesWhen(pose);
            if (fast != ref) throw new IllegalStateException("MCBX_FASTPHYS fit mismatch pose=" + pose + " fast=" + fast + " ref=" + ref + " pos=" + position());
        }
        return fast;
    }

    @Override
    protected void checkSupportingBlock(boolean onGround, Vec3 movement) {
        if (!FAST_PHYS || ON_GROUND_NO_BLOCKS == null) { super.checkSupportingBlock(onGround, movement); return; }
        if (onGround) {
            AABB bb = getBoundingBox();
            Level lvl = level();
            Optional<BlockPos> found = findSupportingBlockFast(lvl, bb.minX, bb.minY - 1.0E-6, bb.minZ, bb.maxX, bb.minY, bb.maxZ);
            boolean prevNoBlocks = (boolean) ON_GROUND_NO_BLOCKS.get(this);
            if (found.isPresent() || prevNoBlocks) {
                mainSupportingBlockPos = found;
            } else if (movement != null) {
                double dx = -movement.x, dz = -movement.z;
                found = findSupportingBlockFast(lvl, bb.minX + dx, bb.minY - 1.0E-6, bb.minZ + dz, bb.maxX + dx, bb.minY, bb.maxZ + dz);
                mainSupportingBlockPos = found;
            }
            ON_GROUND_NO_BLOCKS.set(this, found.isEmpty());
        } else {
            ON_GROUND_NO_BLOCKS.set(this, false);
            if (mainSupportingBlockPos.isPresent()) mainSupportingBlockPos = Optional.empty();
        }
    }

    private ChunkAccess chunkForCollision(Level lvl, int cx, int cz) {
        if (chunkCacheActive && cachedChunkLevel == lvl && cachedCx == cx && cachedCz == cz) return cachedChunk;
        ChunkAccess c = lvl.getChunk(cx, cz, ChunkStatus.FULL, false);
        if (chunkCacheActive) {
            cachedChunkLevel = lvl;
            cachedCx = cx;
            cachedCz = cz;
            cachedChunk = c;
        }
        return c;
    }

    private void pushOutOfBlock(double x, double z, int bx, int by, int bz) {
        double fx = x - bx, fz = z - bz;
        Direction best = null;
        double bestD = Double.MAX_VALUE;
        for (Direction d : HORIZ) {
            double a = d.getAxis().choose(fx, 0.0, fz);
            double dist = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0 - a : a;
            if (dist < bestD && !suffocatesAtFast(bx + d.getStepX(), by + d.getStepY(), bz + d.getStepZ())) { bestD = dist; best = d; }
        }
        if (best != null) {
            Vec3 v = getDeltaMovement();
            if (best.getAxis() == Direction.Axis.X) setDeltaMovement(0.1 * best.getStepX(), v.y, v.z);
            else setDeltaMovement(v.x, v.y, 0.1 * best.getStepZ());
        }
    }

    private boolean suffocatesAtFast(int bx, int by, int bz) {
        AABB bb = getBoundingBox();
        double minX = bx + 1.0E-7, minY = bb.minY + 1.0E-7, minZ = bz + 1.0E-7;
        double maxX = (bx + 1.0) - 1.0E-7, maxY = bb.maxY - 1.0E-7, maxZ = (bz + 1.0) - 1.0E-7;
        boolean fast = hasBlockCollisionFast(level(), minX, minY, minZ, maxX, maxY, maxZ, true);
        if (FAST_PHYS_CHECK) {
            boolean ref = suffocatesAt(new BlockPos(bx, by, bz));
            if (fast != ref) throw new IllegalStateException("MCBX_FASTPHYS suf mismatch pos=" + bx + "," + by + "," + bz + " fast=" + fast + " ref=" + ref);
        }
        return fast;
    }

    private boolean hasBlockCollisionFast(Level lvl, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, boolean onlySuffocating) {
        int x0 = Mth.floor(minX - 1.0E-7) - 1, x1 = Mth.floor(maxX + 1.0E-7) + 1;
        int y0 = Mth.floor(minY - 1.0E-7) - 1, y1 = Mth.floor(maxY + 1.0E-7) + 1;
        int z0 = Mth.floor(minZ - 1.0E-7) - 1, z1 = Mth.floor(maxZ + 1.0E-7) + 1;
        if (x1 < x0 + 2 || y1 < y0 + 2 || z1 < z0 + 2) {
            AABB box = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
            return onlySuffocating ? lvl.collidesWithSuffocatingBlock(this, box) : !lvl.noBlockCollision(this, box);
        }
        int ys = Math.max(y0, lvl.getMinY()), ye = Math.min(y1, lvl.getMaxY());
        if (ys > ye) return false;
        int cx0 = x0 >> 4, cx1 = x1 >> 4, cz0 = z0 >> 4, cz1 = z1 >> 4;
        int sy0 = ys >> 4, sy1 = ye >> 4;
        BlockPos.MutableBlockPos mp = this.fastPos;
        CollisionContext ctx = null;
        VoxelShape entityShape = null;
        for (int cx = cx0; cx <= cx1; cx++) {
            int bxStart = Math.max(x0, cx << 4), bxEnd = Math.min(x1, (cx << 4) + 15);
            for (int cz = cz0; cz <= cz1; cz++) {
                ChunkAccess chunk = chunkForCollision(lvl, cx, cz);
                if (chunk == null) continue;
                LevelChunkSection[] sections = chunk.getSections();
                int bzStart = Math.max(z0, cz << 4), bzEnd = Math.min(z1, (cz << 4) + 15);
                for (int sy = sy0; sy <= sy1; sy++) {
                    int si = chunk.getSectionIndexFromSectionY(sy);
                    if (si < 0 || si >= sections.length) continue;
                    LevelChunkSection sec = sections[si];
                    if (sec == null || sec.hasOnlyAir()) continue;
                    PalettedContainer<BlockState> states = sec.getStates();
                    int byStart = Math.max(ys, sy << 4), byEnd = Math.min(ye, (sy << 4) + 15);
                    for (int y = byStart; y <= byEnd; y++) {
                        int ey = (y == y0 || y == y1) ? 1 : 0;
                        int ly = y & 15;
                        for (int z = bzStart; z <= bzEnd; z++) {
                            int ez = ey + ((z == z0 || z == z1) ? 1 : 0);
                            int lz = z & 15;
                            for (int x = bxStart; x <= bxEnd; x++) {
                                int edges = ez + ((x == x0 || x == x1) ? 1 : 0);
                                if (edges == 3) continue;
                                BlockState st = states.get(x & 15, ly, lz);
                                if (st.isAir()) continue;
                                if (edges == 1 && !st.hasLargeCollisionShape()) continue;
                                if (edges == 2 && !st.is(Blocks.MOVING_PISTON)) continue;
                                mp.set(x, y, z);
                                if (onlySuffocating && !st.isSuffocating(chunk, mp)) continue;
                                if (ctx == null) ctx = CollisionContext.of(this);
                                VoxelShape shape = ctx.getCollisionShape(st, lvl, mp);
                                if (shape == Shapes.empty()) continue;
                                if (shape == Shapes.block()) {
                                    if (maxX > x && minX < x + 1.0 && maxY > y && minY < y + 1.0 && maxZ > z && minZ < z + 1.0) return true;
                                    continue;
                                }
                                if (shape.isEmpty()) continue;
                                if (entityShape == null) entityShape = Shapes.create(minX, minY, minZ, maxX, maxY, maxZ);
                                if (Shapes.joinIsNotEmpty(shape.move(x, y, z), entityShape, BooleanOp.AND)) return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private Optional<BlockPos> findSupportingBlockFast(Level lvl, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int x0 = Mth.floor(minX - 1.0E-7) - 1, x1 = Mth.floor(maxX + 1.0E-7) + 1;
        int y0 = Mth.floor(minY - 1.0E-7) - 1, y1 = Mth.floor(maxY + 1.0E-7) + 1;
        int z0 = Mth.floor(minZ - 1.0E-7) - 1, z1 = Mth.floor(maxZ + 1.0E-7) + 1;
        if (x1 < x0 + 2 || y1 < y0 + 2 || z1 < z0 + 2) {
            return lvl.findSupportingBlock(this, new AABB(minX, minY, minZ, maxX, maxY, maxZ));
        }
        int ys = Math.max(y0, lvl.getMinY()), ye = Math.min(y1, lvl.getMaxY());
        if (ys > ye) return Optional.empty();
        int cx0 = x0 >> 4, cx1 = x1 >> 4, cz0 = z0 >> 4, cz1 = z1 >> 4;
        int sy0 = ys >> 4, sy1 = ye >> 4;
        BlockPos.MutableBlockPos mp = this.fastPos;
        CollisionContext ctx = null;
        VoxelShape entityShape = null;
        Vec3 myPos = position();
        boolean hasBest = false;
        int bestX = 0, bestY = 0, bestZ = 0;
        double bestDist = Double.MAX_VALUE;
        for (int cx = cx0; cx <= cx1; cx++) {
            int bxStart = Math.max(x0, cx << 4), bxEnd = Math.min(x1, (cx << 4) + 15);
            for (int cz = cz0; cz <= cz1; cz++) {
                ChunkAccess chunk = chunkForCollision(lvl, cx, cz);
                if (chunk == null) continue;
                LevelChunkSection[] sections = chunk.getSections();
                int bzStart = Math.max(z0, cz << 4), bzEnd = Math.min(z1, (cz << 4) + 15);
                for (int sy = sy0; sy <= sy1; sy++) {
                    int si = chunk.getSectionIndexFromSectionY(sy);
                    if (si < 0 || si >= sections.length) continue;
                    LevelChunkSection sec = sections[si];
                    if (sec == null || sec.hasOnlyAir()) continue;
                    PalettedContainer<BlockState> states = sec.getStates();
                    int byStart = Math.max(ys, sy << 4), byEnd = Math.min(ye, (sy << 4) + 15);
                    for (int y = byStart; y <= byEnd; y++) {
                        int ey = (y == y0 || y == y1) ? 1 : 0;
                        int ly = y & 15;
                        for (int z = bzStart; z <= bzEnd; z++) {
                            int ez = ey + ((z == z0 || z == z1) ? 1 : 0);
                            int lz = z & 15;
                            for (int x = bxStart; x <= bxEnd; x++) {
                                int edges = ez + ((x == x0 || x == x1) ? 1 : 0);
                                if (edges == 3) continue;
                                BlockState st = states.get(x & 15, ly, lz);
                                if (st.isAir()) continue;
                                if (edges == 1 && !st.hasLargeCollisionShape()) continue;
                                if (edges == 2 && !st.is(Blocks.MOVING_PISTON)) continue;
                                mp.set(x, y, z);
                                if (ctx == null) ctx = CollisionContext.of(this);
                                VoxelShape shape = ctx.getCollisionShape(st, lvl, mp);
                                if (shape == Shapes.empty()) continue;
                                if (shape == Shapes.block()) {
                                    if (!(maxX > x && minX < x + 1.0 && maxY > y && minY < y + 1.0 && maxZ > z && minZ < z + 1.0)) continue;
                                } else {
                                    if (shape.isEmpty()) continue;
                                    if (entityShape == null) entityShape = Shapes.create(minX, minY, minZ, maxX, maxY, maxZ);
                                    if (!Shapes.joinIsNotEmpty(shape.move(x, y, z), entityShape, BooleanOp.AND)) continue;
                                }
                                double d = mp.distToCenterSqr(myPos);
                                if (d < bestDist || (d == bestDist && (!hasBest || (bestY != y ? bestY < y : bestZ != z ? bestZ < z : bestX < x)))) {
                                    bestDist = d;
                                    hasBest = true;
                                    bestX = x; bestY = y; bestZ = z;
                                }
                            }
                        }
                    }
                }
            }
        }
        Optional<BlockPos> cur = mainSupportingBlockPos;
        Optional<BlockPos> res;
        if (!hasBest) res = Optional.empty();
        else if (cur.isPresent() && cur.get().getX() == bestX && cur.get().getY() == bestY && cur.get().getZ() == bestZ) res = cur;
        else res = Optional.of(new BlockPos(bestX, bestY, bestZ));
        if (FAST_PHYS_CHECK) {
            Optional<BlockPos> ref = lvl.findSupportingBlock(this, new AABB(minX, minY, minZ, maxX, maxY, maxZ));
            if (!res.equals(ref)) throw new IllegalStateException("MCBX_FASTPHYS support mismatch fast=" + res + " ref=" + ref + " pos=" + myPos);
        }
        return res;
    }


    // ------------------------------------------------------------------ (timer, MCB_TIMER) sent ticks without a server tick
    /** True while {@link #clientMoveStep} runs. */
    boolean clientOnly;
    private static final VarHandle NO_JUMP_DELAY = findNoJumpDelay();
    private static VarHandle findNoJumpDelay() {
        try { return MethodHandles.privateLookupIn(net.minecraft.world.entity.LivingEntity.class, MethodHandles.lookup()).findVarHandle(net.minecraft.world.entity.LivingEntity.class, "noJumpDelay", int.class); }
        catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    /**
     * (timer) One client tick that is not followed by a server tick (a timer client sends several per server tick): what
     * the client's own player tick does to the player's movement, and nothing the server does once per its own tick.
     * The tick that a server tick follows keeps the full {@link #doTick()}.
     * Kept (client, movement): the under-water and fluid state and the fluid push (Entity.baseTick), the key input,
     * sprint/crouch state and corner push-out (the LocalPlayer prefix in aiStep), jump delay and jumping, travel, the
     * effects of blocks the player is inside (cobwebs, berry bushes ...), entity push, the pose; fall damage per sent
     * tick with MCB_HARNESS_FALLS (the server checks it per move packet).
     * Left to the server tick (once per server tick on a real server): food and regeneration, item use and its
     * completion, item and XP pickup, worn-item ticks, freezing, fire, attack strength, item cooldowns, invulnerability,
     * tickCount, stats.
     */
    void clientMoveStep() {
        if (NO_JUMP_DELAY == null) throw new IllegalStateException("MCB_TIMER: no access to LivingEntity.noJumpDelay");
        clientOnly = true;
        try {
            // Player.tick, start
            noPhysics = isSpectator();
            updateIsUnderwater();
            // Entity.baseTick: fluid state and push
            wasInPowderSnow = isInPowderSnow;
            isInPowderSnow = false;
            wasEyeInWater = isEyeInFluid(net.minecraft.tags.FluidTags.WATER);
            updateFluidInteraction();
            updateSwimming();
            if (isInLava()) fallDistance *= 0.5;
            // LivingEntity.tick -> aiStep (the LocalPlayer prefix in aiStepBody, then moveAiStep)
            if (!isRemoved()) aiStep();
            // Player.tick, end
            updatePlayerPose();
        } finally {
            clientOnly = false;
        }
    }

    /** (timer) The movement part of Player.aiStep + LivingEntity.aiStep (vanilla 26.2 order), for {@link #clientMoveStep}. */
    private void moveAiStep() {
        // Player.aiStep, before super.aiStep (regeneration and inventory ticks are the server's)
        if (jumpTriggerTime > 0) jumpTriggerTime--;
        if (getAbilities().flying && !isPassenger()) resetFallDistance();
        // LivingEntity.aiStep
        int njd = (int) NO_JUMP_DELAY.get(this);
        if (njd > 0) NO_JUMP_DELAY.set(this, --njd);
        if (isInterpolating()) getInterpolation().interpolate();
        else if (!canSimulateMovement()) setDeltaMovement(getDeltaMovement().scale(0.98));
        Vec3 mv = getDeltaMovement();
        double dx = mv.x, dy = mv.y, dz = mv.z;
        if (mv.horizontalDistanceSqr() < 9.0E-6) { dx = 0.0; dz = 0.0; }
        if (Math.abs(mv.y) < 0.003) dy = 0.0;
        setDeltaMovement(dx, dy, dz);
        applyInput();
        if (isImmobile()) { jumping = false; xxa = 0.0f; zza = 0.0f; }
        if (jumping && isAffectedByFluids()) {
            double fh = isInLava() ? getFluidHeight(net.minecraft.tags.FluidTags.LAVA) : getFluidHeight(net.minecraft.tags.FluidTags.WATER);
            boolean inWater = isInWater() && fh > 0.0;
            double th = getFluidJumpThreshold();
            if (!inWater || onGround() && !(fh > th)) {
                if (!isInLava() || onGround() && isInShallowFluid(net.minecraft.tags.FluidTags.LAVA)) {
                    if ((onGround() || inWater && fh <= th) && njd == 0) { jumpFromGround(); NO_JUMP_DELAY.set(this, 10); }
                } else jumpInLiquid(net.minecraft.tags.FluidTags.LAVA);
            } else jumpInLiquid(net.minecraft.tags.FluidTags.WATER);
        } else NO_JUMP_DELAY.set(this, 0);
        if (isFallFlying()) updateFallFlying();
        Vec3 input = new Vec3(xxa, yya, zza);
        if (hasEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING) || hasEffect(net.minecraft.world.effect.MobEffects.LEVITATION)) resetFallDistance();
        if (canSimulateMovement() && isEffectiveAi()) travel(input);   // (the bot never rides)
        applyEffectsFromBlocks();
        pushEntities();
        // Player.aiStep, after super.aiStep (pickup, swing animation and shoulder entities are the server's)
        yHeadRot = getYRot();
        setSpeed((float) getAttributeValue(Attributes.MOVEMENT_SPEED));
    }

    static final boolean HARNESS_FALLS = System.getenv("MCB_HARNESS_FALLS") != null;

    /** LocalPlayer.applyInput + modifyInput (replaces the server-side "xxa *= 0.98" of LivingEntity.applyInput). */
    @Override
    protected void applyInput() {
        Vec2 v = modifyInput(moveVector);
        this.xxa = v.x;
        this.zza = v.y;
        this.jumping = keyPresses.jump();
    }

    private Vec2 modifyInput(Vec2 in) {
        if (in.lengthSquared() == 0.0f) return in;
        Vec2 v = in.scale(0.98f);
        if (isMovingSlowlyClient()) v = v.scale((float) getAttributeValue(Attributes.SNEAKING_SPEED));
        float len = v.length();
        if (len <= 0.0f) return v;
        Vec2 dir = v.scale(1.0f / len);
        float ax = Math.abs(dir.x), ay = Math.abs(dir.y);
        float r = ay > ax ? ax / ay : ay / ax;
        float dist = (float) Math.sqrt(1.0f + r * r); // Mth.sqrt(float) == (float)Math.sqrt
        return dir.scale(Math.min(len * dist, 1.0f));
    }

    private void moveTowardsClosestSpace(double x, double z) {
        BlockPos pos = BlockPos.containing(x, getY(), z);
        if (!suffocatesAt(pos)) return;
        double fx = x - pos.getX(), fz = z - pos.getZ();
        Direction best = null;
        double bestD = Double.MAX_VALUE;
        for (Direction d : new Direction[] {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH}) {
            double a = d.getAxis().choose(fx, 0.0, fz);
            double dist = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0 - a : a;
            if (dist < bestD && !suffocatesAt(pos.relative(d))) { bestD = dist; best = d; }
        }
        if (best != null) {
            Vec3 v = getDeltaMovement();
            if (best.getAxis() == Direction.Axis.X) setDeltaMovement(0.1 * best.getStepX(), v.y, v.z);
            else setDeltaMovement(v.x, v.y, 0.1 * best.getStepZ());
        }
    }

    private boolean suffocatesAt(BlockPos pos) {
        AABB bb = getBoundingBox();
        AABB box = new AABB(pos.getX(), bb.minY, pos.getZ(), pos.getX() + 1.0, bb.maxY, pos.getZ() + 1.0).deflate(1.0E-7);
        return level().collidesWithSuffocatingBlock(this, box);
    }
}
