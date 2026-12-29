package com.stationdata.client.screen;

import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import mtr.client.ClientData;
import mtr.data.Route;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * In-game editor for {@code lines.json}: create, rename, edit, and delete line groups
 * and bind arbitrary MTR {@link Route} IDs (across multiple train types) to one {@code lineKey}.
 */
public final class LineManagerScreen extends Screen {

    private static final String SHAPE_CIRCLE = "circle";
    private static final String SHAPE_SQUARE = "square";
    private static final int LINES_PER_PAGE = 7;
    private static final int ROUTES_PER_PAGE = 4;

    private final Screen parent;

    // Local working copy of lines (keyed by lineKey)
    private final Map<String, LineRecord> workingLines = new LinkedHashMap<>();
    private final List<Route> allClientRoutes = new ArrayList<>();
    private final List<Route> filteredRoutes = new ArrayList<>();

    private int linePage = 0;
    private int routePage = 0;
    private String selectedOldKey = ""; // "" when creating a brand-new unsaved line

    // Active form fields
    private String valLineKey = "";
    private String valSymbol = "";
    private String valJa = "";
    private String valEn = "";
    private String valZh = "";
    private String valKo = "";
    private String valShape = SHAPE_CIRCLE;
    private String valRingColor = "";
    private String valBgColor = "";
    private String valTextColor = "";
    private final Set<Long> selectedRouteIds = new LinkedHashSet<>();
    private Map<String, Object> preservedExtensions = Collections.emptyMap();

    private String routeSearch = "";
    private String statusMessage = "";
    private boolean statusIsError = false;

    // Dynamic widgets for flicker-free route search & pagination
    private final List<Button> routeRowButtons = new ArrayList<>();
    private Button routePrevBtn;
    private Button routeNextBtn;
    private Button deleteBtn;

    public LineManagerScreen(Screen parent) {
        super(Component.translatable("gui.stationdata.lines.title"));
        this.parent = parent;

        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        workingLines.putAll(snap.lines);

        try {
            allClientRoutes.addAll(ClientData.ROUTES);
            allClientRoutes.sort(Comparator.comparing(r -> (r.name == null ? "" : r.name) + "|" + r.id));
        } catch (Throwable ignored) {
        }

        if (!workingLines.isEmpty()) {
            loadLineIntoForm(workingLines.keySet().iterator().next());
        } else {
            startNewLine();
        }
        rebuildFilteredRoutes();
    }

    private void loadLineIntoForm(String lineKey) {
        final LineRecord rec = workingLines.get(lineKey);
        if (rec == null) {
            startNewLine();
            return;
        }
        this.selectedOldKey = rec.lineKey;
        this.valLineKey = rec.lineKey;
        this.valSymbol = rec.symbol;
        this.valJa = rec.names.ja;
        this.valEn = rec.names.en;
        this.valZh = rec.names.zh;
        this.valKo = rec.names.ko;
        this.valShape = normalizeShape(rec.shape);
        this.valRingColor = rec.ringColor;
        this.valBgColor = rec.bgColor;
        this.valTextColor = rec.textColor;
        this.selectedRouteIds.clear();
        this.selectedRouteIds.addAll(rec.routeIds);
        this.preservedExtensions = rec.extensions;
        this.statusMessage = "";
        this.statusIsError = false;
    }

    private void startNewLine() {
        this.selectedOldKey = "";
        this.valLineKey = "";
        this.valSymbol = "";
        this.valJa = "";
        this.valEn = "";
        this.valZh = "";
        this.valKo = "";
        this.valShape = SHAPE_CIRCLE;
        this.valRingColor = "";
        this.valBgColor = "#FFFFFF";
        this.valTextColor = "";
        this.selectedRouteIds.clear();
        this.preservedExtensions = Collections.emptyMap();
        this.statusMessage = "";
        this.statusIsError = false;
    }

    private void rebuildFilteredRoutes() {
        filteredRoutes.clear();
        final String q = routeSearch == null ? "" : routeSearch.trim().toLowerCase(Locale.ROOT);
        for (Route r : allClientRoutes) {
            if (r == null) continue;
            if (q.isEmpty()) {
                filteredRoutes.add(r);
                continue;
            }
            final String name = r.name == null ? "" : r.name.toLowerCase(Locale.ROOT);
            final String num = r.lightRailRouteNumber == null ? "" : r.lightRailRouteNumber.toLowerCase(Locale.ROOT);
            final String idStr = String.valueOf(r.id);
            if (name.contains(q) || num.contains(q) || idStr.contains(q)) {
                filteredRoutes.add(r);
            }
        }
        final int maxPage = Math.max(0, (filteredRoutes.size() - 1) / ROUTES_PER_PAGE);
        if (routePage > maxPage) {
            routePage = maxPage;
        }
        if (routePage < 0) {
            routePage = 0;
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        routeRowButtons.clear();

        final int panelW = Math.min(500, this.width - 16);
        final int left = (this.width - panelW) / 2;
        final int top = 26;

        // Left sidebar: existing lines list
        final int listW = 128;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.new"), b -> {
            startNewLine();
            init();
        }).bounds(left, top, listW, 18).build());

        final List<String> keys = new ArrayList<>(workingLines.keySet());
        final int totalLinePages = Math.max(1, (keys.size() + LINES_PER_PAGE - 1) / LINES_PER_PAGE);
        if (linePage >= totalLinePages) linePage = totalLinePages - 1;
        if (linePage < 0) linePage = 0;

        final int lStart = linePage * LINES_PER_PAGE;
        final int lEnd = Math.min(keys.size(), lStart + LINES_PER_PAGE);
        int ly = top + 22;
        for (int i = lStart; i < lEnd; i++) {
            final String k = keys.get(i);
            final LineRecord rec = workingLines.get(k);
            final String label = k + (rec.names.ja.isEmpty() ? "" : " " + rec.names.ja)
                    + " (" + rec.routeIds.size() + ")";
            final Button btn = addRenderableWidget(Button.builder(Component.literal(trimLabel(label, 18)), b -> {
                loadLineIntoForm(k);
                init();
            }).bounds(left, ly, listW, 18).build());
            btn.active = !k.equals(selectedOldKey);
            ly += 20;
        }

        if (totalLinePages > 1) {
            final int py = top + 22 + LINES_PER_PAGE * 20 + 2;
            final Button prevL = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                linePage = Math.max(0, linePage - 1);
                init();
            }).bounds(left, py, 24, 18).build());
            prevL.active = linePage > 0;

            final Button nextL = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                linePage = Math.min(totalLinePages - 1, linePage + 1);
                init();
            }).bounds(left + listW - 24, py, 24, 18).build());
            nextL.active = linePage < totalLinePages - 1;
        }

        // Right panel: form fields + route selector
        final int rx = left + listW + 10;
        final int rw = panelW - listW - 10;
        final int colGap = 8;
        final int halfW = (rw - colGap) / 2;
        final int labelW = 54;
        final int fieldW = Math.max(50, halfW - labelW);

        addBox(rx + labelW, top, fieldW, valLineKey, s -> valLineKey = s);
        addBox(rx + halfW + colGap + labelW, top, fieldW, valSymbol, s -> valSymbol = s);

        addBox(rx + labelW, top + 22, fieldW, valJa, s -> valJa = s);
        addBox(rx + halfW + colGap + labelW, top + 22, fieldW, valEn, s -> valEn = s);

        addBox(rx + labelW, top + 44, fieldW, valZh, s -> valZh = s);
        addBox(rx + halfW + colGap + labelW, top + 44, fieldW, valKo, s -> valKo = s);

        addRenderableWidget(Button.builder(shapeLabel(valShape), b -> {
            valShape = SHAPE_SQUARE.equals(valShape) ? SHAPE_CIRCLE : SHAPE_SQUARE;
            b.setMessage(shapeLabel(valShape));
        }).bounds(rx + labelW, top + 66, fieldW, 18).build());
        addBox(rx + halfW + colGap + labelW, top + 66, Math.max(36, fieldW - 22), valRingColor, s -> valRingColor = s);

        addBox(rx + labelW, top + 88, fieldW, valBgColor, s -> valBgColor = s);
        addBox(rx + halfW + colGap + labelW, top + 88, fieldW, valTextColor, s -> valTextColor = s);

        // MTR Route picker section
        final int routeSectionY = top + 114;
        final EditBox searchBox = addBox(rx + 46, routeSectionY, rw - 102, routeSearch, s -> {
            if (!s.equals(routeSearch)) {
                routeSearch = s;
                routePage = 0;
                rebuildFilteredRoutes();
                refreshRouteRowWidgets();
            }
        });
        searchBox.setHint(Component.translatable("gui.stationdata.lines.search_hint"));

        routePrevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            routePage = Math.max(0, routePage - 1);
            refreshRouteRowWidgets();
        }).bounds(rx + rw - 50, routeSectionY, 22, 18).build());

        routeNextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            final int total = Math.max(1, (filteredRoutes.size() + ROUTES_PER_PAGE - 1) / ROUTES_PER_PAGE);
            routePage = Math.min(total - 1, routePage + 1);
            refreshRouteRowWidgets();
        }).bounds(rx + rw - 24, routeSectionY, 22, 18).build());

        int rry = routeSectionY + 22;
        for (int slot = 0; slot < ROUTES_PER_PAGE; slot++) {
            final int slotIdx = slot;
            final Button rowBtn = addRenderableWidget(Button.builder(Component.empty(), b -> {
                final int dataIdx = routePage * ROUTES_PER_PAGE + slotIdx;
                if (dataIdx >= 0 && dataIdx < filteredRoutes.size()) {
                    final long rid = filteredRoutes.get(dataIdx).id;
                    if (selectedRouteIds.contains(rid)) {
                        selectedRouteIds.remove(rid);
                    } else {
                        selectedRouteIds.add(rid);
                    }
                    refreshRouteRowWidgets();
                }
            }).bounds(rx, rry, rw, 18).build());
            routeRowButtons.add(rowBtn);
            rry += 20;
        }
        refreshRouteRowWidgets();

        // Bottom bar: Save, Delete, Back
        final int bottomY = this.height - 26;
        final int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.save"), b -> saveCurrentLine())
                .bounds(cx - 134, bottomY, 84, 20).build());
        deleteBtn = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.delete"), b -> deleteCurrentLine())
                .bounds(cx - 42, bottomY, 84, 20).build());
        deleteBtn.active = !selectedOldKey.isEmpty() && workingLines.containsKey(selectedOldKey);
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.back"), b -> onClose())
                .bounds(cx + 50, bottomY, 84, 20).build());
    }

    private void refreshRouteRowWidgets() {
        final int totalPages = Math.max(1, (filteredRoutes.size() + ROUTES_PER_PAGE - 1) / ROUTES_PER_PAGE);
        if (routePrevBtn != null) routePrevBtn.active = routePage > 0;
        if (routeNextBtn != null) routeNextBtn.active = routePage < totalPages - 1;

        for (int slot = 0; slot < routeRowButtons.size(); slot++) {
            final Button btn = routeRowButtons.get(slot);
            final int dataIdx = routePage * ROUTES_PER_PAGE + slot;
            if (dataIdx >= 0 && dataIdx < filteredRoutes.size()) {
                final Route r = filteredRoutes.get(dataIdx);
                final boolean checked = selectedRouteIds.contains(r.id);
                final String rName = (r.name == null || r.name.isEmpty()) ? ("#" + r.id) : r.name.replace("|", " / ");
                final String rNum = (r.lightRailRouteNumber == null || r.lightRailRouteNumber.isEmpty())
                        ? ""
                        : " [" + r.lightRailRouteNumber.replace("|", "/") + "]";
                final String text = (checked ? "[✓] " : "[ ] ") + rName + rNum;
                btn.setMessage(Component.literal(trimLabel(text, 48)));
                btn.visible = true;
                btn.active = true;
            } else {
                btn.visible = false;
                btn.active = false;
            }
        }
    }

    private void saveCurrentLine() {
        final String key = valLineKey == null ? "" : valLineKey.trim();
        if (key.isEmpty()) {
            statusMessage = "Error: lineKey cannot be empty.";
            statusIsError = true;
            return;
        }
        if (StationNumbering.isDefaultKey(key)) {
            statusMessage = "Error: 'default' cannot be used as a lineKey.";
            statusIsError = true;
            return;
        }

        final LocalizedNames names = new LocalizedNames(valJa, valEn, valZh, valKo, "");
        final LineRecord record = new LineRecord(
                key,
                valSymbol,
                names,
                normalizeShape(valShape),
                valRingColor,
                valBgColor,
                valTextColor,
                selectedRouteIds,
                preservedExtensions
        );

        final String oldKey = selectedOldKey;
        if (!oldKey.isEmpty() && !oldKey.equals(key)) {
            workingLines.remove(oldKey);
        }
        workingLines.put(key, record);
        selectedOldKey = key;

        StationDataNetwork.sendSaveLineC2S(oldKey, record);
        statusMessage = "Saved line '" + key + "' (" + record.routeIds.size() + " route(s)).";
        statusIsError = false;
        init();
    }

    private void deleteCurrentLine() {
        if (selectedOldKey.isEmpty() || !workingLines.containsKey(selectedOldKey)) {
            return;
        }
        final String removed = selectedOldKey;
        workingLines.remove(removed);
        StationDataNetwork.sendDeleteLineC2S(removed);
        if (!workingLines.isEmpty()) {
            loadLineIntoForm(workingLines.keySet().iterator().next());
        } else {
            startNewLine();
        }
        statusMessage = "Deleted line '" + removed + "'.";
        statusIsError = false;
        init();
    }

    private EditBox addBox(int x, int y, int w, String initial, java.util.function.Consumer<String> onChange) {
        final EditBox box = new EditBox(this.font, x, y, w, 18, Component.empty());
        box.setMaxLength(128);
        box.setValue(initial == null ? "" : initial);
        box.setResponder(onChange);
        addRenderableWidget(box);
        return box;
    }

    private static String normalizeShape(String raw) {
        return raw != null && SHAPE_SQUARE.equalsIgnoreCase(raw.trim()) ? SHAPE_SQUARE : SHAPE_CIRCLE;
    }

    private static Component shapeLabel(String shape) {
        return Component.translatable(SHAPE_SQUARE.equals(normalizeShape(shape))
                ? "gui.stationdata.shape.square"
                : "gui.stationdata.shape.circle");
    }

    private static String trimLabel(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        return text.substring(0, Math.max(1, maxChars - 1)) + "…";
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

        final int panelW = Math.min(500, this.width - 16);
        final int left = (this.width - panelW) / 2;
        final int top = 26;
        final int listW = 128;
        final int rx = left + listW + 10;
        final int rw = panelW - listW - 10;
        final int colGap = 8;
        final int halfW = (rw - colGap) / 2;

        g.drawCenteredString(this.font, this.title, this.width / 2, 9, 0xFFFFFF);

        // Divider between left list and right editor
        g.fill(left + listW + 4, top, left + listW + 5, this.height - 34, 0x66FFFFFF);

        // Field labels
        g.drawString(this.font, "线路键", rx, top + 5, 0xDDDDDD);
        g.drawString(this.font, "符号", rx + halfW + colGap, top + 5, 0xDDDDDD);
        g.drawString(this.font, "日文(ja)", rx, top + 27, 0xDDDDDD);
        g.drawString(this.font, "英文(en)", rx + halfW + colGap, top + 27, 0xDDDDDD);
        g.drawString(this.font, "中文(zh)", rx, top + 49, 0xDDDDDD);
        g.drawString(this.font, "韩文(ko)", rx + halfW + colGap, top + 49, 0xDDDDDD);
        g.drawString(this.font, "形状", rx, top + 71, 0xDDDDDD);
        g.drawString(this.font, "边框色", rx + halfW + colGap, top + 71, 0xDDDDDD);
        g.drawString(this.font, "底色", rx, top + 93, 0xDDDDDD);
        g.drawString(this.font, "文字色", rx + halfW + colGap, top + 93, 0xDDDDDD);

        // Ring color preview swatch
        final int swatchX = rx + rw - 18;
        final int swatchColor = 0xFF000000 | parseHexColor(valRingColor, 0x4488CC);
        g.fill(swatchX - 1, top + 66, swatchX + 19, top + 84, 0xFFFFFFFF);
        g.fill(swatchX, top + 67, swatchX + 18, top + 83, swatchColor);

        // Route binding header
        final int routeSectionY = top + 114;
        g.drawString(this.font, "路线(" + selectedRouteIds.size() + ")", rx, routeSectionY + 5, 0x99E6FF);

        if (filteredRoutes.isEmpty()) {
            g.drawString(this.font, Component.translatable("gui.stationdata.lines.no_routes"), rx, routeSectionY + 26, 0xAAAAAA);
        }

        if (!statusMessage.isEmpty()) {
            g.drawCenteredString(this.font, statusMessage, this.width / 2, this.height - 40,
                    statusIsError ? 0xFF5555 : 0x66FF99);
        }

        super.render(g, mouseX, mouseY, partialTick);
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
