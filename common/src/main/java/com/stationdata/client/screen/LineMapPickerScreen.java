package com.stationdata.client.screen;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LineStop;
import com.stationdata.data.StationRecord;
import mtr.client.ClientData;
import mtr.data.Platform;
import mtr.data.Station;
import mtr.data.TransportMode;
import mtr.screen.WidgetMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * Interactive map picker for selecting a line's ordered station sequence.
 * Clicking any platform on the map adds its parent station to the line's stop list
 * (and records that platform as the default down platform if unset).
 */
public final class LineMapPickerScreen extends Screen {

    private static final int SIDEBAR_W = 156;
    private static final int TOP_BAR_H = 26;
    private static final int BOTTOM_BAR_H = 30;
    private static final int KEY_Z = 90;

    private final Screen parent;
    private final Consumer<List<LineStop>> onConfirm;
    private final List<LineStop> workingStops;
    private final Deque<List<LineStop>> undoStack = new ArrayDeque<>();
    private final WidgetMap widgetMap;

    private boolean initializedView = false;
    private int stopPage = 0;
    private int stopsPerPage = 6;

    private int mapX;
    private int mapY;
    private int mapW;
    private int mapH;

    public LineMapPickerScreen(Screen parent,
                               TransportMode transportMode,
                               List<LineStop> initialStops,
                               Consumer<List<LineStop>> onConfirm) {
        super(Component.translatable("gui.stationdata.line.map.title"));
        this.parent = parent;
        this.onConfirm = onConfirm;
        this.workingStops = new ArrayList<>(initialStops == null ? List.of() : initialStops);

        final TransportMode mode = transportMode == null ? TransportMode.TRAIN : transportMode;
        this.widgetMap = new WidgetMap(
                mode,
                (c1, c2) -> {
                },
                () -> {
                },
                this::onMapClickPlatform,
                savedRail -> {
                },
                (x, z) -> false
        );
        this.widgetMap.startEditingRoute();
    }

    private void onMapClickPlatform(long platformId) {
        if (platformId == 0L) {
            return;
        }
        long stationId = 0L;
        try {
            final Station st = ClientData.DATA_CACHE.platformIdToStation.get(platformId);
            if (st != null) {
                stationId = st.id;
            }
        } catch (Throwable ignored) {
        }
        if (stationId == 0L) {
            return;
        }

        pushUndo();
        // If station already exists in list, fill its down/up default platform if unset rather than duplicating
        for (int i = 0; i < workingStops.size(); i++) {
            final LineStop cur = workingStops.get(i);
            if (cur.stationId == stationId) {
                if (cur.downPlatformId == 0L) {
                    workingStops.set(i, new LineStop(stationId, platformId, cur.upPlatformId, cur.downByCars, cur.upByCars));
                } else if (cur.upPlatformId == 0L && cur.downPlatformId != platformId) {
                    workingStops.set(i, new LineStop(stationId, cur.downPlatformId, platformId, cur.downByCars, cur.upByCars));
                }
                init();
                return;
            }
        }

        workingStops.add(new LineStop(stationId, platformId, 0L));
        stopPage = Math.max(0, (workingStops.size() - 1) / Math.max(1, stopsPerPage));
        init();
    }

    private void pushUndo() {
        undoStack.push(new ArrayList<>(workingStops));
        if (undoStack.size() > 64) {
            undoStack.removeLast();
        }
    }

    private void performUndo() {
        if (undoStack.isEmpty()) {
            return;
        }
        workingStops.clear();
        workingStops.addAll(undoStack.pop());
        init();
    }

    @Override
    protected void init() {
        clearWidgets();

        this.mapX = SIDEBAR_W + 4;
        this.mapY = TOP_BAR_H;
        this.mapW = Math.max(120, this.width - this.mapX - 4);
        this.mapH = Math.max(100, this.height - TOP_BAR_H - BOTTOM_BAR_H);
        this.stopsPerPage = Math.max(1, (this.height - TOP_BAR_H - BOTTOM_BAR_H - 28) / 18);

        this.widgetMap.setPositionAndSize(mapX, mapY, mapW, mapH);
        this.widgetMap.startEditingRoute();

        if (!initializedView) {
            centerInitialView();
            initializedView = true;
        }

        // Top-right map zoom / center controls
        final int btnY = 4;
        addRenderableWidget(Button.builder(Component.literal("+"), b -> widgetMap.scale(1))
                .bounds(this.width - 110, btnY, 20, 18).build());
        addRenderableWidget(Button.builder(Component.literal("-"), b -> widgetMap.scale(-1))
                .bounds(this.width - 88, btnY, 20, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.center"), b -> centerOnPlayer())
                .bounds(this.width - 64, btnY, 60, 18).build());

        // Left sidebar controls
        final Button undoBtn = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.undo"), b -> performUndo())
                .bounds(4, TOP_BAR_H, 52, 18).build());
        undoBtn.active = !undoStack.isEmpty();

        final Button clearBtn = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.clear"), b -> {
            if (!workingStops.isEmpty()) {
                pushUndo();
                workingStops.clear();
                stopPage = 0;
                init();
            }
        }).bounds(58, TOP_BAR_H, 46, 18).build());
        clearBtn.active = !workingStops.isEmpty();

        final int totalPages = Math.max(1, (workingStops.size() + stopsPerPage - 1) / stopsPerPage);
        if (stopPage >= totalPages) stopPage = totalPages - 1;
        if (stopPage < 0) stopPage = 0;

        final Button prevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            stopPage = Math.max(0, stopPage - 1);
            init();
        }).bounds(108, TOP_BAR_H, 20, 18).build());
        prevBtn.active = stopPage > 0;

        final Button nextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            stopPage = Math.min(totalPages - 1, stopPage + 1);
            init();
        }).bounds(130, TOP_BAR_H, 20, 18).build());
        nextBtn.active = stopPage < totalPages - 1;

        final int start = stopPage * stopsPerPage;
        final int end = Math.min(workingStops.size(), start + stopsPerPage);
        int rowY = TOP_BAR_H + 22;
        for (int i = start; i < end; i++) {
            final int idx = i;
            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                pushUndo();
                workingStops.remove(idx);
                init();
            }).bounds(SIDEBAR_W - 22, rowY, 18, 16).build());
            rowY += 18;
        }

        // Bottom bar: Confirm & Cancel
        final int bottomY = this.height - 24;
        final int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.confirm"), b -> {
            if (onConfirm != null) {
                onConfirm.accept(new ArrayList<>(workingStops));
            }
            onClose();
        }).bounds(cx - 88, bottomY, 82, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.cancel"), b -> onClose())
                .bounds(cx + 6, bottomY, 82, 20).build());
    }

    private void centerInitialView() {
        if (!workingStops.isEmpty()) {
            final LineStop last = workingStops.get(workingStops.size() - 1);
            try {
                final long pid = last.downPlatformId != 0L ? last.downPlatformId : last.upPlatformId;
                if (pid != 0L) {
                    final Platform p = ClientData.DATA_CACHE.platformIdMap.get(pid);
                    if (p != null) {
                        widgetMap.find(p.getMidPos());
                        return;
                    }
                }
                final Station st = ClientData.DATA_CACHE.stationIdMap.get(last.stationId);
                if (st != null && st.corner1 != null && st.corner2 != null) {
                    final int mx = (st.corner1.getA() + st.corner2.getA()) / 2;
                    final int mz = (st.corner1.getB() + st.corner2.getB()) / 2;
                    widgetMap.find(new BlockPos(mx, 64, mz));
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        centerOnPlayer();
    }

    private void centerOnPlayer() {
        final Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            widgetMap.find(mc.player.blockPosition());
        }
    }

    private boolean isInsideMap(double mx, double my) {
        return mx >= mapX && mx <= mapX + mapW && my >= mapY && my <= mapY + mapH;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        widgetMap.mouseMoved(mouseX, mouseY);
        super.mouseMoved(mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (isInsideMap(mouseX, mouseY)) {
            return widgetMap.mouseClicked(mouseX, mouseY, button);
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (isInsideMap(mouseX, mouseY)) {
            return widgetMap.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        widgetMap.mouseReleased(mouseX, mouseY, button);
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (isInsideMap(mouseX, mouseY)) {
            return widgetMap.mouseScrolled(mouseX, mouseY, delta);
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == KEY_Z && Screen.hasControlDown()) {
            performUndo();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        // Render MTR map inside clipped area
        g.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);
        widgetMap.render(g, mouseX, mouseY, partialTick);
        g.disableScissor();
        g.renderOutline(mapX - 1, mapY - 1, mapW + 2, mapH + 2, 0xAAFFFFFF);

        // Top bar title
        g.drawString(this.font, clipByWidth(this.title.getString(), SIDEBAR_W - 8), 6, 8, 0xFFFFFF);

        // Left sidebar selected station labels (strictly clipped by pixel width before × button)
        final int labelMaxW = SIDEBAR_W - 32;
        final int start = stopPage * stopsPerPage;
        final int end = Math.min(workingStops.size(), start + stopsPerPage);
        int rowY = TOP_BAR_H + 26;
        for (int i = start; i < end; i++) {
            final String label = (i + 1) + ". " + formatStationName(workingStops.get(i).stationId);
            g.drawString(this.font, clipByWidth(label, labelMaxW), 6, rowY, 0xEEEEEE);
            rowY += 18;
        }
        if (workingStops.isEmpty()) {
            g.drawString(this.font, clipByWidth(Component.translatable("gui.stationdata.line.stops.empty").getString(), SIDEBAR_W - 12),
                    6, TOP_BAR_H + 28, 0xAAAAAA);
        }

        // Stop count summary
        g.drawString(this.font, Component.translatable("gui.stationdata.map.station_count", workingStops.size()), 6, this.height - 20, 0x66FF99);

        super.render(g, mouseX, mouseY, partialTick);
    }

    private String clipByWidth(String text, int maxPx) {
        if (text == null || text.isEmpty() || maxPx <= 8) {
            return "";
        }
        if (this.font.width(text) <= maxPx) {
            return text;
        }
        final int ellW = this.font.width("…");
        return this.font.plainSubstrByWidth(text, Math.max(4, maxPx - ellW)) + "…";
    }

    static String formatStationName(long stationId) {
        if (stationId == 0L) {
            return Component.translatable("gui.stationdata.label.unknown_station").getString();
        }
        try {
            final StationRecord rec = StationDataRuntime.readSnapshot().station(stationId);
            if (rec != null && !rec.names.primaryDisplay().isEmpty()) {
                return rec.names.primaryDisplay();
            }
        } catch (Throwable ignored) {
        }
        try {
            final Station st = ClientData.DATA_CACHE.stationIdMap.get(stationId);
            if (st != null && st.name != null && !st.name.isEmpty()) {
                return st.name.split("\\|")[0];
            }
        } catch (Throwable ignored) {
        }
        return "#" + stationId;
    }

    static int computePlatformLength(Platform p) {
        if (p == null) {
            return 0;
        }
        try {
            final BlockPos mid = p.getMidPos();
            final List<BlockPos> ordered = p.getOrderedPositions(mid, true);
            if (ordered != null && ordered.size() >= 2) {
                final BlockPos a = ordered.get(0);
                final BlockPos b = ordered.get(ordered.size() - 1);
                final double dx = b.getX() - a.getX();
                final double dz = b.getZ() - a.getZ();
                return (int) Math.round(Math.hypot(dx, dz)) + 1;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    static String formatPlatformWithLength(long platformId) {
        if (platformId == 0L) {
            return Component.translatable("gui.stationdata.label.unselected").getString();
        }
        try {
            final Platform p = ClientData.DATA_CACHE.platformIdMap.get(platformId);
            if (p != null) {
                final String pName = (p.name != null && !p.name.isEmpty()) ? ("#" + p.name) : ("#" + platformId);
                final int len = computePlatformLength(p);
                return len > 0 ? (pName + " (" + len + "m)") : pName;
            }
        } catch (Throwable ignored) {
        }
        return "#" + platformId;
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
