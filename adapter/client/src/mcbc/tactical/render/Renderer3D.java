package mcbc.tactical.render;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Translucent boxes, quads and lines in world coordinates, drawn over the level without a depth test (so a selection
 * stays visible through terrain), with the game's own position-colour and line shaders. Collect with the drawing
 * methods between {@link #begin} and {@link #end}; {@code end} uploads and draws everything in two draw calls.
 * Render thread only.
 */
public final class Renderer3D {
    private static final float LINE_WIDTH = 2.0f;
    private static RenderPipeline quadsPipeline, linesPipeline;

    private final ByteBufferBuilder quadMemory = new ByteBufferBuilder(64 * 1024);
    private final ByteBufferBuilder lineMemory = new ByteBufferBuilder(64 * 1024);
    private BufferBuilder quads, lines;
    private double cx, cy, cz;

    public void begin(Vec3 camera) {
        cx = camera.x;
        cy = camera.y;
        cz = camera.z;
        quads = new BufferBuilder(quadMemory, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);
        lines = new BufferBuilder(lineMemory, PrimitiveTopology.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
    }

    /** Draws what was collected with the given view rotation (camera-relative coordinates). */
    public void end(Matrix4f viewRotation) {
        if (quads == null) return;
        MeshData q = quads.build(), l = lines.build();
        quads = null;
        lines = null;
        if (quadsPipeline == null) {
            quadsPipeline = seeThrough(RenderPipelines.DEBUG_QUADS, "pipeline/tactical_quads");
            linesPipeline = seeThrough(RenderPipelines.LINES, "pipeline/tactical_lines");
        }
        try {
            if (q != null) draw(q, quadsPipeline, PrimitiveTopology.QUADS, viewRotation);
            if (l != null) draw(l, linesPipeline, PrimitiveTopology.LINES, viewRotation);
        } finally {
            if (q != null) q.close();
            if (l != null) l.close();
        }
    }

    private static void draw(MeshData mesh, RenderPipeline pipeline, PrimitiveTopology topology, Matrix4f view) {
        GpuDevice device = RenderSystem.getDevice();
        int indexCount = mesh.drawState().indexCount();
        if (indexCount == 0) return;
        Minecraft mc = Minecraft.getInstance();
        try (GpuBuffer vertices = device.createBuffer(() -> "Tactical overlay", GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer())) {
            RenderSystem.AutoStorageIndexBuffer seq = RenderSystem.getSequentialBuffer(topology);
            GpuBuffer indices = seq.getBuffer(indexCount);
            var transform = RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(view), new Vector4f(1, 1, 1, 1),
                new Vector3f(), new Matrix4f());
            RenderTarget target = mc.gameRenderer.mainRenderTarget();
            try (RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "Tactical overlay",
                target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
                pass.setPipeline(pipeline);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                pass.setIndexBuffer(indices, seq.type());
                pass.setVertexBuffer(0, vertices.slice());
                pass.drawIndexed(indexCount, 1, 0, 0, 0);
            }
        }
    }

    /** A copy of a vanilla pipeline that ignores the depth buffer. */
    private static RenderPipeline seeThrough(RenderPipeline p, String location) {
        RenderPipeline.Builder b = RenderPipeline.builder();
        b.withLocation(net.minecraft.resources.Identifier.fromNamespaceAndPath("mcb-client", location));
        b.withVertexShader(p.getVertexShader());
        b.withFragmentShader(p.getFragmentShader());
        for (BindGroupLayout layout : p.getBindGroupLayouts()) b.withBindGroupLayout(layout);
        p.getShaderDefines().values().forEach((k, v) -> b.withShaderDefine(k, Integer.parseInt(v)));
        p.getShaderDefines().flags().forEach(b::withShaderDefine);
        b.withColorTargetState(p.getColorTargetState());
        b.withCull(false);
        b.withPolygonMode(p.getPolygonMode());
        b.withVertexBinding(0, p.getVertexFormatBinding(0));
        b.withPrimitiveTopology(p.getPrimitiveTopology());
        b.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false));
        return b.build();
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------------
    private void vertex(double x, double y, double z, Color c) {
        quads.addVertex((float) (x - cx), (float) (y - cy), (float) (z - cz)).setColor(c.argb());
    }

    public void quad(double x1, double y1, double z1, double x2, double y2, double z2, double x3, double y3, double z3,
                     double x4, double y4, double z4, Color c) {
        if (quads == null || c.a == 0) return;
        vertex(x1, y1, z1, c);
        vertex(x2, y2, z2, c);
        vertex(x3, y3, z3, c);
        vertex(x4, y4, z4, c);
    }

    public void line(double x1, double y1, double z1, double x2, double y2, double z2, Color c) {
        if (lines == null || c.a == 0) return;
        float nx = (float) (x2 - x1), ny = (float) (y2 - y1), nz = (float) (z2 - z1);
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1.0e-6f) return;
        nx /= len;
        ny /= len;
        nz /= len;
        lines.addVertex((float) (x1 - cx), (float) (y1 - cy), (float) (z1 - cz)).setColor(c.argb()).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
        lines.addVertex((float) (x2 - cx), (float) (y2 - cy), (float) (z2 - cz)).setColor(c.argb()).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
    }

    public void box(BlockPos p, Color side, Color line, ShapeMode mode, int exclude) {
        box(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1, side, line, mode, exclude);
    }

    public void box(AABB b, Color side, Color line, ShapeMode mode, int exclude) {
        box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, side, line, mode, exclude);
    }

    /** An axis-aligned box; {@code exclude} is unused (kept for call-site compatibility). */
    public void box(double x1, double y1, double z1, double x2, double y2, double z2, Color side, Color line, ShapeMode mode, int exclude) {
        if (mode.sides()) {
            quad(x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, side);   // bottom
            quad(x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, side);   // top
            quad(x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1, side);   // north
            quad(x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, side);   // south
            quad(x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, side);   // west
            quad(x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2, side);   // east
        }
        if (mode.lines()) {
            line(x1, y1, z1, x2, y1, z1, line); line(x1, y1, z2, x2, y1, z2, line);
            line(x1, y1, z1, x1, y1, z2, line); line(x2, y1, z1, x2, y1, z2, line);
            line(x1, y2, z1, x2, y2, z1, line); line(x1, y2, z2, x2, y2, z2, line);
            line(x1, y2, z1, x1, y2, z2, line); line(x2, y2, z1, x2, y2, z2, line);
            line(x1, y1, z1, x1, y2, z1, line); line(x2, y1, z1, x2, y2, z1, line);
            line(x1, y1, z2, x1, y2, z2, line); line(x2, y1, z2, x2, y2, z2, line);
        }
    }
}
