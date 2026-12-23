package mcbc.tactical;

import mcb.schem.Schem;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * The schematic drawn as translucent block models at their real positions, the way Litematica shows a placement. Written
 * for this addon (no Litematica code): the schematic is meshed in its own coordinates, one 16x16x16 section at a time on a
 * worker thread, with the game's own block models ({@link ModelBlockRenderer}, faces between schematic blocks culled
 * against the schematic). Each section is one GPU vertex buffer, uploaded once; a frame only draws them with the
 * placement's offset, so moving the placement costs nothing and a schematic of tens of thousands of blocks is a few
 * draw calls. The pass uses the vanilla translucent block pipeline after the level, so it works the same with Sodium.
 * While a build runs only the cells still wrong are drawn: sections whose count of finished cells changed are meshed
 * again (checked once a second). Blocks drawn by a block-entity renderer (chests, signs, beds) have no model: their
 * cells are handed out by {@link #modelless} for an outline. Render thread only, apart from the worker.
 */
final class SchematicGhost {
    private static final int S = 16;
    private static final int MAX_MODELLESS = 4096;

    private record Built(int generation, long key, MeshData mesh, ByteBufferBuilder memory, int doneCount) { }

    private static final class Section {
        GpuBuffer vertices;
        int indexCount;
        int doneCount = -1;
        boolean queued;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Tactical schematic mesher");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final ConcurrentLinkedQueue<Built> done = new ConcurrentLinkedQueue<>();
    private final Map<Long, Section> sections = new HashMap<>();
    private final List<BlockPos> modelless = new ArrayList<>();
    private volatile int generation;
    private Schem schem;
    private String key;
    private Biome biome;
    private long lastRemainingCheck;
    private int ox, oy, oz;
    private boolean remainingMode;

    /** Shows this schematic (null clears). The key identifies it, so the same one is not meshed again. */
    void show(Schem next, String nextKey) {
        if (next == null) {
            clear();
            return;
        }
        if (nextKey.equals(key) && !remainingMode) return;
        clear();
        schem = next;
        key = nextKey;
        Minecraft mc = Minecraft.getInstance();
        biome = mc.level == null || mc.player == null ? null : mc.level.getBiome(mc.player.blockPosition()).value();
        modelless.clear();
        for (int y = 0; y < schem.sy; y++) for (int z = 0; z < schem.sz; z++) for (int x = 0; x < schem.sx; x++) {
            int id = schem.get(x, y, z);
            if (id == 0) continue;
            BlockState st = Block.stateById(id);
            if (st.getRenderShape() != RenderShape.MODEL && st.getFluidState().isEmpty() && modelless.size() < MAX_MODELLESS)
                modelless.add(new BlockPos(x, y, z));
        }
        for (int sy = 0; sy < (schem.sy + S - 1) / S; sy++) for (int sz = 0; sz < (schem.sz + S - 1) / S; sz++)
            for (int sx = 0; sx < (schem.sx + S - 1) / S; sx++) submit(sectionKey(sx, sy, sz), null, 0);
    }

    /**
     * The running build: draws only the cells of {@code target} at origin (x, y, z) the world does not match yet. Re-checks
     * at most once a second.
     */
    void showRemaining(Schem target, String targetKey, int x, int y, int z) {
        if (!targetKey.equals(key) || !remainingMode || x != ox || y != oy || z != oz) {
            clear();
            schem = target;
            key = targetKey;
            remainingMode = true;
            ox = x; oy = y; oz = z;
            lastRemainingCheck = 0;
        }
        long now = System.currentTimeMillis();
        if (now - lastRemainingCheck < 1000) return;
        lastRemainingCheck = now;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int sy = 0; sy < (schem.sy + S - 1) / S; sy++) for (int sz = 0; sz < (schem.sz + S - 1) / S; sz++)
            for (int sx = 0; sx < (schem.sx + S - 1) / S; sx++) {
                long k = sectionKey(sx, sy, sz);
                Section sec = sections.get(k);
                if (sec != null && sec.queued) continue;
                boolean[] doneMask = new boolean[S * S * S];
                int doneCount = 0;
                for (int ly = 0; ly < S; ly++) for (int lz = 0; lz < S; lz++) for (int lx = 0; lx < S; lx++) {
                    int cx = sx * S + lx, cy = sy * S + ly, cz = sz * S + lz;
                    if (cx >= schem.sx || cy >= schem.sy || cz >= schem.sz) continue;
                    int t = schem.get(cx, cy, cz);
                    if (t == 0) continue;
                    q.set(ox + cx, oy + cy, oz + cz);
                    int w = Block.getId(mc.level.getBlockState(q));
                    if (w == t || mcb.build.Judge.rightCell(t, w)) {
                        doneMask[(ly * S + lz) * S + lx] = true;
                        doneCount++;
                    }
                }
                if (sec != null && sec.doneCount == doneCount) continue;
                submit(k, doneMask, doneCount);
            }
    }

    /** Vertices uploaded (4 a face), for the test hook. */
    long vertexCount() {
        long n = 0;
        for (Section s : sections.values()) n += s.indexCount / 6L * 4L;
        return n;
    }

    boolean showing() {
        return schem != null;
    }

    boolean remaining() {
        return remainingMode;
    }

    /** Cells (schematic coordinates) whose block has no model of its own (block-entity rendered), at most 4096. */
    List<BlockPos> modelless() {
        return remainingMode ? List.of() : modelless;
    }

    void clear() {
        generation++;
        for (Section s : sections.values()) if (s.vertices != null) s.vertices.close();
        sections.clear();
        Built b;
        while ((b = done.poll()) != null) release(b);
        schem = null;
        key = null;
        remainingMode = false;
        modelless.clear();
    }

    private static long sectionKey(int sx, int sy, int sz) {
        return ((long) sx << 42) | ((long) sy << 21) | sz;
    }

    private void submit(long k, boolean[] doneMask, int doneCount) {
        Section sec = sections.computeIfAbsent(k, kk -> new Section());
        sec.queued = true;
        int gen = generation;
        Schem s = schem;
        Biome b = biome;
        Minecraft mc = Minecraft.getInstance();
        BlockStateModelSet models = mc.getModelManager().getBlockStateModelSet();
        BlockColors colors = mc.getBlockColors();
        worker.execute(() -> {
            if (gen != generation) return;
            try {
                Built built = mesh(gen, k, s, doneMask, doneCount, models, colors, b);
                if (gen != generation) release(built);
                else done.add(built);
            } catch (Throwable t) {
                // a model that cannot be meshed outside a level: leave that section out rather than kill the worker
                done.add(new Built(gen, k, null, null, doneCount));
            }
        });
    }

    private static Built mesh(int gen, long k, Schem s, boolean[] doneMask, int doneCount, BlockStateModelSet models, BlockColors colors, Biome biome) {
        int sx = (int) (k >>> 42) * S, sy = (int) ((k >>> 21) & 0x1FFFFF) * S, sz = (int) (k & 0x1FFFFF) * S;
        SchemView view = new SchemView(s, biome);
        ByteBufferBuilder memory = new ByteBufferBuilder(64 * 1024);
        BufferBuilder buf = new BufferBuilder(memory, PrimitiveTopology.QUADS, DefaultVertexFormat.BLOCK);
        ModelBlockRenderer renderer = new ModelBlockRenderer(false, true, colors);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int ly = 0; ly < S; ly++) for (int lz = 0; lz < S; lz++) for (int lx = 0; lx < S; lx++) {
            int x = sx + lx, y = sy + ly, z = sz + lz;
            if (x >= s.sx || y >= s.sy || z >= s.sz) continue;
            if (doneMask != null && doneMask[(ly * S + lz) * S + lx]) continue;
            int id = s.get(x, y, z);
            if (id == 0) continue;
            BlockState st = Block.stateById(id);
            if (st.getRenderShape() != RenderShape.MODEL) continue;
            p.set(x, y, z);
            renderer.tesselateBlock((qx, qy, qz, quad, instance) -> buf.putBlockBakedQuad(qx, qy, qz, quad, instance),
                x, y, z, view, p, st, models.get(st), st.getSeed(p));
        }
        MeshData mesh = buf.build();
        if (mesh == null) {
            memory.close();
            return new Built(gen, k, null, null, doneCount);
        }
        return new Built(gen, k, mesh, memory, doneCount);
    }

    private static void release(Built b) {
        if (b.mesh != null) b.mesh.close();
        if (b.memory != null) b.memory.close();
    }

    /** Uploads finished sections, then draws every section with the schematic's minimum corner at (x, y, z). */
    void render(double x, double y, double z, float alpha) {
        if (schem == null) return;
        GpuDevice device = RenderSystem.getDevice();
        Built b;
        while ((b = done.poll()) != null) {
            Section sec = b.generation == generation ? sections.get(b.key) : null;
            if (sec == null) {
                release(b);
                continue;
            }
            if (sec.vertices != null) sec.vertices.close();
            sec.vertices = null;
            sec.indexCount = 0;
            sec.queued = false;
            sec.doneCount = b.doneCount;
            if (b.mesh != null) {
                final long key = b.key;
                sec.vertices = device.createBuffer(() -> "Tactical schematic section " + key, GpuBuffer.USAGE_VERTEX, b.mesh.vertexBuffer());
                sec.indexCount = b.mesh.drawState().indexCount();
            }
            release(b);
        }
        int maxIndices = 0;
        for (Section s : sections.values()) if (s.vertices != null) maxIndices = Math.max(maxIndices, s.indexCount);
        if (maxIndices == 0) return;

        Minecraft mc = Minecraft.getInstance();
        var cam = mc.gameRenderer.mainCamera().position();
        RenderSystem.AutoStorageIndexBuffer seq = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indices = seq.getBuffer(maxIndices);
        IndexType indexType = seq.type();
        var transform = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy(),
            new Vector4f(1, 1, 1, alpha), new Vector3f((float) (x - cam.x), (float) (y - cam.y), (float) (z - cam.z)), new Matrix4f());
        RenderTarget target = mc.gameRenderer.mainRenderTarget();
        var atlas = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        try (RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "Tactical schematic ghost",
            target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
            pass.setPipeline(RenderPipelines.TRANSLUCENT_BLOCK);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            pass.bindTexture("Sampler0", atlas, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.bindTexture("Sampler2", mc.gameRenderer.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setIndexBuffer(indices, indexType);
            for (Section s : sections.values()) {
                if (s.vertices == null || s.indexCount == 0) continue;
                pass.setVertexBuffer(0, s.vertices.slice());
                pass.drawIndexed(s.indexCount, 1, 0, 0, 0);
            }
        }
    }

    /** The schematic as a level for the block models: full light, faces culled against schematic neighbours. */
    private record SchemView(Schem s, Biome biome) implements BlockAndTintGetter {
        @Override public CardinalLighting cardinalLighting() { return CardinalLighting.DEFAULT; }
        @Override public LevelLightEngine getLightEngine() { return LevelLightEngine.EMPTY; }
        @Override public int getBrightness(LightLayer layer, BlockPos pos) { return 15; }
        @Override public int getRawBrightness(BlockPos pos, int darkening) { return 15; }
        @Override public boolean canSeeSky(BlockPos pos) { return true; }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver color) {
            return biome == null ? -1 : color.getColor(biome, pos.getX(), pos.getZ());
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            if (x < 0 || y < 0 || z < 0 || x >= s.sx || y >= s.sy || z >= s.sz) return Blocks.AIR.defaultBlockState();
            int id = s.get(x, y, z);
            return id == 0 ? Blocks.AIR.defaultBlockState() : Block.stateById(id);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            BlockState st = getBlockState(pos);
            return st.isAir() ? Fluids.EMPTY.defaultFluidState() : st.getFluidState();
        }

        @Override public int getHeight() { return 4096; }
        @Override public int getMinY() { return -2048; }
    }
}
