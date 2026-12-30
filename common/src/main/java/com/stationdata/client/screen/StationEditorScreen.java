package com.stationdata.client.screen;

import com.stationdata.StationDataClient;
import com.stationdata.client.render.StationAreaWorldRenderer;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;
import mtr.client.ClientData;
import mtr.data.AreaBase;
import mtr.data.Station;
import mtr.screen.DashboardScreen;
import mtr.screen.EditStationScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Tuple;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Unified Station Editor replacing MTR's {@link EditStationScreen}.
 *
 * <ul>
 *   <li>Basic: 4-language names + ruby (any 1+ language valid), connectedStationIds, color, zone (+ vanilla Exits).</li>
 *   <li>Numberings: flat atomic rows (lineId selector + prefix + number + circle/square + colors),
 *       allowing multiple codes under the same line (e.g. C-01 and Cb-01).</li>
 *   <li>Areas: unlimited 3D station boxes (x1/y1/z1..x2/y2/z2) with player coordinate fill and map picker.</li>
 * </ul>
 */
public final class StationEditorScreen extends Screen {

    public static final int TAB_BASIC = 0;
    public static final int TAB_NUMBERINGS = 1;
    public static final int TAB_AREAS = 2;
    private static final String SHAPE_CIRCLE = "circle";
    private static final String SHAPE_SQUARE = "square";

    private static final class MutableNumbering {
        String lineId;
        String prefix;
        String number;
        String shape;
        String ringColor;
        String bgColor;
        String textColor;

        MutableNumbering(String lineId, String prefix, String number, String shape,
                         String ringColor, String bgColor, String textColor) {
            this.lineId = lineId == null ? "" : lineId;
            this.prefix = prefix == null ? "" : prefix;
            this.number = number == null ? "" : number;
            this.shape = shape == null ? SHAPE_CIRCLE : shape;
            this.ringColor = ringColor == null ? "" : ringColor;
            this.bgColor = bgColor == null ? "" : bgColor;
            this.textColor = textColor == null ? "" : textColor;
        }
    }

    private static final class MutableArea {
        String x1, y1, z1, x2, y2, z2;

        MutableArea(int x1, int y1, int z1, int x2, int y2, int z2) {
            this.x1 = String.valueOf(x1);
            this.y1 = String.valueOf(y1);
            this.z1 = String.valueOf(z1);
            this.x2 = String.valueOf(x2);
            this.y2 = String.valueOf(y2);
            this.z2 = String.valueOf(z2);
        }
    }

    private final Station station;
    private final DashboardScreen dashboardScreen;
    private final boolean isNewStation;

    private int activeTab = TAB_BASIC;
    private int numberingPage = 0;
    private int areaPage = 0;
    private int highlightedAreaIndex = -1;
    private int rowsPerPage = 5;
    private String statusMessage = "";

    private String valJa;
    private String valEn;
    private String valZh;
    private String valKo;
    private String valRuby;
    private final Set<Long> editConnectedIds = new LinkedHashSet<>();
    private String valColorHex;
    private String valZone;
    private final String dimension;
    private final List<MutableNumbering> editNumberings = new ArrayList<>();
    private final List<MutableArea> editAreas = new ArrayList<>();
    private List<LineRecord> availableLines = new ArrayList<>();

    public StationEditorScreen(Station station, DashboardScreen dashboardScreen) {
        this(station, dashboardScreen, false, TAB_BASIC);
    }

    public StationEditorScreen(Station station, DashboardScreen dashboardScreen, boolean isNewStation) {
        this(station, dashboardScreen, isNewStation, TAB_BASIC);
    }

    public StationEditorScreen(Station station, DashboardScreen dashboardScreen, boolean isNewStation, int initialTab) {
        super(Component.translatable(isNewStation
                ? "gui.stationdata.editor.title_new"
                : "gui.stationdata.editor.title"));
        this.station = station;
        this.dashboardScreen = dashboardScreen;
        this.isNewStation = isNewStation;
        this.activeTab = (initialTab >= TAB_BASIC && initialTab <= TAB_AREAS) ? initialTab : TAB_BASIC;

        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        this.availableLines = new ArrayList<>(snap.lines.values());
        final StationRecord existing = snap.station(station.id);
        final LocalizedNames names = existing != null
                ? existing.names
                : LocalizedNames.parseFromMtr(station.name);
        this.dimension = existing != null ? existing.dimension : "";
        this.valJa = names.ja;
        this.valEn = names.en;
        this.valZh = names.zh;
        this.valKo = names.ko;
        this.valRuby = names.ruby;
        if (existing != null) {
            this.editConnectedIds.addAll(existing.connectedStationIds);
        }
        this.valColorHex = String.format("#%06X", station.color & 0xFFFFFF);
        this.valZone = String.valueOf(station.zone);

        if (existing != null) {
            for (StationNumbering n : existing.numberings) {
                editNumberings.add(new MutableNumbering(
                        n.lineId, n.prefix, n.number, normalizeShape(n.shape),
                        n.ringColor, n.bgColor, n.textColor));
            }
            for (StationArea a : existing.areas) {
                editAreas.add(new MutableArea(a.minX, a.minY, a.minZ, a.maxX, a.maxY, a.maxZ));
            }
        }
        if (editAreas.isEmpty() && AreaBase.nonNullCorners(station)) {
            editAreas.add(new MutableArea(
                    station.corner1.getA(), StationArea.DEFAULT_MIN_Y, station.corner1.getB(),
                    station.corner2.getA(), StationArea.DEFAULT_MAX_Y, station.corner2.getB()));
        }
        if (editAreas.isEmpty() && isNewStation) {
            final int px = currentPlayerX();
            final int py = currentPlayerY();
            final int pz = currentPlayerZ();
            editAreas.add(new MutableArea(px, py, pz, px, py, pz));
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        this.availableLines = new ArrayList<>(StationDataRuntime.readSnapshot().lines.values());

        final int cx = this.width / 2;
        final int panelW = Math.min(480, this.width - 16);
        final int left = cx - panelW / 2;
        final int top = 26;
        final int bottomY = this.height - 26;
        final int contentTop = top + 28;
        this.rowsPerPage = Math.max(1, (bottomY - 18 - (contentTop + 36)) / 22);

        // Top tabs + Vanilla Exits button
        final int tabW = 92;
        final int gap = 4;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.basic"), b -> switchTab(TAB_BASIC))
                .bounds(left, top, tabW, 20).build()).active = (activeTab != TAB_BASIC);
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.numberings"), b -> switchTab(TAB_NUMBERINGS))
                .bounds(left + (tabW + gap), top, tabW + 14, 20).build()).active = (activeTab != TAB_NUMBERINGS);
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.areas"), b -> switchTab(TAB_AREAS))
                .bounds(left + (tabW + gap) * 2 + 14, top, tabW, 20).build()).active = (activeTab != TAB_AREAS);

        if (dashboardScreen != null && !isNewStation) {
            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.exits"), b -> openVanillaExits())
                    .bounds(left + panelW - 84, top, 84, 20).build());
        }

        if (activeTab == TAB_BASIC) {
            initBasicTab(left, contentTop, panelW);
        } else if (activeTab == TAB_NUMBERINGS) {
            initNumberingsTab(left, contentTop, panelW);
        } else {
            initAreasTab(left, contentTop, panelW);
        }

        // Bottom bar: Save & Cancel
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.save"), b -> saveAndClose())
                .bounds(cx - 104, bottomY, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.cancel"), b -> onClose())
                .bounds(cx + 6, bottomY, 98, 20).build());
    }

    private void switchTab(int nextTab) {
        this.activeTab = nextTab;
        this.statusMessage = "";
        init();
    }

    private void initBasicTab(int left, int y0, int panelW) {
        final int colGap = 12;
        final int halfW = (panelW - colGap) / 2;
        final int labelW = 70;
        final int fieldW = halfW - labelW;

        addBox(left + labelW, y0, fieldW, valJa, s -> valJa = s);
        addBox(left + halfW + colGap + labelW, y0, fieldW, valEn, s -> valEn = s);

        addBox(left + labelW, y0 + 26, fieldW, valZh, s -> valZh = s);
        addBox(left + halfW + colGap + labelW, y0 + 26, fieldW, valKo, s -> valKo = s);

        addBox(left + labelW, y0 + 52, fieldW, valRuby, s -> valRuby = s);
        final int mapBtnW = 36;
        final int listBtnW = Math.max(48, fieldW - mapBtnW - 2);
        final int connX = left + halfW + colGap + labelW;
        final String connLabel = Component.translatable("gui.stationdata.connect.open").getString()
                + " (" + editConnectedIds.size() + ")";
        addRenderableWidget(Button.builder(Component.literal(clipByWidth(connLabel, listBtnW - 6)), b ->
                Minecraft.getInstance().setScreen(new StationConnectScreen(
                        this, station, parseCurrentAreasSafe(), editConnectedIds, updated -> {
                    editConnectedIds.clear();
                    editConnectedIds.addAll(updated);
                }))).bounds(connX, y0 + 52, listBtnW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.row_pick"), b ->
                Minecraft.getInstance().setScreen(new StationConnectMapScreen(
                        this, station, parseCurrentAreasSafe(), editConnectedIds, updated -> {
                    editConnectedIds.clear();
                    editConnectedIds.addAll(updated);
                }))).bounds(connX + listBtnW + 2, y0 + 52, mapBtnW, 18).build());

        addBox(left + labelW, y0 + 78, fieldW - 26, valColorHex, s -> valColorHex = s);
        addBox(left + halfW + colGap + labelW, y0 + 78, fieldW, valZone, s -> valZone = s);
    }

    private void initNumberingsTab(int left, int y0, int panelW) {
        final int totalPages = Math.max(1, (editNumberings.size() + rowsPerPage - 1) / rowsPerPage);
        if (numberingPage >= totalPages) numberingPage = totalPages - 1;
        if (numberingPage < 0) numberingPage = 0;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.add"), b -> {
            final LineRecord firstLine = availableLines.isEmpty() ? null : availableLines.get(0);
            editNumberings.add(new MutableNumbering(
                    firstLine != null ? firstLine.lineId : "",
                    firstLine != null ? firstLine.numberingKey : "",
                    "",
                    firstLine != null ? normalizeShape(firstLine.shape) : SHAPE_CIRCLE,
                    firstLine != null ? firstLine.ringColor : "",
                    firstLine != null ? firstLine.bgColor : "#FFFFFF",
                    firstLine != null ? firstLine.textColor : ""
            ));
            numberingPage = Math.max(0, (editNumberings.size() - 1) / rowsPerPage);
            init();
        }).bounds(left, y0, 72, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.open"), b ->
                Minecraft.getInstance().setScreen(new LineEditorScreen(this)))
                .bounds(left + 76, y0, 72, 18).build());

        if (totalPages > 1) {
            final Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                numberingPage = Math.max(0, numberingPage - 1);
                init();
            }).bounds(left + panelW - 48, y0, 22, 18).build());
            prev.active = numberingPage > 0;

            final Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                numberingPage = Math.min(totalPages - 1, numberingPage + 1);
                init();
            }).bounds(left + panelW - 22, y0, 22, 18).build());
            next.active = numberingPage < totalPages - 1;
        }

        final int start = numberingPage * rowsPerPage;
        final int end = Math.min(editNumberings.size(), start + rowsPerPage);
        int rowY = y0 + 34;

        // Responsive column widths fitting panelW
        final int lineW = 90;
        final int preW = 36;
        final int numW = 36;
        final int shapeW = 50;
        final int delW = 20;
        final int rem = Math.max(90, panelW - lineW - preW - numW - shapeW - delW - 20);
        final int colW = rem / 3;

        for (int i = start; i < end; i++) {
            final int idx = i;
            final MutableNumbering item = editNumberings.get(idx);

            int x = left;
            addRenderableWidget(Button.builder(Component.literal(clipByWidth(lineButtonLabel(item.lineId), lineW - 6)), b -> {
                final LineRecord nextLine = cycleLine(item.lineId);
                if (nextLine == null) {
                    item.lineId = "";
                } else {
                    item.lineId = nextLine.lineId;
                    if (item.prefix.isEmpty()) item.prefix = nextLine.numberingKey;
                    item.shape = normalizeShape(nextLine.shape);
                    item.ringColor = nextLine.ringColor;
                    item.bgColor = nextLine.bgColor;
                    item.textColor = nextLine.textColor;
                }
                init();
            }).bounds(x, rowY, lineW, 18).build());
            x += lineW + 3;

            addBox(x, rowY, preW, item.prefix, s -> item.prefix = s);
            x += preW + 3;

            addBox(x, rowY, numW, item.number, s -> item.number = s);
            x += numW + 3;

            addRenderableWidget(Button.builder(shapeLabel(item.shape), b -> {
                item.shape = SHAPE_SQUARE.equals(item.shape) ? SHAPE_CIRCLE : SHAPE_SQUARE;
                b.setMessage(shapeLabel(item.shape));
            }).bounds(x, rowY, shapeW, 18).build());
            x += shapeW + 3;

            addBox(x, rowY, colW, item.ringColor, s -> item.ringColor = s);
            x += colW + 3;

            addBox(x, rowY, colW, item.bgColor, s -> item.bgColor = s);
            x += colW + 3;

            addBox(x, rowY, colW, item.textColor, s -> item.textColor = s);

            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                editNumberings.remove(idx);
                init();
            }).bounds(left + panelW - delW, rowY, delW, 18).build());
            rowY += 22;
        }
    }

    private void initAreasTab(int left, int y0, int panelW) {
        final int totalPages = Math.max(1, (editAreas.size() + rowsPerPage - 1) / rowsPerPage);
        if (areaPage >= totalPages) areaPage = totalPages - 1;
        if (areaPage < 0) areaPage = 0;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.add"), b -> {
            final int px = currentPlayerX();
            final int pz = currentPlayerZ();
            editAreas.add(new MutableArea(px - 16, StationArea.DEFAULT_MIN_Y, pz - 16,
                    px + 16, StationArea.DEFAULT_MAX_Y, pz + 16));
            highlightedAreaIndex = editAreas.size() - 1;
            areaPage = Math.max(0, (editAreas.size() - 1) / rowsPerPage);
            syncPreviewIfActive();
            init();
        }).bounds(left, y0, 72, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.pick"), b -> openAreaMapPicker(-1))
                .bounds(left + 76, y0, 76, 18).build());

        addRenderableWidget(Button.builder(previewButtonLabel(), b -> {
            if (StationAreaWorldRenderer.isPreviewing(station.id)) {
                StationAreaWorldRenderer.clear();
            } else {
                StationAreaWorldRenderer.setPreview(station.id, buildPreviewBoxes(), highlightedAreaIndex);
            }
            b.setMessage(previewButtonLabel());
        }).bounds(left + 156, y0, 74, 18).build());

        if (totalPages > 1) {
            final Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                areaPage = Math.max(0, areaPage - 1);
                init();
            }).bounds(left + panelW - 48, y0, 22, 18).build());
            prev.active = areaPage > 0;

            final Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                areaPage = Math.min(totalPages - 1, areaPage + 1);
                init();
            }).bounds(left + panelW - 22, y0, 22, 18).build());
            next.active = areaPage < totalPages - 1;
        }

        final int start = areaPage * rowsPerPage;
        final int end = Math.min(editAreas.size(), start + rowsPerPage);
        int rowY = y0 + 34;

        final int coordW = 46;
        final int yW = 34;
        for (int i = start; i < end; i++) {
            final int idx = i;
            final MutableArea item = editAreas.get(idx);
            int x = left;
            addBox(x, rowY, coordW, item.x1, s -> item.x1 = s); x += coordW + 2;
            addBox(x, rowY, yW, item.y1, s -> item.y1 = s); x += yW + 2;
            addBox(x, rowY, coordW, item.z1, s -> item.z1 = s); x += coordW + 4;
            addBox(x, rowY, coordW, item.x2, s -> item.x2 = s); x += coordW + 2;
            addBox(x, rowY, yW, item.y2, s -> item.y2 = s); x += yW + 2;
            addBox(x, rowY, coordW, item.z2, s -> item.z2 = s); x += coordW + 4;

            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.row_pick"), b -> openAreaMapPicker(idx))
                    .bounds(x, rowY, 34, 18).build());
            x += 36;

            addRenderableWidget(Button.builder(Component.literal("P1"), b -> {
                item.x1 = String.valueOf(currentPlayerX());
                item.y1 = String.valueOf(currentPlayerY());
                item.z1 = String.valueOf(currentPlayerZ());
                highlightedAreaIndex = idx;
                syncPreviewIfActive();
                init();
            }).bounds(x, rowY, 24, 18).build());
            x += 26;

            addRenderableWidget(Button.builder(Component.literal("P2"), b -> {
                item.x2 = String.valueOf(currentPlayerX());
                item.y2 = String.valueOf(currentPlayerY());
                item.z2 = String.valueOf(currentPlayerZ());
                highlightedAreaIndex = idx;
                syncPreviewIfActive();
                init();
            }).bounds(x, rowY, 24, 18).build());

            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                editAreas.remove(idx);
                if (highlightedAreaIndex == idx) {
                    highlightedAreaIndex = -1;
                } else if (highlightedAreaIndex > idx) {
                    highlightedAreaIndex--;
                }
                syncPreviewIfActive();
                init();
            }).bounds(left + panelW - 20, rowY, 20, 18).build());
            rowY += 22;
        }
    }

    private LineRecord cycleLine(String currentLineId) {
        if (availableLines.isEmpty()) return null;
        if (currentLineId == null || currentLineId.isEmpty()) {
            return availableLines.get(0);
        }
        for (int i = 0; i < availableLines.size(); i++) {
            if (availableLines.get(i).lineId.equals(currentLineId)) {
                return (i + 1 < availableLines.size()) ? availableLines.get(i + 1) : null;
            }
        }
        return availableLines.get(0);
    }

    private String lineButtonLabel(String lineId) {
        if (lineId == null || lineId.isEmpty()) return Component.translatable("gui.stationdata.label.unselected_line").getString();
        for (LineRecord lr : availableLines) {
            if (lr.lineId.equals(lineId)) return lr.displayLabel();
        }
        return lineId;
    }

    private void openAreaMapPicker(int replaceIndex) {
        final List<StationArea> parsed = new ArrayList<>(editAreas.size());
        for (int i = 0; i < editAreas.size(); i++) {
            final MutableArea ma = editAreas.get(i);
            try {
                final int x1 = Integer.parseInt(ma.x1.trim());
                final int y1 = parseIntOrDefault(ma.y1, StationArea.DEFAULT_MIN_Y);
                final int z1 = Integer.parseInt(ma.z1.trim());
                final int x2 = Integer.parseInt(ma.x2.trim());
                final int y2 = parseIntOrDefault(ma.y2, StationArea.DEFAULT_MAX_Y);
                final int z2 = Integer.parseInt(ma.z2.trim());
                parsed.add(new StationArea(x1, y1, z1, x2, y2, z2));
            } catch (NumberFormatException ignored) {
                statusMessage = Component.translatable("gui.stationdata.error.invalid_row_coords").getString();
                return;
            }
        }
        final int mappedReplaceIdx = (replaceIndex >= 0 && replaceIndex < parsed.size()) ? replaceIndex : -1;
        statusMessage = "";
        Minecraft.getInstance().setScreen(new StationAreaMapScreen(this, station, parsed, mappedReplaceIdx, updated -> {
            final List<MutableArea> nextList = new ArrayList<>(updated.size());
            for (StationArea a : updated) {
                nextList.add(new MutableArea(a.minX, a.minY, a.minZ, a.maxX, a.maxY, a.maxZ));
            }
            editAreas.clear();
            editAreas.addAll(nextList);
            if (replaceIndex < 0 && !editAreas.isEmpty()) {
                highlightedAreaIndex = editAreas.size() - 1;
                areaPage = Math.max(0, (editAreas.size() - 1) / rowsPerPage);
            } else {
                highlightedAreaIndex = replaceIndex;
            }
            syncPreviewIfActive();
        }));
    }

    private Component previewButtonLabel() {
        return Component.translatable(StationAreaWorldRenderer.isPreviewing(station.id)
                ? "gui.stationdata.preview.on"
                : "gui.stationdata.preview.off");
    }

    private void syncPreviewIfActive() {
        StationAreaWorldRenderer.updateIfPreviewing(station.id, buildPreviewBoxes(), highlightedAreaIndex);
    }

    private List<StationAreaWorldRenderer.PreviewBox> buildPreviewBoxes() {
        final List<StationAreaWorldRenderer.PreviewBox> out = new ArrayList<>(editAreas.size());
        for (MutableArea ma : editAreas) {
            try {
                final int x1 = Integer.parseInt(ma.x1.trim());
                final int y1 = parseIntOrDefault(ma.y1, StationArea.DEFAULT_MIN_Y);
                final int z1 = Integer.parseInt(ma.z1.trim());
                final int x2 = Integer.parseInt(ma.x2.trim());
                final int y2 = parseIntOrDefault(ma.y2, StationArea.DEFAULT_MAX_Y);
                final int z2 = Integer.parseInt(ma.z2.trim());
                out.add(new StationAreaWorldRenderer.PreviewBox(
                        new StationArea(x1, y1, z1, x2, y2, z2),
                        x1, y1, z1,
                        x2, y2, z2
                ));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private EditBox addBox(int x, int y, int w, String initial, java.util.function.Consumer<String> onChange) {
        final EditBox box = new EditBox(this.font, x, y, w, 18, Component.empty());
        box.setMaxLength(128);
        box.setValue(initial == null ? "" : initial);
        box.setResponder(onChange);
        addRenderableWidget(box);
        return box;
    }

    private String clipByWidth(String text, int maxPx) {
        if (text == null || text.isEmpty() || maxPx <= 8) return "";
        if (this.font.width(text) <= maxPx) return text;
        final int ellW = this.font.width("…");
        return this.font.plainSubstrByWidth(text, Math.max(4, maxPx - ellW)) + "…";
    }

    private int currentPlayerX() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.blockPosition().getX() : 0;
    }

    private int currentPlayerY() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.blockPosition().getY() : 64;
    }

    private int currentPlayerZ() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.blockPosition().getZ() : 0;
    }

    private void openVanillaExits() {
        if (dashboardScreen == null) return;
        StationDataClient.allowVanillaEditStationScreenOnce();
        Minecraft.getInstance().setScreen(new EditStationScreen(station, dashboardScreen));
    }

    private void saveAndClose() {
        final LocalizedNames names = new LocalizedNames(valJa, valEn, valZh, valKo, valRuby);
        if (names.isEmpty()) {
            statusMessage = Component.translatable("gui.stationdata.error.station_name_required").getString();
            return;
        }

        final List<StationNumbering> numList = new ArrayList<>();
        for (MutableNumbering mn : editNumberings) {
            final String lid = mn.lineId == null ? "" : mn.lineId.trim();
            final String pre = mn.prefix == null ? "" : mn.prefix.trim();
            final String num = mn.number == null ? "" : mn.number.trim();
            if (pre.isEmpty() && num.isEmpty()) {
                continue;
            }
            if ("default".equalsIgnoreCase(lid)) {
                statusMessage = Component.translatable("gui.stationdata.error.default_line_forbidden").getString();
                return;
            }
            numList.add(new StationNumbering(lid, pre, num, normalizeShape(mn.shape),
                    mn.ringColor, mn.bgColor, mn.textColor));
        }

        final List<StationArea> areaList = new ArrayList<>();
        for (MutableArea ma : editAreas) {
            try {
                final int x1 = Integer.parseInt(ma.x1.trim());
                final int y1 = parseIntOrDefault(ma.y1, StationArea.DEFAULT_MIN_Y);
                final int z1 = Integer.parseInt(ma.z1.trim());
                final int x2 = Integer.parseInt(ma.x2.trim());
                final int y2 = parseIntOrDefault(ma.y2, StationArea.DEFAULT_MAX_Y);
                final int z2 = Integer.parseInt(ma.z2.trim());
                areaList.add(new StationArea(x1, y1, z1, x2, y2, z2));
            } catch (NumberFormatException e) {
                statusMessage = Component.translatable("gui.stationdata.error.area_int_required").getString();
                return;
            }
        }

        if (isNewStation && areaList.isEmpty()) {
            final int px = currentPlayerX();
            final int py = currentPlayerY();
            final int pz = currentPlayerZ();
            areaList.add(new StationArea(px, py, pz, px, py, pz));
        }

        final List<Long> connected = new ArrayList<>(editConnectedIds);
        final int parsedColor = parseHexColor(valColorHex, station.color);
        int parsedZone = station.zone;
        try {
            parsedZone = Integer.parseInt(valZone.trim());
        } catch (NumberFormatException ignored) {
        }

        final StationRecord record = new StationRecord(
                station.id,
                dimension,
                names,
                connected,
                areaList,
                numList
        );

        final String mtrBilingual = names.toMtrBilingual();
        if (!mtrBilingual.isEmpty()) {
            station.name = mtrBilingual;
        }
        station.color = parsedColor;
        station.zone = parsedZone;
        final StationArea bounds = record.enclosingBounds();
        if (bounds != null) {
            station.corner1 = new Tuple<>(bounds.minX, bounds.minZ);
            station.corner2 = new Tuple<>(bounds.maxX, bounds.maxZ);
        }
        if (isNewStation && ClientData.DATA_CACHE.stationIdMap.get(station.id) == null) {
            ClientData.STATIONS.add(station);
            ClientData.DATA_CACHE.sync();
        }

        StationDataNetwork.sendSaveStationC2S(record, parsedColor, parsedZone, isNewStation);
        syncPreviewIfActive();
        onClose();
    }

    private List<StationArea> parseCurrentAreasSafe() {
        final List<StationArea> out = new ArrayList<>(editAreas.size());
        for (MutableArea ma : editAreas) {
            try {
                final int x1 = Integer.parseInt(ma.x1.trim());
                final int y1 = parseIntOrDefault(ma.y1, StationArea.DEFAULT_MIN_Y);
                final int z1 = Integer.parseInt(ma.z1.trim());
                final int x2 = Integer.parseInt(ma.x2.trim());
                final int y2 = parseIntOrDefault(ma.y2, StationArea.DEFAULT_MAX_Y);
                final int z2 = Integer.parseInt(ma.z2.trim());
                out.add(new StationArea(x1, y1, z1, x2, y2, z2));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String normalizeShape(String raw) {
        return raw != null && SHAPE_SQUARE.equalsIgnoreCase(raw.trim()) ? SHAPE_SQUARE : SHAPE_CIRCLE;
    }

    private static Component shapeLabel(String shape) {
        return Component.translatable(SHAPE_SQUARE.equals(normalizeShape(shape))
                ? "gui.stationdata.shape.square"
                : "gui.stationdata.shape.circle");
    }

    private static int parseHexColor(String raw, int fallback) {
        if (raw == null) return fallback & 0xFFFFFF;
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1);
        else if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.length() == 6) {
            try {
                return Integer.parseInt(s, 16) & 0xFFFFFF;
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback & 0xFFFFFF;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        final int cx = this.width / 2;
        final int panelW = Math.min(480, this.width - 16);
        final int left = cx - panelW / 2;
        final int top = 26;
        final int contentTop = top + 28;

        g.drawCenteredString(this.font, this.title.getString() + " (ID: " + station.id + ")", cx, 9, 0xFFFFFF);

        if (activeTab == TAB_BASIC) {
            final int colGap = 12;
            final int halfW = (panelW - colGap) / 2;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.ja"), left, contentTop + 5, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.en"), left + halfW + colGap, contentTop + 5, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.zh"), left, contentTop + 31, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.ko"), left + halfW + colGap, contentTop + 31, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.ruby"), left, contentTop + 57, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.interchange"), left + halfW + colGap, contentTop + 57, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.color_hex"), left, contentTop + 83, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.zone"), left + halfW + colGap, contentTop + 83, 0xDDDDDD);

            final int swatchColor = 0xFF000000 | parseHexColor(valColorHex, station.color);
            final int swatchX = left + halfW - 22;
            g.fill(swatchX - 1, contentTop + 77, swatchX + 21, contentTop + 97, 0xFFFFFFFF);
            g.fill(swatchX, contentTop + 78, swatchX + 20, contentTop + 96, swatchColor);
        } else if (activeTab == TAB_NUMBERINGS) {
            final int lineW = 90;
            final int preW = 36;
            final int numW = 36;
            final int shapeW = 50;
            final int delW = 20;
            final int colW = Math.max(90, panelW - lineW - preW - numW - shapeW - delW - 20) / 3;
            int x = left;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.line"), x, contentTop + 22, 0xCCCCCC); x += lineW + 3;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.prefix"), x, contentTop + 22, 0xCCCCCC); x += preW + 3;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.number"), x, contentTop + 22, 0xCCCCCC); x += numW + 3;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.shape"), x, contentTop + 22, 0xCCCCCC); x += shapeW + 3;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.ring_color"), x, contentTop + 22, 0xCCCCCC); x += colW + 3;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.bg_color"), x, contentTop + 22, 0xCCCCCC); x += colW + 3;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.text_color"), x, contentTop + 22, 0xCCCCCC);
        } else {
            g.drawString(this.font, Component.translatable("gui.stationdata.label.area_count", editAreas.size()), left + 236, contentTop + 5, 0x99E6FF);
            int x = left;
            g.drawString(this.font, "x1", x, contentTop + 22, 0xCCCCCC); x += 48;
            g.drawString(this.font, "y1", x, contentTop + 22, 0xCCCCCC); x += 36;
            g.drawString(this.font, "z1", x, contentTop + 22, 0xCCCCCC); x += 50;
            g.drawString(this.font, "x2", x, contentTop + 22, 0xCCCCCC); x += 48;
            g.drawString(this.font, "y2", x, contentTop + 22, 0xCCCCCC); x += 36;
            g.drawString(this.font, "z2", x, contentTop + 22, 0xCCCCCC);
        }

        if (!statusMessage.isEmpty()) {
            g.drawCenteredString(this.font, statusMessage, cx, this.height - 40, 0xFF5555);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(dashboardScreen);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
