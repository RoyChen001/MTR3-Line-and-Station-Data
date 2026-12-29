package com.stationdata.client.screen;

import com.stationdata.StationDataClient;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unified Station Editor replacing MTR's {@link EditStationScreen}.
 *
 * Tabs:
 * - Basic: ja / en / zh / ko / ruby / interchangeGroup / color / zone (+ button for vanilla MTR Exits)
 * - Numberings: unlimited dynamic multi-line Numbering rows (e.g. JY-20, F-16; "default" rejected)
 * - Areas: unlimited multi-rectangle bounds (for L/T-shaped stations) with player coordinate fill
 */
public final class StationEditorScreen extends Screen {

    private static final int TAB_BASIC = 0;
    private static final int TAB_NUMBERINGS = 1;
    private static final int TAB_AREAS = 2;
    private static final int ROWS_PER_PAGE = 5;
    private static final String SHAPE_CIRCLE = "circle";
    private static final String SHAPE_SQUARE = "square";

    private static final class MutableNumbering {
        String lineKey;
        String numbering;
        String shape;
        String ringColor;
        String bgColor;

        MutableNumbering(String lineKey, String numbering, String shape, String ringColor, String bgColor) {
            this.lineKey = lineKey;
            this.numbering = numbering;
            this.shape = shape;
            this.ringColor = ringColor;
            this.bgColor = bgColor;
        }
    }

    private static final class MutableArea {
        String x1;
        String z1;
        String x2;
        String z2;

        MutableArea(int x1, int z1, int x2, int z2) {
            this.x1 = String.valueOf(x1);
            this.z1 = String.valueOf(z1);
            this.x2 = String.valueOf(x2);
            this.z2 = String.valueOf(z2);
        }
    }

    private final Station station;
    private final DashboardScreen dashboardScreen;

    private int activeTab = TAB_BASIC;
    private int numberingPage = 0;
    private int areaPage = 0;
    private String statusMessage = "";

    // Editable state persisted across tab switches
    private String valJa;
    private String valEn;
    private String valZh;
    private String valKo;
    private String valRuby;
    private String valGroup;
    private String valColorHex;
    private String valZone;
    private final String dimension;
    private final List<MutableNumbering> editNumberings = new ArrayList<>();
    private final List<MutableArea> editAreas = new ArrayList<>();

    // Active tab widgets
    private EditBox boxJa, boxEn, boxZh, boxKo, boxRuby, boxGroup, boxColor, boxZone;

    public StationEditorScreen(Station station, DashboardScreen dashboardScreen) {
        super(Component.translatable("gui.stationdata.editor.title"));
        this.station = station;
        this.dashboardScreen = dashboardScreen;

        final StationRecord existing = StationDataRuntime.lookupStation(station.id);
        final LocalizedNames names = existing != null
                ? existing.names
                : LocalizedNames.parseFromMtr(station.name);
        this.dimension = existing != null ? existing.dimension : "";
        this.valJa = names.ja;
        this.valEn = names.en;
        this.valZh = names.zh;
        this.valKo = names.ko;
        this.valRuby = names.ruby;
        this.valGroup = existing != null ? existing.interchangeGroup : "";
        this.valColorHex = String.format("#%06X", station.color & 0xFFFFFF);
        this.valZone = String.valueOf(station.zone);

        if (existing != null) {
            for (StationNumbering n : existing.numberings.values()) {
                editNumberings.add(new MutableNumbering(n.lineKey, n.numbering, normalizeShape(n.shape), n.ringColor, n.bgColor));
            }
            for (StationArea a : existing.areas) {
                editAreas.add(new MutableArea(a.minX, a.minZ, a.maxX, a.maxZ));
            }
        }
        if (editAreas.isEmpty() && AreaBase.nonNullCorners(station)) {
            editAreas.add(new MutableArea(
                    station.corner1.getA(), station.corner1.getB(),
                    station.corner2.getA(), station.corner2.getB()));
        }
    }

    @Override
    protected void init() {
        clearWidgets();

        final int cx = this.width / 2;
        final int panelW = Math.min(460, this.width - 24);
        final int left = cx - panelW / 2;
        final int top = 28;

        // Top tabs + Vanilla Exits button
        final int tabW = 92;
        final int gap = 4;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.basic"), b -> switchTab(TAB_BASIC))
                .bounds(left, top, tabW, 20).build()).active = (activeTab != TAB_BASIC);
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.numberings"), b -> switchTab(TAB_NUMBERINGS))
                .bounds(left + (tabW + gap), top, tabW + 14, 20).build()).active = (activeTab != TAB_NUMBERINGS);
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.areas"), b -> switchTab(TAB_AREAS))
                .bounds(left + (tabW + gap) * 2 + 14, top, tabW, 20).build()).active = (activeTab != TAB_AREAS);

        if (dashboardScreen != null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.tab.exits"), b -> openVanillaExits())
                    .bounds(left + panelW - 88, top, 88, 20).build());
        }

        final int contentTop = top + 30;
        if (activeTab == TAB_BASIC) {
            initBasicTab(left, contentTop, panelW);
        } else if (activeTab == TAB_NUMBERINGS) {
            initNumberingsTab(left, contentTop, panelW);
        } else {
            initAreasTab(left, contentTop, panelW);
        }

        // Bottom bar: Save & Cancel
        final int bottomY = this.height - 28;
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
        final int labelW = 72;
        final int fieldW = halfW - labelW;

        boxJa = addBox(left + labelW, y0, fieldW, valJa, s -> valJa = s);
        boxEn = addBox(left + halfW + colGap + labelW, y0, fieldW, valEn, s -> valEn = s);

        boxZh = addBox(left + labelW, y0 + 26, fieldW, valZh, s -> valZh = s);
        boxKo = addBox(left + halfW + colGap + labelW, y0 + 26, fieldW, valKo, s -> valKo = s);

        boxRuby = addBox(left + labelW, y0 + 52, fieldW, valRuby, s -> valRuby = s);
        boxGroup = addBox(left + halfW + colGap + labelW, y0 + 52, fieldW, valGroup, s -> valGroup = s);

        boxColor = addBox(left + labelW, y0 + 78, fieldW - 26, valColorHex, s -> valColorHex = s);
        boxZone = addBox(left + halfW + colGap + labelW, y0 + 78, fieldW, valZone, s -> valZone = s);
    }

    private void initNumberingsTab(int left, int y0, int panelW) {
        final int totalPages = Math.max(1, (editNumberings.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
        if (numberingPage >= totalPages) numberingPage = totalPages - 1;
        if (numberingPage < 0) numberingPage = 0;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.add"), b -> {
            editNumberings.add(new MutableNumbering("", "", SHAPE_CIRCLE, "", ""));
            numberingPage = Math.max(0, (editNumberings.size() - 1) / ROWS_PER_PAGE);
            init();
        }).bounds(left, y0, 72, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.open"), b ->
                Minecraft.getInstance().setScreen(new LineManagerScreen(this)))
                .bounds(left + 76, y0, 72, 18).build());

        if (totalPages > 1) {
            final Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                numberingPage = Math.max(0, numberingPage - 1);
                init();
            }).bounds(left + panelW - 72, y0, 22, 18).build());
            prev.active = numberingPage > 0;

            final Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                numberingPage = Math.min(totalPages - 1, numberingPage + 1);
                init();
            }).bounds(left + panelW - 22, y0, 22, 18).build());
            next.active = numberingPage < totalPages - 1;
        }

        final int start = numberingPage * ROWS_PER_PAGE;
        final int end = Math.min(editNumberings.size(), start + ROWS_PER_PAGE);
        int rowY = y0 + 36;
        for (int i = start; i < end; i++) {
            final int idx = i;
            final MutableNumbering item = editNumberings.get(idx);
            addBox(left, rowY, 54, item.lineKey, s -> item.lineKey = s);
            addBox(left + 58, rowY, 74, item.numbering, s -> item.numbering = s);
            addRenderableWidget(Button.builder(shapeLabel(item.shape), b -> {
                item.shape = SHAPE_SQUARE.equals(item.shape) ? SHAPE_CIRCLE : SHAPE_SQUARE;
                b.setMessage(shapeLabel(item.shape));
            }).bounds(left + 136, rowY, 64, 18).build());
            addBox(left + 204, rowY, 76, item.ringColor, s -> item.ringColor = s);
            addBox(left + 284, rowY, 76, item.bgColor, s -> item.bgColor = s);
            addRenderableWidget(Button.builder(Component.literal("X"), b -> {
                editNumberings.remove(idx);
                init();
            }).bounds(left + panelW - 24, rowY, 24, 18).build());
            rowY += 24;
        }
    }

    private void initAreasTab(int left, int y0, int panelW) {
        final int totalPages = Math.max(1, (editAreas.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
        if (areaPage >= totalPages) areaPage = totalPages - 1;
        if (areaPage < 0) areaPage = 0;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.add"), b -> {
            final int px = currentPlayerX();
            final int pz = currentPlayerZ();
            editAreas.add(new MutableArea(px - 16, pz - 16, px + 16, pz + 16));
            areaPage = Math.max(0, (editAreas.size() - 1) / ROWS_PER_PAGE);
            init();
        }).bounds(left, y0, 72, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.pick"), b -> openAreaMapPicker(-1))
                .bounds(left + 76, y0, 76, 18).build());

        if (totalPages > 1) {
            final Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                areaPage = Math.max(0, areaPage - 1);
                init();
            }).bounds(left + panelW - 72, y0, 22, 18).build());
            prev.active = areaPage > 0;

            final Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                areaPage = Math.min(totalPages - 1, areaPage + 1);
                init();
            }).bounds(left + panelW - 22, y0, 22, 18).build());
            next.active = areaPage < totalPages - 1;
        }

        final int start = areaPage * ROWS_PER_PAGE;
        final int end = Math.min(editAreas.size(), start + ROWS_PER_PAGE);
        int rowY = y0 + 36;
        for (int i = start; i < end; i++) {
            final int idx = i;
            final MutableArea item = editAreas.get(idx);
            addBox(left, rowY, 58, item.x1, s -> item.x1 = s);
            addBox(left + 62, rowY, 58, item.z1, s -> item.z1 = s);
            addBox(left + 126, rowY, 58, item.x2, s -> item.x2 = s);
            addBox(left + 188, rowY, 58, item.z2, s -> item.z2 = s);

            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.row_pick"), b -> openAreaMapPicker(idx))
                    .bounds(left + 252, rowY, 40, 18).build());

            addRenderableWidget(Button.builder(Component.literal("P1=我"), b -> {
                item.x1 = String.valueOf(currentPlayerX());
                item.z1 = String.valueOf(currentPlayerZ());
                init();
            }).bounds(left + 296, rowY, 46, 18).build());

            addRenderableWidget(Button.builder(Component.literal("P2=我"), b -> {
                item.x2 = String.valueOf(currentPlayerX());
                item.z2 = String.valueOf(currentPlayerZ());
                init();
            }).bounds(left + 346, rowY, 46, 18).build());

            addRenderableWidget(Button.builder(Component.literal("X"), b -> {
                editAreas.remove(idx);
                init();
            }).bounds(left + panelW - 24, rowY, 24, 18).build());
            rowY += 24;
        }
    }

    private void openAreaMapPicker(int replaceIndex) {
        final List<StationArea> parsed = new ArrayList<>(editAreas.size());
        int mappedReplaceIdx = -1;
        for (int i = 0; i < editAreas.size(); i++) {
            final MutableArea ma = editAreas.get(i);
            try {
                final int x1 = Integer.parseInt(ma.x1.trim());
                final int z1 = Integer.parseInt(ma.z1.trim());
                final int x2 = Integer.parseInt(ma.x2.trim());
                final int z2 = Integer.parseInt(ma.z2.trim());
                if (i == replaceIndex) {
                    mappedReplaceIdx = parsed.size();
                }
                parsed.add(new StationArea(x1, z1, x2, z2));
            } catch (NumberFormatException ignored) {
                if (i == replaceIndex) {
                    statusMessage = "Error: Invalid coordinates in selected row.";
                    return;
                }
            }
        }
        statusMessage = "";
        Minecraft.getInstance().setScreen(new StationAreaMapScreen(this, station, parsed, mappedReplaceIdx, updated -> {
            editAreas.clear();
            for (StationArea a : updated) {
                editAreas.add(new MutableArea(a.minX, a.minZ, a.maxX, a.maxZ));
            }
            if (replaceIndex < 0 && !editAreas.isEmpty()) {
                areaPage = Math.max(0, (editAreas.size() - 1) / ROWS_PER_PAGE);
            }
        }));
    }

    private EditBox addBox(int x, int y, int w, String initial, java.util.function.Consumer<String> onChange) {
        final EditBox box = new EditBox(this.font, x, y, w, 18, Component.empty());
        box.setMaxLength(128);
        box.setValue(initial == null ? "" : initial);
        box.setResponder(onChange);
        addRenderableWidget(box);
        return box;
    }

    private int currentPlayerX() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.blockPosition().getX() : 0;
    }

    private int currentPlayerZ() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.blockPosition().getZ() : 0;
    }

    private void openVanillaExits() {
        if (dashboardScreen == null) {
            return;
        }
        StationDataClient.allowVanillaEditStationScreenOnce();
        Minecraft.getInstance().setScreen(new EditStationScreen(station, dashboardScreen));
    }

    private void saveAndClose() {
        final Map<String, StationNumbering> numMap = new LinkedHashMap<>();
        for (MutableNumbering mn : editNumberings) {
            final String key = mn.lineKey == null ? "" : mn.lineKey.trim();
            final String num = mn.numbering == null ? "" : mn.numbering.trim();
            if (key.isEmpty() && num.isEmpty()) {
                continue;
            }
            if (StationNumbering.isDefaultKey(key)) {
                statusMessage = "Error: 'default' cannot have a Numbering.";
                return;
            }
            if (num.isEmpty()) {
                statusMessage = "Error: Numbering value is empty for lineKey '" + key + "'.";
                return;
            }
            numMap.put(key, new StationNumbering(key, num, normalizeShape(mn.shape), mn.ringColor, mn.bgColor, ""));
        }

        final List<StationArea> areaList = new ArrayList<>();
        for (MutableArea ma : editAreas) {
            try {
                final int x1 = Integer.parseInt(ma.x1.trim());
                final int z1 = Integer.parseInt(ma.z1.trim());
                final int x2 = Integer.parseInt(ma.x2.trim());
                final int z2 = Integer.parseInt(ma.z2.trim());
                areaList.add(new StationArea(x1, z1, x2, z2));
            } catch (NumberFormatException e) {
                statusMessage = "Error: Area coordinates must be valid integers.";
                return;
            }
        }

        final int parsedColor = parseHexColor(valColorHex, station.color);
        int parsedZone = station.zone;
        try {
            parsedZone = Integer.parseInt(valZone.trim());
        } catch (NumberFormatException ignored) {
        }

        final LocalizedNames names = new LocalizedNames(valJa, valEn, valZh, valKo, valRuby);
        final String mtrBilingual = names.toMtrBilingual();
        final StationRecord record = new StationRecord(
                station.id,
                dimension,
                mtrBilingual.isEmpty() ? station.name : mtrBilingual,
                names,
                valGroup,
                areaList,
                numMap
        );

        // Optimistic local update on MTR Station so returning to Dashboard shows changes immediately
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

        StationDataNetwork.sendSaveStationC2S(record, parsedColor, parsedZone);
        onClose();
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
        final int panelW = Math.min(460, this.width - 24);
        final int left = cx - panelW / 2;
        final int top = 28;
        final int contentTop = top + 30;

        g.drawCenteredString(this.font, this.title.getString() + " (ID: " + station.id + ")", cx, 10, 0xFFFFFF);

        if (activeTab == TAB_BASIC) {
            final int colGap = 12;
            final int halfW = (panelW - colGap) / 2;
            g.drawString(this.font, "日文 (ja)", left, contentTop + 5, 0xDDDDDD);
            g.drawString(this.font, "英文 (en)", left + halfW + colGap, contentTop + 5, 0xDDDDDD);
            g.drawString(this.font, "中文 (zh)", left, contentTop + 31, 0xDDDDDD);
            g.drawString(this.font, "韩文 (ko)", left + halfW + colGap, contentTop + 31, 0xDDDDDD);
            g.drawString(this.font, "假名 (ruby)", left, contentTop + 57, 0xDDDDDD);
            g.drawString(this.font, "换乘组", left + halfW + colGap, contentTop + 57, 0xDDDDDD);
            g.drawString(this.font, "颜色 (#Hex)", left, contentTop + 83, 0xDDDDDD);
            g.drawString(this.font, "计费区 Zone", left + halfW + colGap, contentTop + 83, 0xDDDDDD);

            // Color swatch preview
            final int swatchColor = 0xFF000000 | parseHexColor(valColorHex, station.color);
            final int swatchX = left + halfW - 22;
            g.fill(swatchX - 1, contentTop + 77, swatchX + 21, contentTop + 97, 0xFFFFFFFF);
            g.fill(swatchX, contentTop + 78, swatchX + 20, contentTop + 96, swatchColor);

            final LocalizedNames previewNames = new LocalizedNames(valJa, valEn, valZh, valKo, valRuby);
            g.drawString(this.font, "MTR 基础注入预览: " + previewNames.toMtrBilingual(), left, contentTop + 112, 0x99E6FF);
            g.drawString(this.font, Component.translatable("gui.stationdata.default_no_numbering"), left, contentTop + 128, 0xFFCC66);
        } else if (activeTab == TAB_NUMBERINGS) {
            g.drawString(this.font, Component.translatable("gui.stationdata.default_no_numbering"), left + 154, contentTop + 5, 0xFFCC66);
            g.drawString(this.font, "线路键", left, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "Numbering", left + 58, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "形状", left + 136, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "边框色", left + 204, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "底色", left + 284, contentTop + 23, 0xCCCCCC);
        } else {
            g.drawString(this.font, "共 " + editAreas.size() + " 个子矩形 (支持 L/T 形范围)", left + 158, contentTop + 5, 0x99E6FF);
            g.drawString(this.font, "x1", left, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "z1", left + 62, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "x2", left + 126, contentTop + 23, 0xCCCCCC);
            g.drawString(this.font, "z2", left + 188, contentTop + 23, 0xCCCCCC);
        }

        if (!statusMessage.isEmpty()) {
            g.drawCenteredString(this.font, statusMessage, cx, this.height - 44, 0xFF5555);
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
