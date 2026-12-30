package com.stationdata.client.screen;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;
import mtr.client.ClientData;
import mtr.data.AreaBase;
import mtr.data.Station;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Searchable multi-select screen for choosing connected interchange stations.
 * Automatically ranks overlapping/adjacent stations and nearest stations at the top,
 * and offers a direct button to pick stations visually on the MTR map.
 */
public final class StationConnectScreen extends Screen {

    private static final class Candidate {
        final long stationId;
        final String name;
        final boolean adjacent;
        final int distance; // -1 if unknown
        final String searchLower;

        Candidate(long stationId, String name, boolean adjacent, int distance, String searchExtra) {
            this.stationId = stationId;
            this.name = name;
            this.adjacent = adjacent;
            this.distance = distance;
            this.searchLower = (name + " " + searchExtra + " " + stationId).toLowerCase(Locale.ROOT);
        }
    }

    private final Screen parent;
    private final Station currentStation;
    private final List<StationArea> currentAreas;
    private final Set<Long> selectedIds = new LinkedHashSet<>();
    private final Consumer<Set<Long>> onConfirm;

    private final List<Candidate> allCandidates = new ArrayList<>();
    private final List<Candidate> filteredCandidates = new ArrayList<>();

    private String search = "";
    private int page = 0;
    private int itemsPerPage = 12;

    private final List<Button> gridButtons = new ArrayList<>();
    private Button prevBtn;
    private Button nextBtn;

    public StationConnectScreen(Screen parent,
                                Station currentStation,
                                List<StationArea> currentAreas,
                                Set<Long> initialConnected,
                                Consumer<Set<Long>> onConfirm) {
        super(Component.translatable("gui.stationdata.connect.title"));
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
        loadCandidates();
        rebuildFiltered();
    }

    private void loadCandidates() {
        allCandidates.clear();
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        final StationArea myBounds = resolveBounds(currentStation, currentAreas);
        final double myCx = myBounds != null ? (myBounds.minX + myBounds.maxX) * 0.5 : Double.NaN;
        final double myCz = myBounds != null ? (myBounds.minZ + myBounds.maxZ) * 0.5 : Double.NaN;

        try {
            for (Station st : ClientData.STATIONS) {
                if (st == null || st.id == 0L) continue;
                if (currentStation != null && st.id == currentStation.id) continue;

                final StationRecord rec = snap.station(st.id);
                final List<StationArea> otherAreas = resolveAreas(st, rec);
                final boolean adjacent = isAdjacentOrOverlapping(currentAreas, myBounds, otherAreas);

                int dist = -1;
                final StationArea otherBounds = StationArea.enclosing(otherAreas);
                if (!Double.isNaN(myCx) && otherBounds != null) {
                    final double ox = (otherBounds.minX + otherBounds.maxX) * 0.5;
                    final double oz = (otherBounds.minZ + otherBounds.maxZ) * 0.5;
                    dist = (int) Math.round(Math.hypot(ox - myCx, oz - myCz));
                }

                final String displayName = LineMapPickerScreen.formatStationName(st.id);
                final String extra = st.name == null ? "" : st.name.replace("|", " ");
                allCandidates.add(new Candidate(st.id, displayName, adjacent, dist, extra));
            }
        } catch (Throwable ignored) {
        }

        // Rank: selected first -> overlapping/adjacent -> closest distance -> alphabetical
        allCandidates.sort(Comparator
                .comparing((Candidate c) -> !selectedIds.contains(c.stationId))
                .thenComparing(c -> !c.adjacent)
                .thenComparingInt(c -> c.distance < 0 ? Integer.MAX_VALUE : c.distance)
                .thenComparing(c -> c.name));
    }

    private static List<StationArea> resolveAreas(Station st, StationRecord rec) {
        if (rec != null && !rec.areas.isEmpty()) {
            return rec.areas;
        }
        if (st != null && AreaBase.nonNullCorners(st)) {
            return List.of(new StationArea(st.corner1.getA(), st.corner1.getB(), st.corner2.getA(), st.corner2.getB()));
        }
        return List.of();
    }

    private static StationArea resolveBounds(Station st, List<StationArea> areas) {
        if (areas != null && !areas.isEmpty()) {
            return StationArea.enclosing(areas);
        }
        if (st != null && AreaBase.nonNullCorners(st)) {
            return new StationArea(st.corner1.getA(), st.corner1.getB(), st.corner2.getA(), st.corner2.getB());
        }
        return null;
    }

    private static boolean isAdjacentOrOverlapping(List<StationArea> myAreas, StationArea myBounds, List<StationArea> otherAreas) {
        if (otherAreas == null || otherAreas.isEmpty()) return false;
        final List<StationArea> src = (myAreas != null && !myAreas.isEmpty())
                ? myAreas
                : (myBounds != null ? List.of(myBounds) : List.of());
        // Consider overlapping or within 8 blocks margin as adjacent interchange candidates
        final int margin = 8;
        for (StationArea a : src) {
            final StationArea expanded = new StationArea(a.minX - margin, a.minZ - margin, a.maxX + margin, a.maxZ + margin);
            for (StationArea b : otherAreas) {
                if (expanded.intersects(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void rebuildFiltered() {
        filteredCandidates.clear();
        final String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        for (Candidate c : allCandidates) {
            if (q.isEmpty() || c.searchLower.contains(q)) {
                filteredCandidates.add(c);
            }
        }
        final int maxPage = Math.max(0, (filteredCandidates.size() - 1) / Math.max(1, itemsPerPage));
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

        // Top toolbar: search + Map Pick + Clear + pagination
        final int mapW = 68;
        final int clearW = 42;
        final int navW = 48;
        final int searchW = Math.max(80, panelW - mapW - clearW - navW - 14);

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
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.connect.map_pick"), b ->
                Minecraft.getInstance().setScreen(new StationConnectMapScreen(
                        this, currentStation, currentAreas, selectedIds, updated -> {
                    selectedIds.clear();
                    selectedIds.addAll(updated);
                    loadCandidates();
                    rebuildFiltered();
                }))).bounds(bx, top, mapW, 18).build());
        bx += mapW + 4;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.clear"), b -> {
            selectedIds.clear();
            refreshGridButtons();
        }).bounds(bx, top, clearW, 18).build());
        bx += clearW + 4;

        prevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            page = Math.max(0, page - 1);
            refreshGridButtons();
        }).bounds(bx, top, 22, 18).build());
        bx += 24;

        nextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            final int totalPages = Math.max(1, (filteredCandidates.size() + itemsPerPage - 1) / itemsPerPage);
            page = Math.min(totalPages - 1, page + 1);
            refreshGridButtons();
        }).bounds(bx, top, 22, 18).build());

        // 2-column grid of station checkboxes (dynamically sized)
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
                if (dataIdx >= 0 && dataIdx < filteredCandidates.size()) {
                    final long sid = filteredCandidates.get(dataIdx).stationId;
                    if (selectedIds.contains(sid)) selectedIds.remove(sid);
                    else selectedIds.add(sid);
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
                onConfirm.accept(new LinkedHashSet<>(selectedIds));
            }
            onClose();
        }).bounds(cx - 88, bottomY, 82, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.cancel"), b -> onClose())
                .bounds(cx + 6, bottomY, 82, 20).build());
    }

    private void refreshGridButtons() {
        final int totalPages = Math.max(1, (filteredCandidates.size() + itemsPerPage - 1) / itemsPerPage);
        if (prevBtn != null) prevBtn.active = page > 0;
        if (nextBtn != null) nextBtn.active = page < totalPages - 1;

        for (int slot = 0; slot < gridButtons.size(); slot++) {
            final Button btn = gridButtons.get(slot);
            final int dataIdx = page * itemsPerPage + slot;
            if (dataIdx >= 0 && dataIdx < filteredCandidates.size()) {
                final Candidate c = filteredCandidates.get(dataIdx);
                final boolean checked = selectedIds.contains(c.stationId);
                final String tag = c.adjacent ? Component.translatable("gui.stationdata.connect.adjacent_tag").getString() : "";
                final String dist = c.distance >= 0 ? (" (" + c.distance + "m)") : "";
                final String label = (checked ? "[✓] " : "[ ] ") + tag + c.name + dist;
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

        final String curName = currentStation != null ? LineMapPickerScreen.formatStationName(currentStation.id) : "";
        final String header = this.title.getString()
                + (curName.isEmpty() ? "" : (" - " + curName))
                + " (" + selectedIds.size() + ")";
        g.drawCenteredString(this.font, clipByWidth(header, this.width - 20), this.width / 2, 9, 0xFFFFFF);

        if (filteredCandidates.isEmpty()) {
            g.drawCenteredString(this.font, Component.translatable("gui.stationdata.line.stops.no_stations"),
                    this.width / 2, this.height / 2 - 6, 0xAAAAAA);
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
