package com.stationdata.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.stationdata.data.StationArea;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Client-side 3D wireframe renderer for previewing the current station's multi-box areas
 * and P1/P2 corner markers directly in the world.
 *
 * <p>Strictly previews at most one station at a time.
 */
public final class StationAreaWorldRenderer {

    public static final class PreviewBox {
        public final StationArea area;
        public final int p1x, p1y, p1z;
        public final int p2x, p2y, p2z;

        public PreviewBox(StationArea area, int p1x, int p1y, int p1z, int p2x, int p2y, int p2z) {
            this.area = area;
            this.p1x = p1x;
            this.p1y = p1y;
            this.p1z = p1z;
            this.p2x = p2x;
            this.p2y = p2y;
            this.p2z = p2z;
        }
    }

    private static volatile long previewStationId = 0L;
    private static volatile List<PreviewBox> previewBoxes = Collections.emptyList();
    private static volatile int highlightIndex = -1;

    private StationAreaWorldRenderer() {
    }

    public static boolean isPreviewing(long stationId) {
        return stationId != 0L && previewStationId == stationId;
    }

    public static void setPreview(long stationId, List<PreviewBox> boxes, int highlightIdx) {
        if (stationId == 0L) {
            clear();
            return;
        }
        previewStationId = stationId;
        previewBoxes = (boxes == null || boxes.isEmpty())
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(boxes));
        highlightIndex = highlightIdx;
    }

    public static void updateIfPreviewing(long stationId, List<PreviewBox> boxes, int highlightIdx) {
        if (isPreviewing(stationId)) {
            setPreview(stationId, boxes, highlightIdx);
        }
    }

    public static void clear() {
        previewStationId = 0L;
        previewBoxes = Collections.emptyList();
        highlightIndex = -1;
    }

    public static void render(PoseStack poseStack, Vec3 cameraPos) {
        if (poseStack == null || cameraPos == null || previewStationId == 0L) {
            return;
        }
        final List<PreviewBox> boxes = previewBoxes;
        if (boxes.isEmpty()) {
            return;
        }
        final Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }

        final MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        final VertexConsumer consumer = buffers.getBuffer(RenderType.lines());

        poseStack.pushPose();
        poseStack.translate(-cameraPos.x, -cameraPos.y, -cameraPos.z);
        try {
            final int hi = highlightIndex;
            for (int i = 0; i < boxes.size(); i++) {
                final PreviewBox box = boxes.get(i);
                final StationArea a = box.area;
                final boolean isHighlight = (i == hi);

                final float r = isHighlight ? 1.0f : 0.0f;
                final float g = isHighlight ? 0.8f : 0.85f;
                final float b = isHighlight ? 0.1f : 1.0f;
                final float alpha = isHighlight ? 1.0f : 0.9f;

                LevelRenderer.renderLineBox(
                        poseStack, consumer,
                        a.minX, a.minY, a.minZ,
                        a.maxX + 1.0, a.maxY + 1.0, a.maxZ + 1.0,
                        r, g, b, alpha
                );

                // P1 marker (red)
                LevelRenderer.renderLineBox(
                        poseStack, consumer,
                        box.p1x + 0.02, box.p1y + 0.02, box.p1z + 0.02,
                        box.p1x + 0.98, box.p1y + 0.98, box.p1z + 0.98,
                        1.0f, 0.2f, 0.2f, 1.0f
                );

                // P2 marker (green)
                LevelRenderer.renderLineBox(
                        poseStack, consumer,
                        box.p2x + 0.02, box.p2y + 0.02, box.p2z + 0.02,
                        box.p2x + 0.98, box.p2y + 0.98, box.p2z + 0.98,
                        0.2f, 1.0f, 0.3f, 1.0f
                );
            }
        } finally {
            poseStack.popPose();
        }
        buffers.endBatch(RenderType.lines());
    }
}
