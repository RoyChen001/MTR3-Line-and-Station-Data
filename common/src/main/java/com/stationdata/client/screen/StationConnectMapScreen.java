package com.stationdata.client.screen;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;
import mtr.client.ClientData;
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

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Interactive map picker for toggling connected interchange stations by clicking directly
 * on neighboring station areas on MTR's {@link WidgetMap}.
 */
public final class StationConnectMapScreen extends Screen {

    private static final int SIDEBAR_W = 152;
    private static final int TOP_BAR_H = 26;
    private static final int BOTTOM_BAR_H = 30;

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

    private static final class MapStationEntry {
        final long stationId;
        final String name;
        final List<StationArea> areas;
        final double centerX;
        final double centerZ;

        MapStationEntry(long stationId, String name, List<StationArea> areas) {
            this.stationId = stationId;
            this.name = name;
            this.areas = areas;
            final StationArea enc = StationArea.enclosing(areas);
            this.centerX = enc != null ? (enc.minX + enc.maxX) * 0.5 : 0.0;
            this.centerZ = enc != null ? (enc.minZ + enc.maxZ) * 0.5 : 0.0;
        }

        boolean contains(int x, int z) {
            for (StationArea a : areas) {
                if (a.contains(x, z)) return true;
            }
            return false;
        }
    }

    private final Screen parent;
    private final Station currentStation;
    private final List<StationArea> currentAreas;
    private final Set<Long> selectedIds = new LinkedHashSet<>();
    private final Consumer<Set<Long>> onConfirm;
    private final List<MapStationEntry> allMapStations = new ArrayList<>();
    private final WidgetMap widgetMap;

    private boolean initializedView = false;
    private int listPage = 0;
    private int rowsPerPage = 8;

    private boolean pointerDownInMap = false;
    private double pressX;
    private double pressY;
    private boolean draggedEnough = false;

    private int mapX, mapY, mapW, mapH;

    public StationConnectMapScreen(Screen parent,
                                   Station currentStation,
                                   List<StationArea> currentAreas,
                                   Set<Long> initialConnected,
                                   Consumer<Set<Long>> onConfirm) {
        super(Component.translatable("gui.stationdata.connect.map_title"));
        this.parent = parent;
        this.currentStation = currentStation;
        this.currentAreas = currentAreas == null ? List.of() : new ArrayList<>(currentAreas);
        this.onConfirm = onConfirm;
        if (initialConnected != null) {
            for (Long cid : initialConnected) {
                if (cid != null && cid != 0L && (currentStation == null || cid != currentStation.id)) {
                    this.selectedIds.add(cid);
                }
            }
        }

        final TransportMode mode = (currentStation != null && currentStation.transportMode != null)
                ? currentStation.transportMode
                : TransportMode.TRAIN;
        this.widgetMap = new WidgetMap(
                mode,
                (c1, c2) -> {
                },
                () -> {
                },
                pid -> {
                },
                savedRail -> {
                },
                (x, z) -> false
        );
        loadMapStations();
    }

    private void loadMapStations() {
        allMapStations.clear();
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        try {
            for (Station st : ClientData.STATIONS) {
                if (st == null || st.id == 0L) continue;
                final StationRecord rec = snap.station(st.id);
                final List<StationArea> areas;
                if (currentStation != null && st.id == currentStation.id && !currentAreas.isEmpty()) {
                    areas = currentAreas;
                } else if (rec != null && !rec.areas.isEmpty()) {
                    areas = rec.areas;
                } else if (AreaBase.nonNullCorners(st)) {
                    areas = List.of(new StationArea(st.corner1.getA(), st.corner1.getB(), st.corner2.getA(), st.corner2.getB()));
                } else {
                    continue;
                }
                allMapStations.add(new MapStationEntry(st.id, LineMapPickerScreen.formatStationName(st.id), areas));
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void init() {
        clearWidgets();

        this.mapX = SIDEBAR_W + 4;
        this.mapY = TOP_BAR_H;
        this.mapW = Math.max(120, this.width - this.mapX - 4);
        this.mapH = Math.max(100, this.height - TOP_BAR_H - BOTTOM_BAR_H);
        this.rowsPerPage = Math.max(1, (this.height - TOP_BAR_H - BOTTOM_BAR_H - 28) / 18);

        this.widgetMap.setPositionAndSize(mapX, mapY, mapW, mapH);
        this.widgetMap.stopEditing();

        if (!initializedView) {
            centerOnStation();
            initializedView = true;
        }

        // Top-right map controls
        final int btnY = 4;
        addRenderableWidget(Button.builder(Component.literal("+"), b -> widgetMap.scale(1))
                .bounds(this.width - 172, btnY, 20, 18).build());
        addRenderableWidget(Button.builder(Component.literal("-"), b -> widgetMap.scale(-1))
                .bounds(this.width - 150, btnY, 20, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.center_station"), b -> centerOnStation())
                .bounds(this.width - 126, btnY, 60, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.center_player"), b -> centerOnPlayer())
                .bounds(this.width - 64, btnY, 60, 18).build());

        // Left sidebar controls
        final List<Long> selList = new ArrayList<>(selectedIds);
        final Button clearBtn = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.clear"), b -> {
            selectedIds.clear();
            listPage = 0;
            init();
        }).bounds(4, TOP_BAR_H, 52, 18).build());
        clearBtn.active = !selectedIds.isEmpty();

        final int totalPages = Math.max(1, (selList.size() + rowsPerPage - 1) / rowsPerPage);
        if (listPage >= totalPages) listPage = totalPages - 1;
        if (listPage < 0) listPage = 0;

        final Button prevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            listPage = Math.max(0, listPage - 1);
            init();
        }).bounds(SIDEBAR_W - 46, TOP_BAR_H, 20, 18).build());
        prevBtn.active = listPage > 0;

        final Button nextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            listPage = Math.min(totalPages - 1, listPage + 1);
            init();
        }).bounds(SIDEBAR_W - 24, TOP_BAR_H, 20, 18).build());
        nextBtn.active = listPage < totalPages - 1;

        final int start = listPage * rowsPerPage;
        final int end = Math.min(selList.size(), start + rowsPerPage);
        int rowY = TOP_BAR_H + 22;
        for (int i = start; i < end; i++) {
            final long sid = selList.get(i);
            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                selectedIds.remove(sid);
                init();
            }).bounds(SIDEBAR_W - 22, rowY, 18, 16).build());
            rowY += 18;
        }

        // Bottom bar
        final int bottomY = this.height - 24;
        final int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.confirm"), b -> {
            if (onConfirm != null) {
                onConfirm.accept(new LinkedHashSet<>(selectedIds));
            }
            onClose();
        }).bounds(cx - 88, bottomY, 82, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.cancel"), b -> onClose())
                .bounds(cx + 6, bottomY, 82, 20).build());
    }

    private void centerOnStation() {
        final StationArea enc = !currentAreas.isEmpty()
                ? StationArea.enclosing(currentAreas)
                : (currentStation != null && AreaBase.nonNullCorners(currentStation)
                ? new StationArea(currentStation.corner1.getA(), currentStation.corner1.getB(),
                currentStation.corner2.getA(), currentStation.corner2.getB())
                : null);
        if (enc != null) {
            widgetMap.find(new BlockPos((enc.minX + enc.maxX) / 2, 64, (enc.minZ + enc.maxZ) / 2));
            return;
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
            pointerDownInMap = true;
            pressX = mouseX;
            pressY = mouseY;
            draggedEnough = false;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (pointerDownInMap) {
            final double distSq = (mouseX - pressX) * (mouseX - pressX) + (mouseY - pressY) * (mouseY - pressY);
            if (distSq >= 16.0) {
                draggedEnough = true;
            }
            return widgetMap.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        final boolean wasClick = pointerDownInMap && !draggedEnough && button == 0 && isInsideMap(mouseX, mouseY);
        pointerDownInMap = false;
        draggedEnough = false;
        widgetMap.mouseReleased(mouseX, mouseY, button);

        if (wasClick) {
            final MapStationEntry hit = pickStationAt(mouseX, mouseY);
            if (hit != null && (currentStation == null || hit.stationId != currentStation.id)) {
                if (selectedIds.contains(hit.stationId)) {
                    selectedIds.remove(hit.stationId);
                } else {
                    selectedIds.add(hit.stationId);
                }
                init();
                return true;
            }
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (isInsideMap(mouseX, mouseY)) {
            return widgetMap.mouseScrolled(mouseX, mouseY, delta);
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private MapStationEntry pickStationAt(double screenX, double screenY) {
        final Viewport vp = readViewport();
        if (vp == null) return null;
        final int wx = screenToWorldX(screenX, vp);
        final int wz = screenToWorldZ(screenY, vp);

        MapStationEntry best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (MapStationEntry entry : allMapStations) {
            if (currentStation != null && entry.stationId == currentStation.id) continue;
            if (entry.contains(wx, wz)) {
                final double dx = entry.centerX - wx;
                final double dz = entry.centerZ - wz;
                final double d2 = dx * dx + dz * dz;
                if (d2 < bestDistSq) {
                    bestDistSq = d2;
                    best = entry;
                }
            }
        }
        return best;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        g.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);
        widgetMap.render(g, mouseX, mouseY, partialTick);

        final Viewport vp = readViewport();
        MapStationEntry hovered = null;
        if (vp != null) {
            if (isInsideMap(mouseX, mouseY)) {
                hovered = pickStationAt(mouseX, mouseY);
            }
            for (MapStationEntry entry : allMapStations) {
                final boolean isCurrent = currentStation != null && entry.stationId == currentStation.id;
                final boolean isSelected = selectedIds.contains(entry.stationId);
                final boolean isHovered = hovered != null && hovered.stationId == entry.stationId;

                final int fill = isCurrent ? 0x55FFCC00
                        : (isSelected ? 0x5533EE77
                        : (isHovered ? 0x44FFFFFF : 0x224499FF));
                final int border = isCurrent ? 0xFFFFDD33
                        : (isSelected ? 0xFF55FF99
                        : (isHovered ? 0xFFFFFFFF : 0x8866AAFF));

                for (StationArea area : entry.areas) {
                    final int sx1 = (int) Math.floor(worldToScreenX(area.minX, vp));
                    final int sy1 = (int) Math.floor(worldToScreenY(area.minZ, vp));
                    final int sx2 = (int) Math.ceil(worldToScreenX(area.maxX + 1, vp));
                    final int sy2 = (int) Math.ceil(worldToScreenY(area.maxZ + 1, vp));
                    final int x1 = Math.min(sx1, sx2);
                    final int y1 = Math.min(sy1, sy2);
                    final int x2 = Math.max(sx1, sx2);
                    final int y2 = Math.max(sy1, sy2);
                    if (x2 < mapX || x1 > mapX + mapW || y2 < mapY || y1 > mapY + mapH) continue;
                    g.fill(x1, y1, x2, y2, fill);
                    g.renderOutline(x1, y1, Math.max(1, x2 - x1), Math.max(1, y2 - y1), border);
                }
            }
        }
        g.disableScissor();
        g.renderOutline(mapX - 1, mapY - 1, mapW + 2, mapH + 2, 0xAAFFFFFF);

        // Title & hovered station label
        g.drawString(this.font, clipByWidth(this.title.getString(), SIDEBAR_W - 8), 6, 8, 0xFFFFFF);
        if (hovered != null) {
            final String status = Component.translatable(selectedIds.contains(hovered.stationId)
                    ? "gui.stationdata.connect.status_linked"
                    : "gui.stationdata.connect.status_click").getString();
            final int maxW = Math.max(40, (this.width - 178) - mapX);
            g.drawString(this.font, clipByWidth(hovered.name + status, maxW), mapX, 8, 0x66FF99);
        }

        // Sidebar list of selected interchange stations
        final List<Long> selList = new ArrayList<>(selectedIds);
        final int start = listPage * rowsPerPage;
        final int end = Math.min(selList.size(), start + rowsPerPage);
        final int labelMaxW = SIDEBAR_W - 30;
        int rowY = TOP_BAR_H + 26;
        for (int i = start; i < end; i++) {
            final String label = LineMapPickerScreen.formatStationName(selList.get(i));
            g.drawString(this.font, clipByWidth(label, labelMaxW), 6, rowY, 0xEEEEEE);
            rowY += 18;
        }
        g.drawString(this.font, Component.translatable("gui.stationdata.connect.count", selectedIds.size()), 6, this.height - 20, 0x66FF99);

        super.render(g, mouseX, mouseY, partialTick);
    }

    private String clipByWidth(String text, int maxPx) {
        if (text == null || text.isEmpty() || maxPx <= 8) return "";
        if (this.font.width(text) <= maxPx) return text;
        final int ellW = this.font.width("…");
        return this.font.plainSubstrByWidth(text, Math.max(4, maxPx - ellW)) + "…";
    }

    private Viewport readViewport() {
        if (!viewportFieldsResolved) {
            synchronized (StationConnectMapScreen.class) {
                if (!viewportFieldsResolved) {
                    try {
                        fieldCenterX = WidgetMap.class.getDeclaredField("centerX");
                        fieldCenterY = WidgetMap.class.getDeclaredField("centerY");
                        fieldScale = WidgetMap.class.getDeclaredField("scale");
                        fieldCenterX.setAccessible(true);
                        fieldCenterY.setAccessible(true);
                        fieldScale.setAccessible(true);
                    } catch (Throwable ignored) {
                        fieldCenterX = null;
                        fieldCenterY = null;
                        fieldScale = null;
                    }
                    viewportFieldsResolved = true;
                }
            }
        }
        if (fieldCenterX == null || fieldCenterY == null || fieldScale == null) {
            return null;
        }
        try {
            final double cx = fieldCenterX.getDouble(widgetMap);
            final double cy = fieldCenterY.getDouble(widgetMap);
            final double sc = fieldScale.getDouble(widgetMap);
            if (sc <= 0.0 || !Double.isFinite(sc)) return null;
            return new Viewport(cx, cy, sc);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private double worldToScreenX(double worldX, Viewport vp) {
        return mapX + mapW * 0.5 + (worldX - vp.centerX) * vp.scale;
    }

    private double worldToScreenY(double worldZ, Viewport vp) {
        return mapY + mapH * 0.5 + (worldZ - vp.centerY) * vp.scale;
    }

    private int screenToWorldX(double screenX, Viewport vp) {
        return (int) Math.floor((screenX - mapX - mapW * 0.5) / vp.scale + vp.centerX);
    }

    private int screenToWorldZ(double screenY, Viewport vp) {
        return (int) Math.floor((screenY - mapY - mapH * 0.5) / vp.scale + vp.centerY);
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
