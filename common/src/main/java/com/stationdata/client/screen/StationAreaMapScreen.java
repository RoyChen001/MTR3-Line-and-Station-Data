package com.stationdata.client.screen;

import com.stationdata.data.StationArea;
import mtr.data.AreaBase;
import mtr.data.Station;
import mtr.data.TransportMode;
import mtr.screen.WidgetMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Tuple;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * Interactive map picker for selecting single or multi-rectangle (L/T-shaped) station bounds,
 * reusing MTR 3's {@link WidgetMap} terrain/rail/platform renderer.
 *
 * <p>Interactions:
 * <ul>
 *   <li>Left drag (in Select mode): draw a rectangle; in multi-area mode each stroke adds a new rectangle
 *       with full undo stack, and in single-replace mode it updates the highlighted rectangle.</li>
 *   <li>Right / middle drag (or left drag in Pan mode): pan the map freely at any time.</li>
 *   <li>Mouse wheel or +/- buttons: zoom smoothly.</li>
 *   <li>Ctrl+Z: undo last selection/clear in multi-area mode; Esc: cancel and return to StationEditorScreen.</li>
 * </ul>
 */
public final class StationAreaMapScreen extends Screen {

    private static final int TOP_BAR_H = 28;
    private static final int BOTTOM_BAR_H = 34;

    private static final int DRAG_NONE = 0;
    private static final int DRAG_PAN = 1;
    private static final int DRAG_SELECT_DIRECT = 2;
    private static final int DRAG_SELECT_FALLBACK = 3;

    private static final int KEY_Z = 90;

    // Cached reflection fields for WidgetMap viewport projection (with safe fallback to WidgetMap's public API)
    private static volatile boolean viewportFieldsResolved = false;
    private static Field fieldCenterX;
    private static Field fieldCenterY;
    private static Field fieldScale;

    private static final class Viewport {
        final double centerX;
        final double centerY;
        final double scale;

        Viewport(double centerX, double centerY, double scale) {
            this.centerX = centerX;
            this.centerY = centerY;
            this.scale = scale;
        }
    }

    private final Screen parent;
    private final Station station;
    private final int replaceIndex; // -1 = multi-area add/manage mode, >= 0 = replace that specific area
    private final StationArea originalReplacedArea;
    private final Consumer<List<StationArea>> onConfirm;

    private final List<StationArea> workingAreas;
    private final Deque<List<StationArea>> undoStack = new ArrayDeque<>();
    private final WidgetMap widgetMap;

    private boolean initializedView = false;
    private boolean selectMode = true;
    private int dragState = DRAG_NONE;
    private double dragStartScreenX;
    private double dragStartScreenY;
    private int dragStartWorldX;
    private int dragStartWorldZ;
    private boolean dragMovedEnough;
    private StationArea dragPreview;

    // Fallback state when reflection onto WidgetMap viewport is unavailable
    private final Station fallbackDummyArea = new Station();
    private StationArea fallbackPendingArea;

    // Cached layout metrics
    private int mapX;
    private int mapY;
    private int mapW;
    private int mapH;

    // Interactive widgets whose label/active state updates dynamically
    private Button modeButton;
    private Button undoButton;
    private Button clearOrResetButton;

    public StationAreaMapScreen(Screen parent,
                                Station station,
                                List<StationArea> initialAreas,
                                int replaceIndex,
                                Consumer<List<StationArea>> onConfirm) {
        super(Component.translatable("gui.stationdata.map.title"));
        this.parent = parent;
        this.station = station;
        this.workingAreas = new ArrayList<>(initialAreas == null ? List.of() : initialAreas);
        this.replaceIndex = (replaceIndex >= 0 && replaceIndex < this.workingAreas.size()) ? replaceIndex : -1;
        this.originalReplacedArea = this.replaceIndex >= 0 ? this.workingAreas.get(this.replaceIndex) : null;
        this.onConfirm = onConfirm;

        final TransportMode mode = (station != null && station.transportMode != null)
                ? station.transportMode
                : TransportMode.TRAIN;

        this.widgetMap = new WidgetMap(
                mode,
                this::onFallbackDrawCorners,
                this::onFallbackDrawRelease,
                id -> {
                },
                rail -> {
                },
                (mx, my) -> !inMap(mx, my)
        );
        this.widgetMap.setShowStations(true);
    }

    @Override
    protected void init() {
        clearWidgets();

        this.mapX = 0;
        this.mapY = TOP_BAR_H;
        this.mapW = this.width;
        this.mapH = Math.max(40, this.height - TOP_BAR_H - BOTTOM_BAR_H);
        this.widgetMap.setPositionAndSize(mapX, mapY, mapW, mapH);

        if (!initializedView) {
            centerOnTarget();
            initializedView = true;
        }

        // Top toolbar buttons
        int tx = 6;
        final int ty = 4;
        modeButton = addRenderableWidget(Button.builder(modeLabel(), b -> {
            selectMode = !selectMode;
            b.setMessage(modeLabel());
            if (!selectMode) {
                cancelActiveDrag();
            }
        }).bounds(tx, ty, 108, 20).build());
        tx += 112;

        addRenderableWidget(Button.builder(Component.literal("+"), b -> widgetMap.scale(1))
                .bounds(tx, ty, 20, 20).build());
        tx += 22;

        addRenderableWidget(Button.builder(Component.literal("-"), b -> widgetMap.scale(-1))
                .bounds(tx, ty, 20, 20).build());
        tx += 26;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.center_station"), b -> centerOnTarget())
                .bounds(tx, ty, 60, 20).build());
        tx += 64;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.center_player"), b -> centerOnPlayer())
                .bounds(tx, ty, 60, 20).build());

        // Bottom bar buttons (anchored right)
        final int by = this.height - BOTTOM_BAR_H + 7;
        int rx = this.width - 6;

        rx -= 56;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.cancel"), b -> onClose())
                .bounds(rx, by, 56, 20).build());

        rx -= 60;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.confirm"), b -> confirmAndClose())
                .bounds(rx, by, 56, 20).build());

        if (replaceIndex < 0) {
            rx -= 52;
            clearOrResetButton = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.clear"), b -> {
                if (!workingAreas.isEmpty()) {
                    pushUndo();
                    workingAreas.clear();
                    updateButtonStates();
                }
            }).bounds(rx, by, 48, 20).build());

            rx -= 52;
            undoButton = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.undo"), b -> performUndo())
                    .bounds(rx, by, 48, 20).build());
        } else {
            undoButton = null;
            rx -= 52;
            clearOrResetButton = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.reset"), b -> {
                if (originalReplacedArea != null) {
                    workingAreas.set(replaceIndex, originalReplacedArea);
                    updateButtonStates();
                }
            }).bounds(rx, by, 48, 20).build());
        }

        updateButtonStates();
    }

    private Component modeLabel() {
        return Component.translatable(selectMode
                ? "gui.stationdata.map.mode_select"
                : "gui.stationdata.map.mode_pan");
    }

    private void updateButtonStates() {
        if (undoButton != null) {
            undoButton.active = !undoStack.isEmpty();
        }
        if (clearOrResetButton != null) {
            if (replaceIndex < 0) {
                clearOrResetButton.active = !workingAreas.isEmpty();
            } else {
                clearOrResetButton.active = originalReplacedArea != null
                        && !originalReplacedArea.equals(workingAreas.get(replaceIndex));
            }
        }
    }

    private void pushUndo() {
        undoStack.push(new ArrayList<>(workingAreas));
        while (undoStack.size() > 64) {
            undoStack.removeLast();
        }
    }

    private void performUndo() {
        if (replaceIndex >= 0 || undoStack.isEmpty()) {
            return;
        }
        workingAreas.clear();
        workingAreas.addAll(undoStack.pop());
        updateButtonStates();
    }

    private void centerOnTarget() {
        if (replaceIndex >= 0 && replaceIndex < workingAreas.size()) {
            final StationArea a = workingAreas.get(replaceIndex);
            widgetMap.find(a.minX, a.minZ, a.maxX, a.maxZ);
            return;
        }
        final StationArea bounds = StationArea.enclosing(workingAreas);
        if (bounds != null) {
            widgetMap.find(bounds.minX, bounds.minZ, bounds.maxX, bounds.maxZ);
            return;
        }
        if (station != null && AreaBase.nonNullCorners(station)) {
            widgetMap.find(station.corner1.getA(), station.corner1.getB(),
                    station.corner2.getA(), station.corner2.getB());
            return;
        }
        centerOnPlayer();
    }

    private void centerOnPlayer() {
        final Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            widgetMap.find(mc.player.blockPosition());
        } else {
            widgetMap.find(BlockPos.ZERO);
        }
    }

    private boolean inMap(double mx, double my) {
        return mx >= mapX && mx < mapX + mapW && my >= mapY && my < mapY + mapH;
    }

    private void cancelActiveDrag() {
        if (dragState == DRAG_SELECT_FALLBACK) {
            widgetMap.stopEditing();
        }
        dragState = DRAG_NONE;
        dragPreview = null;
        fallbackPendingArea = null;
    }

    private void commitDrawnArea(StationArea area) {
        if (area == null) {
            return;
        }
        if (replaceIndex >= 0 && replaceIndex < workingAreas.size()) {
            final StationArea base = originalReplacedArea != null ? originalReplacedArea : workingAreas.get(replaceIndex);
            workingAreas.set(replaceIndex, new StationArea(
                    area.minX, base.minY, area.minZ,
                    area.maxX, base.maxY, area.maxZ));
        } else {
            pushUndo();
            workingAreas.add(area);
        }
        updateButtonStates();
    }

    private void onFallbackDrawCorners(Tuple<Integer, Integer> c1, Tuple<Integer, Integer> c2) {
        if (c1 == null || c2 == null) {
            return;
        }
        fallbackPendingArea = new StationArea(c1.getA(), c1.getB(), c2.getA(), c2.getB());
        dragPreview = fallbackPendingArea;
    }

    private void onFallbackDrawRelease() {
        if (fallbackPendingArea != null) {
            commitDrawnArea(fallbackPendingArea);
            fallbackPendingArea = null;
        }
        dragPreview = null;
        widgetMap.stopEditing();
    }

    private void confirmAndClose() {
        if (onConfirm != null) {
            onConfirm.accept(new ArrayList<>(workingAreas));
        }
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (!inMap(mouseX, mouseY)) {
            return false;
        }
        // Right or middle mouse button ALWAYS pans the map; left button pans when in Pan mode
        if (button == 1 || button == 2 || !selectMode) {
            cancelActiveDrag();
            widgetMap.stopEditing();
            dragState = DRAG_PAN;
            return true;
        }
        if (button == 0) {
            final Viewport vp = readViewport();
            if (vp != null) {
                dragState = DRAG_SELECT_DIRECT;
                dragStartScreenX = mouseX;
                dragStartScreenY = mouseY;
                dragStartWorldX = screenToWorldX(mouseX, vp);
                dragStartWorldZ = screenToWorldZ(mouseY, vp);
                dragMovedEnough = false;
                dragPreview = null;
                return true;
            }
            // Safe fallback using WidgetMap's public area-editing callbacks
            dragState = DRAG_SELECT_FALLBACK;
            fallbackPendingArea = null;
            fallbackDummyArea.corner1 = null;
            fallbackDummyArea.corner2 = null;
            widgetMap.startEditingArea(fallbackDummyArea);
            return widgetMap.mouseClicked(mouseX, mouseY, button);
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragState == DRAG_PAN) {
            widgetMap.stopEditing();
            return widgetMap.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        if (dragState == DRAG_SELECT_DIRECT) {
            final Viewport vp = readViewport();
            if (vp != null) {
                final double clampedX = Math.max(mapX, Math.min(mapX + mapW - 1, mouseX));
                final double clampedY = Math.max(mapY, Math.min(mapY + mapH - 1, mouseY));
                final int wx = screenToWorldX(clampedX, vp);
                final int wz = screenToWorldZ(clampedY, vp);
                final double distSq = (mouseX - dragStartScreenX) * (mouseX - dragStartScreenX)
                        + (mouseY - dragStartScreenY) * (mouseY - dragStartScreenY);
                if (distSq >= 9.0 || wx != dragStartWorldX || wz != dragStartWorldZ) {
                    dragMovedEnough = true;
                }
                if (dragMovedEnough) {
                    dragPreview = new StationArea(dragStartWorldX, dragStartWorldZ, wx, wz);
                }
            }
            return true;
        }
        if (dragState == DRAG_SELECT_FALLBACK) {
            return widgetMap.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragState == DRAG_SELECT_DIRECT) {
            final StationArea committed = dragMovedEnough ? dragPreview : null;
            dragState = DRAG_NONE;
            dragPreview = null;
            dragMovedEnough = false;
            if (committed != null) {
                commitDrawnArea(committed);
            }
            return true;
        }
        if (dragState == DRAG_SELECT_FALLBACK) {
            dragState = DRAG_NONE;
            final boolean handled = widgetMap.mouseReleased(mouseX, mouseY, button);
            widgetMap.stopEditing();
            return handled;
        }
        if (dragState == DRAG_PAN) {
            dragState = DRAG_NONE;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (inMap(mouseX, mouseY)) {
            return widgetMap.mouseScrolled(mouseX, mouseY, delta);
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (replaceIndex < 0 && keyCode == KEY_Z && Screen.hasControlDown()) {
            performUndo();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, 0xFF101318);

        // 1. Render MTR WidgetMap (terrain, rails, platforms, existing stations, player)
        widgetMap.render(g, mouseX, mouseY, partialTick);

        // 2. Render StationData multi-rectangle areas + active selection preview over map canvas
        final Viewport vp = readViewport();
        if (vp != null) {
            renderAreasOverlay(g, vp);
        }

        // 3. Render top & bottom bars
        g.fill(0, 0, this.width, TOP_BAR_H, 0xE6181C24);
        g.fill(0, TOP_BAR_H - 1, this.width, TOP_BAR_H, 0xFF3A4458);

        g.fill(0, this.height - BOTTOM_BAR_H, this.width, this.height, 0xE6181C24);
        g.fill(0, this.height - BOTTOM_BAR_H, this.width, this.height - BOTTOM_BAR_H + 1, 0xFF3A4458);

        // Top right header status
        final String topStatus = replaceIndex >= 0
                ? Component.translatable("gui.stationdata.map.status_replace", replaceIndex + 1).getString()
                : Component.translatable("gui.stationdata.map.status_multi", workingAreas.size()).getString();
        final int topStatusW = this.font.width(topStatus);
        final int topStatusX = Math.max(296, this.width - topStatusW - 8);
        if (topStatusX + topStatusW <= this.width - 4) {
            g.drawString(this.font, topStatus, topStatusX, 10, 0x99E6FF);
        }

        // Bottom left live coordinates & hint
        final int textY1 = this.height - BOTTOM_BAR_H + 6;
        final int textY2 = this.height - BOTTOM_BAR_H + 19;
        if (dragPreview != null) {
            final int w = dragPreview.maxX - dragPreview.minX + 1;
            final int h = dragPreview.maxZ - dragPreview.minZ + 1;
            final Component sel = Component.translatable("gui.stationdata.map.drag_preview",
                    dragPreview.minX, dragPreview.minZ, dragPreview.maxX, dragPreview.maxZ, w, h);
            g.drawString(this.font, sel, 8, textY1, 0xFFFFE044);
        } else if (vp != null && inMap(mouseX, mouseY)) {
            final int wx = screenToWorldX(mouseX, vp);
            final int wz = screenToWorldZ(mouseY, vp);
            g.drawString(this.font, "X: " + wx + "   Z: " + wz, 8, textY1, 0xFFFFFF);
        } else {
            g.drawString(this.font, this.title, 8, textY1, 0xFFFFFF);
        }
        g.drawString(this.font, Component.translatable("gui.stationdata.map.hint"), 8, textY2, 0xAABBCC);

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderAreasOverlay(GuiGraphics g, Viewport vp) {
        g.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);
        try {
            // Enclosing AABB outline when multiple sub-rectangles exist
            if (workingAreas.size() > 1) {
                final StationArea enclosing = StationArea.enclosing(workingAreas);
                if (enclosing != null) {
                    drawWorldRectOutline(g, vp, enclosing, 0x88D0D8E8);
                }
            }

            // Individual sub-rectangles
            for (int i = 0; i < workingAreas.size(); i++) {
                final StationArea area = workingAreas.get(i);
                final boolean isTarget = (i == replaceIndex);
                final int fillColor = isTarget ? 0x55FFAA00 : 0x5500D8FF;
                final int borderColor = isTarget ? 0xFFFFCC33 : 0xFF00EEFF;
                drawWorldRect(g, vp, area, fillColor, borderColor, "#" + (i + 1));
            }

            // Live drag selection preview
            if (dragPreview != null) {
                final int w = dragPreview.maxX - dragPreview.minX + 1;
                final int h = dragPreview.maxZ - dragPreview.minZ + 1;
                drawWorldRect(g, vp, dragPreview, 0x66FFE044, 0xFFFFFFFF, w + "x" + h);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void drawWorldRect(GuiGraphics g, Viewport vp, StationArea area, int fillColor, int borderColor, String label) {
        final int x1 = (int) Math.round(worldToScreenX(area.minX, vp));
        final int y1 = (int) Math.round(worldToScreenY(area.minZ, vp));
        final int x2 = Math.max(x1 + 2, (int) Math.round(worldToScreenX(area.maxX, vp)));
        final int y2 = Math.max(y1 + 2, (int) Math.round(worldToScreenY(area.maxZ, vp)));

        if (x2 < mapX || x1 > mapX + mapW || y2 < mapY || y1 > mapY + mapH) {
            return;
        }
        final int rw = x2 - x1;
        final int rh = y2 - y1;
        g.fill(x1, y1, x2, y2, fillColor);
        g.renderOutline(x1, y1, rw, rh, borderColor);

        if (label != null && !label.isEmpty() && rw >= 16 && rh >= 11) {
            final int lw = this.font.width(label);
            if (lw + 4 <= rw) {
                final int lx = x1 + (rw - lw) / 2;
                final int ly = y1 + (rh - this.font.lineHeight) / 2;
                g.fill(lx - 2, ly - 1, lx + lw + 2, ly + this.font.lineHeight, 0xAA000000);
                g.drawString(this.font, label, lx, ly, 0xFFFFFF, false);
            }
        }
    }

    private void drawWorldRectOutline(GuiGraphics g, Viewport vp, StationArea area, int borderColor) {
        final int x1 = (int) Math.round(worldToScreenX(area.minX, vp));
        final int y1 = (int) Math.round(worldToScreenY(area.minZ, vp));
        final int x2 = Math.max(x1 + 2, (int) Math.round(worldToScreenX(area.maxX, vp)));
        final int y2 = Math.max(y1 + 2, (int) Math.round(worldToScreenY(area.maxZ, vp)));
        if (x2 < mapX || x1 > mapX + mapW || y2 < mapY || y1 > mapY + mapH) {
            return;
        }
        g.renderOutline(x1, y1, x2 - x1, y2 - y1, borderColor);
    }

    private double worldToScreenX(double wx, Viewport vp) {
        return mapX + (wx - vp.centerX) * vp.scale + mapW / 2.0;
    }

    private double worldToScreenY(double wz, Viewport vp) {
        return mapY + (wz - vp.centerY) * vp.scale + mapH / 2.0;
    }

    private int screenToWorldX(double sx, Viewport vp) {
        return (int) Math.floor((sx - mapX - mapW / 2.0) / vp.scale + vp.centerX);
    }

    private int screenToWorldZ(double sy, Viewport vp) {
        return (int) Math.floor((sy - mapY - mapH / 2.0) / vp.scale + vp.centerY);
    }

    private Viewport readViewport() {
        resolveViewportFields();
        if (fieldCenterX == null || fieldCenterY == null || fieldScale == null) {
            return null;
        }
        try {
            final double cx = fieldCenterX.getDouble(widgetMap);
            final double cy = fieldCenterY.getDouble(widgetMap);
            final double sc = fieldScale.getDouble(widgetMap);
            if (sc <= 0.0 || !Double.isFinite(sc) || !Double.isFinite(cx) || !Double.isFinite(cy)) {
                return null;
            }
            return new Viewport(cx, cy, sc);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void resolveViewportFields() {
        if (viewportFieldsResolved) {
            return;
        }
        viewportFieldsResolved = true;
        try {
            final Field cx = WidgetMap.class.getDeclaredField("centerX");
            final Field cy = WidgetMap.class.getDeclaredField("centerY");
            final Field sc = WidgetMap.class.getDeclaredField("scale");
            cx.setAccessible(true);
            cy.setAccessible(true);
            sc.setAccessible(true);
            fieldCenterX = cx;
            fieldCenterY = cy;
            fieldScale = sc;
        } catch (Throwable ignored) {
            fieldCenterX = null;
            fieldCenterY = null;
            fieldScale = null;
        }
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
