package com.stationdata.client.screen;

import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.LineStop;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import mtr.client.ClientData;
import mtr.data.Platform;
import mtr.data.Route;
import mtr.data.RouteType;
import mtr.data.Station;
import mtr.data.TransportMode;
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
import java.util.TreeMap;

/**
 * Line-first editor opened from MTR Dashboard's Routes tab ("编辑线路") or {@code /stationdata lines}.
 *
 * <ul>
 *   <li>Tab 1 (基本信息): single Numbering code (merged symbol+numbering), 4-language names (any 1+ language valid),
 *       circle/square badge, colors, transportMode.</li>
 *   <li>Tab 2 (线路车站与站台): 3-column station-first layout — Col 1: ordered stations (list/map pick);
 *       Col 2: Down default platform + flexible per-car-count platform overrides (0 rows by default);
 *       Col 3: Up default platform + flexible per-car-count platform overrides.</li>
 *   <li>Tab 3 (种别与停靠): 4-language service names, direction (BOTH/DOWN/UP), optional car counts (e.g. "6,8,10,12"),
 *       MTR flags, and dynamically sized station stop checklist. Internal mtrRouteIds are never shown.</li>
 * </ul>
 */
public final class LineEditorScreen extends Screen {

    private static final String SHAPE_CIRCLE = "circle";
    private static final String SHAPE_SQUARE = "square";

    private static final int TAB_BASIC = 0;
    private static final int TAB_STOPS = 1;
    private static final int TAB_SERVICES = 2;

    private static final class MutableCarOverride {
        String carCountText;
        long platformId;

        MutableCarOverride(String carCountText, long platformId) {
            this.carCountText = carCountText;
            this.platformId = platformId;
        }
    }

    private static final class MutableStop {
        long stationId;
        long downPlatformId;
        long upPlatformId;
        boolean canTerminate;
        final List<MutableCarOverride> downByCars = new ArrayList<>();
        final List<MutableCarOverride> upByCars = new ArrayList<>();

        MutableStop(LineStop src) {
            this.stationId = src.stationId;
            this.downPlatformId = src.downPlatformId;
            this.upPlatformId = src.upPlatformId;
            this.canTerminate = src.canTerminate;
            for (Map.Entry<Integer, Long> e : src.downByCars.entrySet()) {
                this.downByCars.add(new MutableCarOverride(String.valueOf(e.getKey()), e.getValue()));
            }
            for (Map.Entry<Integer, Long> e : src.upByCars.entrySet()) {
                this.upByCars.add(new MutableCarOverride(String.valueOf(e.getKey()), e.getValue()));
            }
        }

        MutableStop(long stationId, long downPlatformId, long upPlatformId) {
            this.stationId = stationId;
            this.downPlatformId = downPlatformId;
            this.upPlatformId = upPlatformId;
        }

        LineStop toImmutable() {
            final Map<Integer, Long> downMap = new TreeMap<>();
            for (MutableCarOverride ov : downByCars) {
                final int c = parsePositiveInt(ov.carCountText);
                if (c > 0 && ov.platformId != 0L) {
                    downMap.put(c, ov.platformId);
                }
            }
            final Map<Integer, Long> upMap = new TreeMap<>();
            for (MutableCarOverride ov : upByCars) {
                final int c = parsePositiveInt(ov.carCountText);
                if (c > 0 && ov.platformId != 0L) {
                    upMap.put(c, ov.platformId);
                }
            }
            return new LineStop(stationId, downPlatformId, upPlatformId, downMap, upMap, canTerminate);
        }
    }

    private static final class MutableService {
        String id;
        String nameJa;
        String nameEn;
        String nameZh;
        String nameKo;
        String routeNameOverride;
        String color;
        String directionMode;
        String carCountsText;
        final Set<Long> stopStationIds = new LinkedHashSet<>();
        String routeType;
        boolean isLightRailRoute;
        boolean isHidden;
        boolean disableNextStationAnnouncements;
        String circularState;
        final Map<String, Long> mtrRouteIds = new LinkedHashMap<>(); // Internal only; never shown in UI

        MutableService(LineService src) {
            this.id = src.id;
            this.nameJa = src.names.ja;
            this.nameEn = src.names.en;
            this.nameZh = src.names.zh;
            this.nameKo = src.names.ko;
            this.routeNameOverride = src.routeNameOverride;
            this.color = src.color;
            this.directionMode = src.directionMode;
            this.carCountsText = formatCarCounts(src.carCounts);
            this.stopStationIds.addAll(src.stopStationIds);
            this.routeType = src.routeType;
            this.isLightRailRoute = src.isLightRailRoute;
            this.isHidden = src.isHidden;
            this.disableNextStationAnnouncements = src.disableNextStationAnnouncements;
            this.circularState = src.circularState;
            this.mtrRouteIds.putAll(src.mtrRouteIds);
        }

        MutableService(String ja, String en, List<MutableStop> allStops) {
            this.id = LineService.newServiceId();
            this.nameJa = ja;
            this.nameEn = en;
            this.nameZh = "";
            this.nameKo = "";
            this.routeNameOverride = "";
            this.color = "";
            this.directionMode = LineService.DIR_BOTH;
            this.carCountsText = "";
            if (allStops != null) {
                for (MutableStop s : allStops) {
                    if (s.stationId != 0L) {
                        this.stopStationIds.add(s.stationId);
                    }
                }
            }
            this.routeType = RouteType.NORMAL.name();
            this.isLightRailRoute = true;
            this.isHidden = false;
            this.disableNextStationAnnouncements = false;
            this.circularState = Route.CircularState.NONE.name();
        }

        String displayTitle() {
            final LocalizedNames ln = new LocalizedNames(nameJa, nameEn, nameZh, nameKo, "");
            final String p = ln.primaryDisplay();
            return p.isEmpty() ? Component.translatable("gui.stationdata.label.unnamed_service").getString() : p;
        }

        LineService toImmutable(List<MutableStop> mainStops) {
            final List<Long> ordered = new ArrayList<>();
            if (mainStops != null && !mainStops.isEmpty()) {
                for (MutableStop s : mainStops) {
                    if (s.stationId != 0L && stopStationIds.contains(s.stationId)) {
                        ordered.add(s.stationId);
                    }
                }
            } else {
                ordered.addAll(stopStationIds);
            }
            return new LineService(
                    id,
                    new LocalizedNames(nameJa, nameEn, nameZh, nameKo, ""),
                    "",
                    color,
                    directionMode,
                    parseCarCounts(carCountsText),
                    ordered,
                    routeType,
                    isLightRailRoute,
                    isHidden,
                    disableNextStationAnnouncements,
                    circularState,
                    mtrRouteIds
            );
        }
    }

    private static final class StationCandidate {
        final long stationId;
        final String label;
        final String searchLower;

        StationCandidate(long stationId, String label, String searchExtra) {
            this.stationId = stationId;
            this.label = label;
            this.searchLower = (label + " " + searchExtra + " " + stationId).toLowerCase(Locale.ROOT);
        }
    }

    private final Screen parent;
    private final Map<String, LineRecord> workingLines = new LinkedHashMap<>();
    private final List<StationCandidate> allStations = new ArrayList<>();
    private final List<StationCandidate> filteredStations = new ArrayList<>();

    private int activeTab = TAB_BASIC;
    private int linePage = 0;
    private int linesPerPage = 7;

    // Tab 2 (3-column station & platform state)
    private int stopPage = 0;
    private int stopsPerPage = 6;
    private int selectedStopIdx = 0;
    private int downCarPage = 0;
    private int upCarPage = 0;
    private int carRowsPerPage = 3;
    private boolean showStationPicker = false;
    private String stationSearch = "";
    private int pickerPage = 0;
    private int pickerRows = 4;

    // Tab 3 (services list + detail state)
    private int selectedServiceIdx = 0;
    private int svcListPage = 0;
    private int svcListPerPage = 6;

    // Track latest snapshot version so server-assigned mtrRouteIds sync back into open editor
    private long lastSyncedSnapshotVersion = -1L;

    // Active line form fields
    private String selectedLineId = "";
    private String valNumbering = "";
    private String valJa = "";
    private String valEn = "";
    private String valZh = "";
    private String valKo = "";
    private String valShape = SHAPE_CIRCLE;
    private String valRingColor = "";
    private String valBgColor = "#FFFFFF";
    private String valTextColor = "";
    private String valTransportMode = TransportMode.TRAIN.name();
    private final List<MutableStop> editStops = new ArrayList<>();
    private final List<MutableService> editServices = new ArrayList<>();
    private Set<Long> preservedRouteIds = new LinkedHashSet<>();
    private Map<String, Object> preservedExtensions = Collections.emptyMap();

    private String statusMessage = "";
    private boolean statusIsError = false;

    // Dynamic widgets for flicker-free station search
    private final List<Button> pickerRowButtons = new ArrayList<>();
    private Button pickerPrevBtn;
    private Button pickerNextBtn;

    // Cached layout metrics for render()
    private int cachedCol1X, cachedCol1W, cachedCol2X, cachedCol2W, cachedCol3X, cachedCol3W;
    private int cachedSvcListX, cachedSvcListW, cachedSvcFormX, cachedSvcFormW;

    public LineEditorScreen(Screen parent) {
        this(parent, false);
    }

    public LineEditorScreen(Screen parent, boolean createNew) {
        super(Component.translatable("gui.stationdata.lines.title"));
        this.parent = parent;

        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        this.lastSyncedSnapshotVersion = snap.version;
        workingLines.putAll(snap.lines);

        loadClientStations();

        if (!createNew && !workingLines.isEmpty()) {
            loadLineIntoForm(workingLines.keySet().iterator().next());
        } else {
            startNewLine();
        }
    }

    private void loadClientStations() {
        allStations.clear();
        try {
            for (Station st : ClientData.STATIONS) {
                if (st == null || st.id == 0L) continue;
                final String name = LineMapPickerScreen.formatStationName(st.id);
                final String raw = st.name == null ? "" : st.name.replace("|", " ");
                allStations.add(new StationCandidate(st.id, name, raw));
            }
            allStations.sort(Comparator.comparing(c -> c.label));
        } catch (Throwable ignored) {
        }
        rebuildFilteredStations();
    }

    private void rebuildFilteredStations() {
        filteredStations.clear();
        final String q = stationSearch == null ? "" : stationSearch.trim().toLowerCase(Locale.ROOT);
        for (StationCandidate c : allStations) {
            if (q.isEmpty() || c.searchLower.contains(q)) {
                filteredStations.add(c);
            }
        }
        final int maxPage = Math.max(0, (filteredStations.size() - 1) / Math.max(1, pickerRows));
        if (pickerPage > maxPage) pickerPage = maxPage;
        if (pickerPage < 0) pickerPage = 0;
    }

    private List<Platform> platformsForStation(long stationId) {
        final List<Platform> out = new ArrayList<>();
        if (stationId == 0L) {
            return out;
        }
        try {
            for (Platform p : ClientData.PLATFORMS) {
                if (p == null) continue;
                final Station owner = ClientData.DATA_CACHE.platformIdToStation.get(p.id);
                if (owner != null && owner.id == stationId) {
                    out.add(p);
                }
            }
            out.sort(Comparator
                    .comparingInt(LineMapPickerScreen::computePlatformLength)
                    .thenComparing(p -> p.name == null ? "" : p.name));
        } catch (Throwable ignored) {
        }
        return out;
    }

    private long nextPlatformId(long stationId, long currentId) {
        final List<Platform> list = platformsForStation(stationId);
        if (list.isEmpty()) {
            return 0L;
        }
        if (currentId == 0L) {
            return list.get(0).id;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == currentId) {
                return (i + 1 < list.size()) ? list.get(i + 1).id : 0L;
            }
        }
        return list.get(0).id;
    }

    private void loadLineIntoForm(String lineId) {
        final LineRecord rec = workingLines.get(lineId);
        if (rec == null) {
            startNewLine();
            return;
        }
        this.selectedLineId = rec.lineId;
        this.valNumbering = rec.numberingKey;
        this.valJa = rec.names.ja;
        this.valEn = rec.names.en;
        this.valZh = rec.names.zh;
        this.valKo = rec.names.ko;
        this.valShape = normalizeShape(rec.shape);
        this.valRingColor = rec.ringColor;
        this.valBgColor = rec.bgColor;
        this.valTextColor = rec.textColor;
        this.valTransportMode = rec.transportMode.isEmpty() ? TransportMode.TRAIN.name() : rec.transportMode;

        this.editStops.clear();
        for (LineStop st : rec.stops) {
            this.editStops.add(new MutableStop(st));
        }
        this.selectedStopIdx = 0;
        this.stopPage = 0;
        this.downCarPage = 0;
        this.upCarPage = 0;
        this.showStationPicker = false;

        this.editServices.clear();
        for (LineService svc : rec.services) {
            this.editServices.add(new MutableService(svc));
        }
        this.selectedServiceIdx = 0;
        this.svcListPage = 0;

        this.preservedRouteIds = new LinkedHashSet<>(rec.routeIds);
        this.preservedExtensions = rec.extensions;
        this.statusMessage = "";
        this.statusIsError = false;
    }

    private void startNewLine() {
        this.selectedLineId = "";
        this.valNumbering = "";
        this.valJa = "";
        this.valEn = "";
        this.valZh = "";
        this.valKo = "";
        this.valShape = SHAPE_CIRCLE;
        this.valRingColor = "";
        this.valBgColor = "#FFFFFF";
        this.valTextColor = "";
        this.valTransportMode = TransportMode.TRAIN.name();
        this.editStops.clear();
        this.editServices.clear();
        this.selectedStopIdx = 0;
        this.stopPage = 0;
        this.downCarPage = 0;
        this.upCarPage = 0;
        this.showStationPicker = false;
        this.selectedServiceIdx = 0;
        this.svcListPage = 0;
        this.preservedRouteIds = new LinkedHashSet<>();
        this.preservedExtensions = Collections.emptyMap();
        this.statusMessage = "";
        this.statusIsError = false;
    }

    @Override
    protected void init() {
        clearWidgets();
        pickerRowButtons.clear();

        final int panelW = Math.min(540, this.width - 12);
        final int left = (this.width - panelW) / 2;
        final int top = 24;
        final int bottomY = this.height - 24;
        final int listW = Math.min(118, Math.max(96, panelW / 5));

        this.linesPerPage = Math.max(1, (bottomY - 38 - (top + 22)) / 20);

        // Left sidebar: lines list
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.new"), b -> {
            startNewLine();
            init();
        }).bounds(left, top, listW, 18).build());

        final List<String> ids = new ArrayList<>(workingLines.keySet());
        final int totalLinePages = Math.max(1, (ids.size() + linesPerPage - 1) / linesPerPage);
        if (linePage >= totalLinePages) linePage = totalLinePages - 1;
        if (linePage < 0) linePage = 0;

        final int lStart = linePage * linesPerPage;
        final int lEnd = Math.min(ids.size(), lStart + linesPerPage);
        int ly = top + 22;
        for (int i = lStart; i < lEnd; i++) {
            final String id = ids.get(i);
            final LineRecord rec = workingLines.get(id);
            final String label = rec.displayLabel() + " (" + rec.services.size() + ")";
            final Button btn = addRenderableWidget(Button.builder(Component.literal(clipByWidth(label, listW - 10)), b -> {
                loadLineIntoForm(id);
                init();
            }).bounds(left, ly, listW, 18).build());
            btn.active = !id.equals(selectedLineId);
            ly += 20;
        }

        if (totalLinePages > 1) {
            final int py = bottomY - 40;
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

        // Right panel: 3 tabs
        final int rx = left + listW + 8;
        final int rw = panelW - listW - 8;
        final int tabW = (rw - 8) / 3;

        final Button tab0 = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.tab.basic"), b -> {
            activeTab = TAB_BASIC;
            init();
        }).bounds(rx, top, tabW, 18).build());
        tab0.active = activeTab != TAB_BASIC;

        final Button tab1 = addRenderableWidget(Button.builder(
                Component.literal(Component.translatable("gui.stationdata.line.tab.stops").getString() + " (" + editStops.size() + ")"),
                b -> {
                    activeTab = TAB_STOPS;
                    init();
                }).bounds(rx + tabW + 4, top, tabW, 18).build());
        tab1.active = activeTab != TAB_STOPS;

        final Button tab2 = addRenderableWidget(Button.builder(
                Component.literal(Component.translatable("gui.stationdata.line.tab.services").getString() + " (" + editServices.size() + ")"),
                b -> {
                    activeTab = TAB_SERVICES;
                    init();
                }).bounds(rx + (tabW + 4) * 2, top, tabW, 18).build());
        tab2.active = activeTab != TAB_SERVICES;

        final int contentTop = top + 22;
        final int contentBottom = bottomY - 16;

        if (activeTab == TAB_BASIC) {
            initBasicTab(rx, contentTop, rw);
        } else if (activeTab == TAB_STOPS) {
            initStopsTab(rx, contentTop, rw, contentBottom);
        } else {
            initServicesTab(rx, contentTop, rw, contentBottom);
        }

        // Bottom bar: Save & Sync to MTR, Diagram, Delete, Back
        final int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.save_sync"), b -> saveCurrentLine())
                .bounds(cx - 166, bottomY, 110, 20).build());
        final Button diagramBtn = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.dashboard.edit_diagrams"), b ->
                Minecraft.getInstance().setScreen(new DiagramEditorScreen(this, selectedLineId)))
                .bounds(cx - 52, bottomY, 76, 20).build());
        diagramBtn.active = !selectedLineId.isEmpty() && workingLines.containsKey(selectedLineId);
        final Button deleteBtn = addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.delete"), b -> deleteCurrentLine())
                .bounds(cx + 28, bottomY, 68, 20).build());
        deleteBtn.active = !selectedLineId.isEmpty() && workingLines.containsKey(selectedLineId);
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.back"), b -> onClose())
                .bounds(cx + 100, bottomY, 66, 20).build());
    }

    private void initBasicTab(int rx, int y0, int rw) {
        final int colGap = 8;
        final int halfW = (rw - colGap) / 2;
        final int labelW = 54;
        final int fieldW = Math.max(48, halfW - labelW);

        // Single merged "线路代号 (Numbering)" + transport mode on row 0
        addBox(rx + labelW, y0, fieldW, valNumbering, s -> valNumbering = s);
        addRenderableWidget(Button.builder(Component.literal(valTransportMode), b -> {
            valTransportMode = nextTransportMode(valTransportMode);
            b.setMessage(Component.literal(valTransportMode));
        }).bounds(rx + halfW + colGap + labelW, y0, fieldW, 18).build());

        // 4 languages (any 1+ allowed, Japanese not required)
        addBox(rx + labelW, y0 + 22, fieldW, valJa, s -> valJa = s);
        addBox(rx + halfW + colGap + labelW, y0 + 22, fieldW, valEn, s -> valEn = s);

        addBox(rx + labelW, y0 + 44, fieldW, valZh, s -> valZh = s);
        addBox(rx + halfW + colGap + labelW, y0 + 44, fieldW, valKo, s -> valKo = s);

        // Badge shape toggle + line color (with preview swatch)
        addRenderableWidget(Button.builder(shapeLabel(valShape), b -> {
            valShape = SHAPE_SQUARE.equals(valShape) ? SHAPE_CIRCLE : SHAPE_SQUARE;
            b.setMessage(shapeLabel(valShape));
        }).bounds(rx + labelW, y0 + 66, fieldW, 18).build());
        addBox(rx + halfW + colGap + labelW, y0 + 66, Math.max(36, fieldW - 22), valRingColor, s -> valRingColor = s);

        addBox(rx + labelW, y0 + 88, fieldW, valBgColor, s -> valBgColor = s);
        addBox(rx + halfW + colGap + labelW, y0 + 88, fieldW, valTextColor, s -> valTextColor = s);
    }

    private void initStopsTab(int rx, int y0, int rw, int contentBottom) {
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.stops.map_pick"), b -> {
            final TransportMode mode = parseTransportMode(valTransportMode);
            final List<LineStop> snapshotStops = new ArrayList<>(editStops.size());
            for (MutableStop ms : editStops) {
                snapshotStops.add(ms.toImmutable());
            }
            Minecraft.getInstance().setScreen(new LineMapPickerScreen(this, mode, snapshotStops, updated -> {
                editStops.clear();
                for (LineStop ls : updated) {
                    editStops.add(new MutableStop(ls));
                }
                if (selectedStopIdx >= editStops.size()) {
                    selectedStopIdx = Math.max(0, editStops.size() - 1);
                }
                for (MutableService svc : editServices) {
                    if (svc.stopStationIds.isEmpty()) {
                        for (MutableStop s : editStops) {
                            if (s.stationId != 0L) svc.stopStationIds.add(s.stationId);
                        }
                    }
                }
            }));
        }).bounds(rx, y0, 68, 18).build());

        addRenderableWidget(Button.builder(Component.translatable(
                showStationPicker ? "gui.stationdata.line.stops.hide_list" : "gui.stationdata.line.stops.list_pick"), b -> {
            showStationPicker = !showStationPicker;
            init();
        }).bounds(rx + 72, y0, 68, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.stops.reverse"), b -> {
            Collections.reverse(editStops);
            init();
        }).bounds(rx + 144, y0, 58, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.map.clear"), b -> {
            editStops.clear();
            selectedStopIdx = 0;
            stopPage = 0;
            init();
        }).bounds(rx + 206, y0, 44, 18).build());

        if (showStationPicker) {
            final int searchY = y0 + 22;
            this.pickerRows = Math.max(1, (contentBottom - (searchY + 22)) / 20);
            rebuildFilteredStations();

            final EditBox searchBox = addBox(rx, searchY, rw - 54, stationSearch, s -> {
                if (!s.equals(stationSearch)) {
                    stationSearch = s;
                    pickerPage = 0;
                    rebuildFilteredStations();
                    refreshPickerRowWidgets();
                }
            });
            searchBox.setHint(Component.translatable("gui.stationdata.line.stops.search_hint"));

            pickerPrevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                pickerPage = Math.max(0, pickerPage - 1);
                refreshPickerRowWidgets();
            }).bounds(rx + rw - 50, searchY, 22, 18).build());

            pickerNextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                final int total = Math.max(1, (filteredStations.size() + pickerRows - 1) / pickerRows);
                pickerPage = Math.min(total - 1, pickerPage + 1);
                refreshPickerRowWidgets();
            }).bounds(rx + rw - 24, searchY, 22, 18).build());

            int py = searchY + 22;
            for (int slot = 0; slot < pickerRows; slot++) {
                final int slotIdx = slot;
                final Button rowBtn = addRenderableWidget(Button.builder(Component.empty(), b -> {
                    final int dataIdx = pickerPage * pickerRows + slotIdx;
                    if (dataIdx >= 0 && dataIdx < filteredStations.size()) {
                        final StationCandidate cand = filteredStations.get(dataIdx);
                        final List<Platform> plats = platformsForStation(cand.stationId);
                        final long defDown = !plats.isEmpty() ? plats.get(0).id : 0L;
                        final long defUp = plats.size() > 1 ? plats.get(1).id : 0L;
                        editStops.add(new MutableStop(cand.stationId, defDown, defUp));
                        selectedStopIdx = editStops.size() - 1;
                        statusMessage = Component.translatable("gui.stationdata.status.station_added", cand.label, editStops.size()).getString();
                        statusIsError = false;
                    }
                }).bounds(rx, py, rw, 18).build());
                pickerRowButtons.add(rowBtn);
                py += 20;
            }
            refreshPickerRowWidgets();
            return;
        }

        // 3-column layout: Col 1 = Station order, Col 2 = Down platform + flexible car overrides, Col 3 = Up platform + overrides
        final int gap = 6;
        final int col1W = Math.max(112, (int) (rw * 0.36));
        final int remW = rw - col1W - gap * 2;
        final int col2W = Math.max(88, remW / 2);
        final int col3W = Math.max(88, remW - col2W);

        this.cachedCol1X = rx;
        this.cachedCol1W = col1W;
        this.cachedCol2X = rx + col1W + gap;
        this.cachedCol2W = col2W;
        this.cachedCol3X = cachedCol2X + col2W + gap;
        this.cachedCol3W = col3W;

        final int colTop = y0 + 24;
        final int listStartY = colTop + 14;
        this.stopsPerPage = Math.max(1, (contentBottom - listStartY - 20) / 20);

        if (selectedStopIdx >= editStops.size()) {
            selectedStopIdx = Math.max(0, editStops.size() - 1);
        }

        final int totalStopPages = Math.max(1, (editStops.size() + stopsPerPage - 1) / stopsPerPage);
        if (stopPage >= totalStopPages) stopPage = totalStopPages - 1;
        if (stopPage < 0) stopPage = 0;

        final int start = stopPage * stopsPerPage;
        final int end = Math.min(editStops.size(), start + stopsPerPage);
        int rowY = listStartY;
        final int btnGroupW = 64; // 16 * 4 for 终 ↑ ↓ ×
        final int nameBtnW = Math.max(36, col1W - btnGroupW - 2);
        for (int i = start; i < end; i++) {
            final int idx = i;
            final MutableStop ms = editStops.get(idx);
            final String title = (idx + 1) + ". " + LineMapPickerScreen.formatStationName(ms.stationId);
            final Button selectBtn = addRenderableWidget(Button.builder(
                    Component.literal(clipByWidth(title, nameBtnW - 6)),
                    b -> {
                        selectedStopIdx = idx;
                        downCarPage = 0;
                        upCarPage = 0;
                        init();
                    }).bounds(cachedCol1X, rowY, nameBtnW, 18).build());
            selectBtn.active = idx != selectedStopIdx;

            final boolean isEnd = (idx == 0 || idx == editStops.size() - 1);
            final Button termBtn = addRenderableWidget(Button.builder(
                    Component.literal(ms.canTerminate || isEnd ? "●" : "○"),
                    b -> {
                        ms.canTerminate = !ms.canTerminate;
                        b.setMessage(Component.literal(ms.canTerminate ? "●" : "○"));
                    }).bounds(cachedCol1X + col1W - 64, rowY, 16, 18).build());
            termBtn.active = !isEnd;

            final Button upB = addRenderableWidget(Button.builder(Component.literal("↑"), b -> {
                if (idx > 0) {
                    Collections.swap(editStops, idx, idx - 1);
                    if (selectedStopIdx == idx) selectedStopIdx = idx - 1;
                    init();
                }
            }).bounds(cachedCol1X + nameBtnW + 2, rowY, 15, 18).build());
            upB.active = idx > 0;

            final Button dnB = addRenderableWidget(Button.builder(Component.literal("↓"), b -> {
                if (idx + 1 < editStops.size()) {
                    Collections.swap(editStops, idx, idx + 1);
                    if (selectedStopIdx == idx) selectedStopIdx = idx + 1;
                    init();
                }
            }).bounds(cachedCol1X + nameBtnW + 18, rowY, 15, 18).build());
            dnB.active = idx + 1 < editStops.size();

            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                editStops.remove(idx);
                if (selectedStopIdx >= editStops.size()) {
                    selectedStopIdx = Math.max(0, editStops.size() - 1);
                }
                init();
            }).bounds(cachedCol1X + nameBtnW + 34, rowY, 15, 18).build());
            rowY += 20;
        }

        if (totalStopPages > 1) {
            final int py = contentBottom - 18;
            final Button pBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                stopPage = Math.max(0, stopPage - 1);
                init();
            }).bounds(cachedCol1X, py, 22, 18).build());
            pBtn.active = stopPage > 0;

            final Button nBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                stopPage = Math.min(totalStopPages - 1, stopPage + 1);
                init();
            }).bounds(cachedCol1X + col1W - 22, py, 22, 18).build());
            nBtn.active = stopPage < totalStopPages - 1;
        }

        // Col 2 & Col 3: Down & Up platform configuration for selectedStopIdx
        if (!editStops.isEmpty() && selectedStopIdx >= 0 && selectedStopIdx < editStops.size()) {
            final MutableStop cur = editStops.get(selectedStopIdx);
            this.carRowsPerPage = Math.max(1, (contentBottom - (listStartY + 34) - 20) / 20);
            initDirectionColumn(cachedCol2X, cachedCol2W, listStartY, contentBottom, cur, false);
            initDirectionColumn(cachedCol3X, cachedCol3W, listStartY, contentBottom, cur, true);
        }
    }

    private void initDirectionColumn(int x, int w, int y0, int contentBottom, MutableStop stop, boolean isUp) {
        final long currentDef = isUp ? stop.upPlatformId : stop.downPlatformId;
        final String defText = Component.translatable("gui.stationdata.label.default_platform",
                LineMapPickerScreen.formatPlatformWithLength(currentDef)).getString();
        addRenderableWidget(Button.builder(Component.literal(clipByWidth(defText, w - 8)), b -> {
            final long next = nextPlatformId(stop.stationId, isUp ? stop.upPlatformId : stop.downPlatformId);
            if (isUp) stop.upPlatformId = next;
            else stop.downPlatformId = next;
            b.setMessage(Component.literal(clipByWidth(
                    Component.translatable("gui.stationdata.label.default_platform",
                            LineMapPickerScreen.formatPlatformWithLength(next)).getString(), w - 8)));
        }).bounds(x, y0, w, 18).build());

        final List<MutableCarOverride> overrides = isUp ? stop.upByCars : stop.downByCars;
        final int totalPages = Math.max(1, (overrides.size() + carRowsPerPage - 1) / carRowsPerPage);
        int page = isUp ? upCarPage : downCarPage;
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;
        if (isUp) upCarPage = page;
        else downCarPage = page;

        final int listY = y0 + 32;
        final int start = page * carRowsPerPage;
        final int end = Math.min(overrides.size(), start + carRowsPerPage);
        int ry = listY;
        final int carW = 26;
        final int delW = 16;
        final int platW = Math.max(40, w - carW - delW - 4);
        for (int i = start; i < end; i++) {
            final int ovIdx = i;
            final MutableCarOverride ov = overrides.get(ovIdx);
            final EditBox carBox = addBox(x, ry, carW, ov.carCountText, s -> ov.carCountText = s);
            carBox.setMaxLength(3);

            addRenderableWidget(Button.builder(
                    Component.literal(clipByWidth(LineMapPickerScreen.formatPlatformWithLength(ov.platformId), platW - 6)),
                    b -> {
                        ov.platformId = nextPlatformId(stop.stationId, ov.platformId);
                        b.setMessage(Component.literal(clipByWidth(
                                LineMapPickerScreen.formatPlatformWithLength(ov.platformId), platW - 6)));
                    }).bounds(x + carW + 2, ry, platW, 18).build());

            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                overrides.remove(ovIdx);
                init();
            }).bounds(x + w - delW, ry, delW, 18).build());
            ry += 20;
        }

        // Bottom of column: "+ 编组轨" button (+ optional pagination)
        final int footY = contentBottom - 18;
        final int addW = totalPages > 1 ? Math.max(44, w - 42) : w;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.stops.add_car"), b -> {
            final List<Platform> plats = platformsForStation(stop.stationId);
            final long initPid = !plats.isEmpty() ? plats.get(0).id : 0L;
            overrides.add(new MutableCarOverride("", initPid));
            final int lastP = Math.max(0, (overrides.size() - 1) / carRowsPerPage);
            if (isUp) upCarPage = lastP;
            else downCarPage = lastP;
            init();
        }).bounds(x, footY, addW, 18).build());

        if (totalPages > 1) {
            final int curP = page;
            final Button pBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                if (isUp) upCarPage = Math.max(0, curP - 1);
                else downCarPage = Math.max(0, curP - 1);
                init();
            }).bounds(x + w - 38, footY, 18, 18).build());
            pBtn.active = curP > 0;

            final Button nBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                if (isUp) upCarPage = Math.min(totalPages - 1, curP + 1);
                else downCarPage = Math.min(totalPages - 1, curP + 1);
                init();
            }).bounds(x + w - 18, footY, 18, 18).build());
            nBtn.active = curP < totalPages - 1;
        }
    }

    private void refreshPickerRowWidgets() {
        final int totalPages = Math.max(1, (filteredStations.size() + pickerRows - 1) / pickerRows);
        if (pickerPrevBtn != null) pickerPrevBtn.active = pickerPage > 0;
        if (pickerNextBtn != null) pickerNextBtn.active = pickerPage < totalPages - 1;

        for (int slot = 0; slot < pickerRowButtons.size(); slot++) {
            final Button btn = pickerRowButtons.get(slot);
            final int dataIdx = pickerPage * pickerRows + slot;
            if (dataIdx >= 0 && dataIdx < filteredStations.size()) {
                final StationCandidate cand = filteredStations.get(dataIdx);
                btn.setMessage(Component.literal("+ " + clipByWidth(cand.label, btn.getWidth() - 18)));
                btn.visible = true;
                btn.active = true;
            } else {
                btn.visible = false;
                btn.active = false;
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        if (snap.version != lastSyncedSnapshotVersion) {
            lastSyncedSnapshotVersion = snap.version;
            syncServerBindingsFromSnapshot(snap);
        }
    }

    /**
     * Pulls server-assigned internal mtrRouteIds bindings into the open editor without overwriting
     * any unsaved text edits, ensuring consecutive saves always update the same bound MTR Routes.
     */
    private void syncServerBindingsFromSnapshot(StationDataSnapshot snap) {
        if (snap == null) return;
        for (Map.Entry<String, LineRecord> e : snap.lines.entrySet()) {
            if (workingLines.containsKey(e.getKey())) {
                workingLines.put(e.getKey(), e.getValue());
            }
        }
        if (selectedLineId.isEmpty()) return;
        final LineRecord live = snap.lines.get(selectedLineId);
        if (live == null) return;
        preservedRouteIds.addAll(live.routeIds);
        final Map<String, LineService> liveById = new LinkedHashMap<>();
        for (LineService ls : live.services) {
            liveById.put(ls.id, ls);
        }
        for (MutableService ms : editServices) {
            final LineService matched = liveById.get(ms.id);
            if (matched != null && !matched.mtrRouteIds.isEmpty()) {
                ms.mtrRouteIds.putAll(matched.mtrRouteIds);
            }
        }
    }

    private void initServicesTab(int rx, int y0, int rw, int contentBottom) {
        if (selectedServiceIdx >= editServices.size()) {
            selectedServiceIdx = Math.max(0, editServices.size() - 1);
        }

        // Left: service list; Right: selected service editor
        final int svcListW = Math.min(112, Math.max(92, rw / 3));
        final int formX = rx + svcListW + 8;
        final int formW = Math.max(140, rw - svcListW - 8);
        this.cachedSvcListX = rx;
        this.cachedSvcListW = svcListW;
        this.cachedSvcFormX = formX;
        this.cachedSvcFormW = formW;

        this.svcListPerPage = Math.max(1, (contentBottom - (y0 + 22) - 20) / 20);

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.add"), b -> {
            editServices.add(new MutableService("各駅停車", "Local", editStops));
            selectedServiceIdx = editServices.size() - 1;
            svcListPage = Math.max(0, selectedServiceIdx / svcListPerPage);
            init();
        }).bounds(rx, y0, svcListW, 18).build());

        final int totalSvcPages = Math.max(1, (editServices.size() + svcListPerPage - 1) / svcListPerPage);
        if (svcListPage >= totalSvcPages) svcListPage = totalSvcPages - 1;
        if (svcListPage < 0) svcListPage = 0;

        final int sStart = svcListPage * svcListPerPage;
        final int sEnd = Math.min(editServices.size(), sStart + svcListPerPage);
        int sly = y0 + 22;
        for (int i = sStart; i < sEnd; i++) {
            final int idx = i;
            final MutableService item = editServices.get(idx);
            final Button svcBtn = addRenderableWidget(Button.builder(
                    Component.literal(clipByWidth(item.displayTitle(), svcListW - 10)),
                    b -> {
                        selectedServiceIdx = idx;
                        init();
                    }).bounds(rx, sly, svcListW, 18).build());
            svcBtn.active = idx != selectedServiceIdx;
            sly += 20;
        }

        if (totalSvcPages > 1) {
            final int py = contentBottom - 18;
            final Button prevS = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                svcListPage = Math.max(0, svcListPage - 1);
                init();
            }).bounds(rx, py, 22, 18).build());
            prevS.active = svcListPage > 0;

            final Button nextS = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                svcListPage = Math.min(totalSvcPages - 1, svcListPage + 1);
                init();
            }).bounds(rx + svcListW - 22, py, 22, 18).build());
            nextS.active = svcListPage < totalSvcPages - 1;
        }

        if (editServices.isEmpty()) {
            return;
        }

        final MutableService svc = editServices.get(selectedServiceIdx);
        final int colGap = 6;
        final int halfW = (formW - colGap) / 2;
        final int labelW = 42;
        final int fieldW = Math.max(40, halfW - labelW);

        // 4-language service names
        addBox(formX + labelW, y0, fieldW, svc.nameJa, s -> svc.nameJa = s);
        addBox(formX + halfW + colGap + labelW, y0, fieldW, svc.nameEn, s -> svc.nameEn = s);

        addBox(formX + labelW, y0 + 22, fieldW, svc.nameZh, s -> svc.nameZh = s);
        addBox(formX + halfW + colGap + labelW, y0 + 22, fieldW, svc.nameKo, s -> svc.nameKo = s);

        // Color + Car counts (auto-matched from stops; defaults to 0 when none configured)
        addBox(formX + labelW, y0 + 44, Math.max(30, fieldW - 20), svc.color, s -> svc.color = s);
        final EditBox carsBox = addBox(formX + halfW + colGap + labelW, y0 + 44, fieldW, svc.carCountsText, s -> svc.carCountsText = s);
        final List<Integer> autoCars = detectConfiguredCarCounts(editStops, svc.stopStationIds);
        carsBox.setHint(Component.literal(autoCars.isEmpty() ? "0" : formatCarCounts(autoCars)));

        // Direction mode + RouteType
        final int row3Y = y0 + 66;
        addRenderableWidget(Button.builder(Component.literal(directionLabel(svc.directionMode)), b -> {
            svc.directionMode = nextDirectionMode(svc.directionMode);
            b.setMessage(Component.literal(directionLabel(svc.directionMode)));
        }).bounds(formX, row3Y, halfW, 18).build());

        addRenderableWidget(Button.builder(Component.literal(svc.routeType), b -> {
            svc.routeType = nextRouteType(svc.routeType);
            b.setMessage(Component.literal(svc.routeType));
        }).bounds(formX + halfW + colGap, row3Y, halfW, 18).build());

        // MTR toggles row
        final int togY = y0 + 88;
        final int togW = (formW - 12) / 4;
        final String lrText = Component.translatable("gui.stationdata.toggle.light_rail").getString();
        addRenderableWidget(Button.builder(Component.literal((svc.isLightRailRoute ? "✓" : "×") + " " + lrText), b -> {
            svc.isLightRailRoute = !svc.isLightRailRoute;
            b.setMessage(Component.literal((svc.isLightRailRoute ? "✓" : "×") + " " + lrText));
        }).bounds(formX, togY, togW, 18).build());

        final String hidText = Component.translatable("gui.stationdata.toggle.hidden").getString();
        addRenderableWidget(Button.builder(Component.literal((svc.isHidden ? "✓" : "×") + " " + hidText), b -> {
            svc.isHidden = !svc.isHidden;
            b.setMessage(Component.literal((svc.isHidden ? "✓" : "×") + " " + hidText));
        }).bounds(formX + togW + 4, togY, togW, 18).build());

        final String muteText = Component.translatable("gui.stationdata.toggle.no_announce").getString();
        addRenderableWidget(Button.builder(Component.literal((svc.disableNextStationAnnouncements ? "✓" : "×") + " " + muteText), b -> {
            svc.disableNextStationAnnouncements = !svc.disableNextStationAnnouncements;
            b.setMessage(Component.literal((svc.disableNextStationAnnouncements ? "✓" : "×") + " " + muteText));
        }).bounds(formX + (togW + 4) * 2, togY, togW, 18).build());

        addRenderableWidget(Button.builder(Component.literal(circularLabel(svc.circularState)), b -> {
            svc.circularState = nextCircularState(svc.circularState);
            b.setMessage(Component.literal(circularLabel(svc.circularState)));
        }).bounds(formX + (togW + 4) * 3, togY, togW, 18).build());

        // Dedicated Stop-stations window button + Copy + Delete
        final int actY = y0 + 114;
        int stopCount = 0;
        final List<Long> orderedStationIds = new ArrayList<>(editStops.size());
        for (MutableStop st : editStops) {
            if (st.stationId != 0L) {
                orderedStationIds.add(st.stationId);
                if (svc.stopStationIds.contains(st.stationId)) stopCount++;
            }
        }
        final int copyW = 42;
        final int delW = 42;
        final int stopsBtnW = Math.max(80, formW - copyW - delW - 8);
        final String stopsLabel = Component.translatable("gui.stationdata.line.svc.edit_stops").getString()
                + " (" + stopCount + "/" + orderedStationIds.size() + ")";

        addRenderableWidget(Button.builder(Component.literal(clipByWidth(stopsLabel, stopsBtnW - 8)), b ->
                Minecraft.getInstance().setScreen(new ServiceStopsScreen(
                        this,
                        svc.displayTitle(),
                        orderedStationIds,
                        svc.stopStationIds,
                        updated -> {
                            svc.stopStationIds.clear();
                            svc.stopStationIds.addAll(updated);
                        }
                ))).bounds(formX, actY, stopsBtnW, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.copy"), b -> {
            final MutableService dup = new MutableService(svc.nameJa, svc.nameEn, null);
            dup.nameZh = svc.nameZh;
            dup.nameKo = svc.nameKo;
            dup.routeNameOverride = svc.routeNameOverride;
            dup.color = svc.color;
            dup.directionMode = svc.directionMode;
            dup.carCountsText = svc.carCountsText;
            dup.stopStationIds.addAll(svc.stopStationIds);
            dup.routeType = svc.routeType;
            dup.isLightRailRoute = svc.isLightRailRoute;
            dup.isHidden = svc.isHidden;
            dup.disableNextStationAnnouncements = svc.disableNextStationAnnouncements;
            dup.circularState = svc.circularState;
            editServices.add(dup);
            selectedServiceIdx = editServices.size() - 1;
            svcListPage = Math.max(0, selectedServiceIdx / svcListPerPage);
            init();
        }).bounds(formX + stopsBtnW + 4, actY, copyW, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.del"), b -> {
            editServices.remove(selectedServiceIdx);
            selectedServiceIdx = Math.max(0, Math.min(selectedServiceIdx, editServices.size() - 1));
            init();
        }).bounds(formX + formW - delW, actY, delW, 20).build());
    }

    private void saveCurrentLine() {
        final String numKey = valNumbering == null ? "" : valNumbering.trim();
        if (!numKey.isEmpty() && StationNumbering.isDefaultKey(numKey)) {
            statusMessage = Component.translatable("gui.stationdata.error.default_code_forbidden").getString();
            statusIsError = true;
            return;
        }
        final LocalizedNames names = new LocalizedNames(valJa, valEn, valZh, valKo, "");
        if (names.isEmpty()) {
            statusMessage = Component.translatable("gui.stationdata.error.line_name_required").getString();
            statusIsError = true;
            return;
        }

        final String lineId = selectedLineId.isEmpty() ? LineRecord.newLineId() : selectedLineId;
        final List<LineStop> immutableStops = new ArrayList<>(editStops.size());
        for (MutableStop ms : editStops) {
            immutableStops.add(ms.toImmutable());
        }
        final List<LineService> immutableServices = new ArrayList<>(editServices.size());
        for (MutableService ms : editServices) {
            immutableServices.add(ms.toImmutable(editStops));
        }

        final LineRecord record = new LineRecord(
                lineId,
                numKey,
                names,
                normalizeShape(valShape),
                valRingColor,
                valBgColor,
                valTextColor,
                valTransportMode,
                immutableStops,
                immutableServices,
                preservedRouteIds,
                preservedExtensions
        );

        final String oldId = selectedLineId;
        workingLines.put(lineId, record);
        selectedLineId = lineId;

        StationDataNetwork.sendSaveLineC2S(oldId, record, true);
        statusMessage = Component.translatable("gui.stationdata.status.line_saved", record.services.size(), record.stops.size()).getString();
        statusIsError = false;
        init();
    }

    private void deleteCurrentLine() {
        if (selectedLineId.isEmpty() || !workingLines.containsKey(selectedLineId)) {
            return;
        }
        final String removed = selectedLineId;
        workingLines.remove(removed);
        StationDataNetwork.sendDeleteLineC2S(removed);
        if (!workingLines.isEmpty()) {
            loadLineIntoForm(workingLines.keySet().iterator().next());
        } else {
            startNewLine();
        }
        statusMessage = Component.translatable("gui.stationdata.status.line_deleted").getString();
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

    private static int parsePositiveInt(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        try {
            final int v = Integer.parseInt(raw.trim());
            return Math.max(0, v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<Integer> detectConfiguredCarCounts(List<MutableStop> stops, Set<Long> allowedStations) {
        final Set<Integer> detected = new java.util.TreeSet<>();
        if (stops != null) {
            for (MutableStop stop : stops) {
                if (stop == null) continue;
                if (allowedStations != null && !allowedStations.isEmpty()
                        && stop.stationId != 0L && !allowedStations.contains(stop.stationId)) {
                    continue;
                }
                for (MutableCarOverride ov : stop.downByCars) {
                    final int c = parsePositiveInt(ov.carCountText);
                    if (c > 0 && ov.platformId != 0L) detected.add(c);
                }
                for (MutableCarOverride ov : stop.upByCars) {
                    final int c = parsePositiveInt(ov.carCountText);
                    if (c > 0 && ov.platformId != 0L) detected.add(c);
                }
            }
        }
        return new ArrayList<>(detected);
    }

    private static List<Integer> parseCarCounts(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        final List<Integer> out = new ArrayList<>();
        for (String part : raw.replace('，', ',').split("[,\\s/]+")) {
            final int v = parsePositiveInt(part);
            if (v > 0) out.add(v);
        }
        return out;
    }

    private static String formatCarCounts(List<Integer> list) {
        if (list == null || list.isEmpty()) return "";
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static String normalizeShape(String raw) {
        return raw != null && SHAPE_SQUARE.equalsIgnoreCase(raw.trim()) ? SHAPE_SQUARE : SHAPE_CIRCLE;
    }

    private static Component shapeLabel(String shape) {
        return Component.translatable(SHAPE_SQUARE.equals(normalizeShape(shape))
                ? "gui.stationdata.shape.square"
                : "gui.stationdata.shape.circle");
    }

    private static TransportMode parseTransportMode(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                return TransportMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return TransportMode.TRAIN;
    }

    private static String nextTransportMode(String current) {
        final TransportMode[] vals = TransportMode.values();
        final TransportMode cur = parseTransportMode(current);
        return vals[(cur.ordinal() + 1) % vals.length].name();
    }

    private static String nextDirectionMode(String current) {
        if (LineService.DIR_BOTH.equals(current)) return LineService.DIR_DOWN;
        if (LineService.DIR_DOWN.equals(current)) return LineService.DIR_UP;
        return LineService.DIR_BOTH;
    }

    private static String directionLabel(String mode) {
        if (LineService.DIR_DOWN.equals(mode)) return Component.translatable("gui.stationdata.dir.down").getString();
        if (LineService.DIR_UP.equals(mode)) return Component.translatable("gui.stationdata.dir.up").getString();
        return Component.translatable("gui.stationdata.dir.both").getString();
    }

    private static String nextRouteType(String current) {
        final RouteType[] vals = RouteType.values();
        RouteType cur = RouteType.NORMAL;
        try {
            cur = RouteType.valueOf(current);
        } catch (Exception ignored) {
        }
        return vals[(cur.ordinal() + 1) % vals.length].name();
    }

    private static String nextCircularState(String current) {
        final Route.CircularState[] vals = Route.CircularState.values();
        Route.CircularState cur = Route.CircularState.NONE;
        try {
            cur = Route.CircularState.valueOf(current);
        } catch (Exception ignored) {
        }
        return vals[(cur.ordinal() + 1) % vals.length].name();
    }

    private static String circularLabel(String state) {
        if ("CLOCKWISE".equalsIgnoreCase(state)) return Component.translatable("gui.stationdata.circular.clockwise").getString();
        if ("ANTICLOCKWISE".equalsIgnoreCase(state)) return Component.translatable("gui.stationdata.circular.anticlockwise").getString();
        return Component.translatable("gui.stationdata.circular.none").getString();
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

        final int panelW = Math.min(540, this.width - 12);
        final int left = (this.width - panelW) / 2;
        final int top = 24;
        final int bottomY = this.height - 24;
        final int listW = Math.min(118, Math.max(96, panelW / 5));
        final int rx = left + listW + 8;
        final int rw = panelW - listW - 8;
        final int contentTop = top + 22;

        g.drawCenteredString(this.font, this.title, this.width / 2, 8, 0xFFFFFF);
        g.fill(left + listW + 3, top, left + listW + 4, bottomY - 6, 0x66FFFFFF);

        if (activeTab == TAB_BASIC) {
            final int colGap = 8;
            final int halfW = (rw - colGap) / 2;
            g.drawString(this.font, Component.translatable("gui.stationdata.label.line_code"), rx, contentTop + 5, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.transport_mode"), rx + halfW + colGap, contentTop + 5, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.ja_short"), rx, contentTop + 27, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.en_short"), rx + halfW + colGap, contentTop + 27, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.zh_short"), rx, contentTop + 49, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.ko_short"), rx + halfW + colGap, contentTop + 49, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.shape"), rx, contentTop + 71, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.line_color"), rx + halfW + colGap, contentTop + 71, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.bg_color"), rx, contentTop + 93, 0xDDDDDD);
            g.drawString(this.font, Component.translatable("gui.stationdata.label.text_color"), rx + halfW + colGap, contentTop + 93, 0xDDDDDD);

            final int swatchX = rx + rw - 18;
            final int swatchColor = 0xFF000000 | parseHexColor(valRingColor, 0x4488CC);
            g.fill(swatchX - 1, contentTop + 66, swatchX + 19, contentTop + 84, 0xFFFFFFFF);
            g.fill(swatchX, contentTop + 67, swatchX + 18, contentTop + 83, swatchColor);
        } else if (activeTab == TAB_STOPS) {
            if (!showStationPicker) {
                final int colTop = contentTop + 24;
                g.drawString(this.font, Component.translatable("gui.stationdata.label.stop_order"), cachedCol1X, colTop + 2, 0x99E6FF);
                final String selName = (!editStops.isEmpty() && selectedStopIdx < editStops.size())
                        ? LineMapPickerScreen.formatStationName(editStops.get(selectedStopIdx).stationId)
                        : "-";
                g.drawString(this.font, clipByWidth(Component.translatable("gui.stationdata.label.down_dir", selName).getString(), cachedCol2W),
                        cachedCol2X, colTop + 2, 0x99E6FF);
                g.drawString(this.font, clipByWidth(Component.translatable("gui.stationdata.label.up_dir", selName).getString(), cachedCol3W),
                        cachedCol3X, colTop + 2, 0x99E6FF);

                // Column dividers
                g.fill(cachedCol2X - 3, colTop, cachedCol2X - 2, bottomY - 16, 0x44FFFFFF);
                g.fill(cachedCol3X - 3, colTop, cachedCol3X - 2, bottomY - 16, 0x44FFFFFF);

                if (editStops.isEmpty()) {
                    g.drawString(this.font, clipByWidth(Component.translatable("gui.stationdata.label.add_station_first").getString(), cachedCol1W),
                            cachedCol1X, colTop + 18, 0xAAAAAA);
                } else {
                    g.drawString(this.font, clipByWidth(Component.translatable("gui.stationdata.label.car_tracks").getString(), cachedCol2W),
                            cachedCol2X, colTop + 36, 0xBBBBBB);
                    g.drawString(this.font, clipByWidth(Component.translatable("gui.stationdata.label.car_tracks").getString(), cachedCol3W),
                            cachedCol3X, colTop + 36, 0xBBBBBB);
                }
            } else if (filteredStations.isEmpty()) {
                g.drawString(this.font, Component.translatable("gui.stationdata.line.stops.no_stations"), rx, contentTop + 48, 0xAAAAAA);
            }
        } else {
            g.fill(cachedSvcListX + cachedSvcListW + 3, contentTop, cachedSvcListX + cachedSvcListW + 4, bottomY - 16, 0x44FFFFFF);
            if (!editServices.isEmpty()) {
                final MutableService svc = editServices.get(selectedServiceIdx);
                final int colGap = 6;
                final int halfW = (cachedSvcFormW - colGap) / 2;
                g.drawString(this.font, Component.translatable("gui.stationdata.label.ja_short"), cachedSvcFormX, contentTop + 5, 0xDDDDDD);
                g.drawString(this.font, Component.translatable("gui.stationdata.label.en_short"), cachedSvcFormX + halfW + colGap, contentTop + 5, 0xDDDDDD);
                g.drawString(this.font, Component.translatable("gui.stationdata.label.zh_short"), cachedSvcFormX, contentTop + 27, 0xDDDDDD);
                g.drawString(this.font, Component.translatable("gui.stationdata.label.ko_short"), cachedSvcFormX + halfW + colGap, contentTop + 27, 0xDDDDDD);
                g.drawString(this.font, Component.translatable("gui.stationdata.label.service_color"), cachedSvcFormX, contentTop + 49, 0xDDDDDD);
                g.drawString(this.font, Component.translatable("gui.stationdata.label.cars"), cachedSvcFormX + halfW + colGap, contentTop + 49, 0xDDDDDD);

                final int fallbackColor = parseHexColor(valRingColor, 0x4488CC);
                final int svcColor = 0xFF000000 | parseHexColor(svc.color, fallbackColor);
                final int swatchX = cachedSvcFormX + halfW - 18;
                g.fill(swatchX - 1, contentTop + 44, swatchX + 19, contentTop + 62, 0xFFFFFFFF);
                g.fill(swatchX, contentTop + 45, swatchX + 18, contentTop + 61, svcColor);
            }
        }

        if (!statusMessage.isEmpty()) {
            g.drawCenteredString(this.font, clipByWidth(statusMessage, panelW - 16), this.width / 2, bottomY - 12,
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
