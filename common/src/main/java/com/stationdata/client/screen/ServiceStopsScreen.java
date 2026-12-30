package com.stationdata.client.screen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Dedicated screen for choosing which stations along a line a given service/train-type stops at.
 */
public final class ServiceStopsScreen extends Screen {

    private static final class StopEntry {
        final int orderNum;
        final long stationId;
        final String name;
        final String searchLower;

        StopEntry(int orderNum, long stationId, String name) {
            this.orderNum = orderNum;
            this.stationId = stationId;
            this.name = name;
            this.searchLower = name.toLowerCase(Locale.ROOT) + " " + orderNum;
        }
    }

    private final Screen parent;
    private final String serviceTitle;
    private final List<StopEntry> allEntries = new ArrayList<>();
    private final List<StopEntry> filteredEntries = new ArrayList<>();
    private final Set<Long> selectedStationIds = new LinkedHashSet<>();
    private final Consumer<Set<Long>> onConfirm;

    private String search = "";
    private int page = 0;
    private int itemsPerPage = 12;

    private final List<Button> gridButtons = new ArrayList<>();
    private Button prevBtn;
    private Button nextBtn;

    public ServiceStopsScreen(Screen parent,
                              String serviceTitle,
                              List<Long> orderedStationIds,
                              Set<Long> initialSelected,
                              Consumer<Set<Long>> onConfirm) {
        super(Component.translatable("gui.stationdata.line.svc.stops_title"));
        this.parent = parent;
        this.serviceTitle = serviceTitle == null ? "" : serviceTitle;
        this.onConfirm = onConfirm;
        if (initialSelected != null) {
            this.selectedStationIds.addAll(initialSelected);
        }
        if (orderedStationIds != null) {
            int idx = 1;
            for (Long sid : orderedStationIds) {
                if (sid == null || sid == 0L) continue;
                allEntries.add(new StopEntry(idx++, sid, LineMapPickerScreen.formatStationName(sid)));
            }
        }
        rebuildFiltered();
    }

    private void rebuildFiltered() {
        filteredEntries.clear();
        final String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        for (StopEntry e : allEntries) {
            if (q.isEmpty() || e.searchLower.contains(q)) {
                filteredEntries.add(e);
            }
        }
        final int maxPage = Math.max(0, (filteredEntries.size() - 1) / Math.max(1, itemsPerPage));
        if (page > maxPage) page = maxPage;
        if (page < 0) page = 0;
    }

    @Override
    protected void init() {
        clearWidgets();
        gridButtons.clear();

        final int panelW = Math.min(480, this.width - 20);
        final int left = (this.width - panelW) / 2;
        final int top = 26;
        final int bottomY = this.height - 26;

        // Top toolbar: search + All / Invert / None + pagination
        final int rightBtnsW = 42 + 42 + 42 + 22 + 22 + 20;
        final int searchW = Math.max(80, panelW - rightBtnsW);
        final EditBox searchBox = new EditBox(this.font, left, top, searchW, 18, Component.empty());
        searchBox.setMaxLength(64);
        searchBox.setValue(search);
        searchBox.setHint(Component.translatable("gui.stationdata.line.stops.search_hint"));
        searchBox.setResponder(s -> {
            if (!s.equals(search)) {
                search = s;
                page = 0;
                rebuildFiltered();
                refreshGridButtons();
            }
        });
        addRenderableWidget(searchBox);

        int bx = left + searchW + 4;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.all_stop"), b -> {
            for (StopEntry e : allEntries) selectedStationIds.add(e.stationId);
            refreshGridButtons();
        }).bounds(bx, top, 42, 18).build());
        bx += 46;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.invert"), b -> {
            for (StopEntry e : allEntries) {
                if (selectedStationIds.contains(e.stationId)) selectedStationIds.remove(e.stationId);
                else selectedStationIds.add(e.stationId);
            }
            refreshGridButtons();
        }).bounds(bx, top, 42, 18).build());
        bx += 46;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.none_stop"), b -> {
            selectedStationIds.clear();
            refreshGridButtons();
        }).bounds(bx, top, 42, 18).build());
        bx += 46;

        prevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            page = Math.max(0, page - 1);
            refreshGridButtons();
        }).bounds(bx, top, 22, 18).build());
        bx += 26;

        nextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            final int totalPages = Math.max(1, (filteredEntries.size() + itemsPerPage - 1) / itemsPerPage);
            page = Math.min(totalPages - 1, page + 1);
            refreshGridButtons();
        }).bounds(bx, top, 22, 18).build());

        // 2-column grid of station stop toggle buttons (dynamically sized to height)
        final int gridTop = top + 24;
        final int rows = Math.max(1, (bottomY - 12 - gridTop) / 20);
        this.itemsPerPage = rows * 2;
        rebuildFiltered();

        final int colGap = 8;
        final int colW = (panelW - colGap) / 2;
        for (int slot = 0; slot < itemsPerPage; slot++) {
            final int slotIdx = slot;
            final int col = slot % 2;
            final int row = slot / 2;
            final int x = left + col * (colW + colGap);
            final int y = gridTop + row * 20;
            final Button btn = addRenderableWidget(Button.builder(Component.empty(), b -> {
                final int dataIdx = page * itemsPerPage + slotIdx;
                if (dataIdx >= 0 && dataIdx < filteredEntries.size()) {
                    final long sid = filteredEntries.get(dataIdx).stationId;
                    if (selectedStationIds.contains(sid)) selectedStationIds.remove(sid);
                    else selectedStationIds.add(sid);
                    refreshGridButtons();
                }
            }).bounds(x, y, colW, 18).build());
            gridButtons.add(btn);
        }
        refreshGridButtons();

        // Bottom bar: Confirm & Cancel
        final int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.confirm"), b -> {
            if (onConfirm != null) {
                onConfirm.accept(new LinkedHashSet<>(selectedStationIds));
            }
            onClose();
        }).bounds(cx - 88, bottomY, 82, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.cancel"), b -> onClose())
                .bounds(cx + 6, bottomY, 82, 20).build());
    }

    private void refreshGridButtons() {
        final int totalPages = Math.max(1, (filteredEntries.size() + itemsPerPage - 1) / itemsPerPage);
        if (prevBtn != null) prevBtn.active = page > 0;
        if (nextBtn != null) nextBtn.active = page < totalPages - 1;

        for (int slot = 0; slot < gridButtons.size(); slot++) {
            final Button btn = gridButtons.get(slot);
            final int dataIdx = page * itemsPerPage + slot;
            if (dataIdx >= 0 && dataIdx < filteredEntries.size()) {
                final StopEntry e = filteredEntries.get(dataIdx);
                final boolean calls = selectedStationIds.contains(e.stationId);
                final String label = Component.translatable(calls ? "gui.stationdata.stop.calls" : "gui.stationdata.stop.pass").getString()
                        + e.orderNum + ". " + e.name;
                btn.setMessage(Component.literal(clipByWidth(label, btn.getWidth() - 10)));
                btn.visible = true;
                btn.active = true;
            } else {
                btn.visible = false;
                btn.active = false;
            }
        }
    }

    private String clipByWidth(String text, int maxPx) {
        if (text == null || text.isEmpty() || maxPx <= 8) return "";
        if (this.font.width(text) <= maxPx) return text;
        final int ellW = this.font.width("…");
        return this.font.plainSubstrByWidth(text, Math.max(4, maxPx - ellW)) + "…";
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        final int count = countSelectedInAll();
        final String header = this.title.getString()
                + (serviceTitle.isEmpty() ? "" : (" - " + serviceTitle))
                + " (" + count + "/" + allEntries.size() + ")";
        g.drawCenteredString(this.font, clipByWidth(header, this.width - 20), this.width / 2, 9, 0xFFFFFF);

        if (allEntries.isEmpty()) {
            g.drawCenteredString(this.font, Component.translatable("gui.stationdata.line.svc.need_stops"),
                    this.width / 2, this.height / 2 - 6, 0xAAAAAA);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private int countSelectedInAll() {
        int c = 0;
        for (StopEntry e : allEntries) {
            if (selectedStationIds.contains(e.stationId)) c++;
        }
        return c;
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
