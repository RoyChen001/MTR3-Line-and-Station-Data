package com.stationdata.client.screen;

import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.DiagramPattern;
import com.stationdata.data.DiagramRecord;
import com.stationdata.data.DiagramTrip;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.LineStop;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;
import mtr.client.ClientData;
import mtr.data.Depot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Japanese-style Railway Diagram (ダイヤ / OuDia) & Real-Time Depot Timetable Editor.
 *
 * <ul>
 *   <li>Tab 0 (ダイヤグラム): Interactive Time × Station train diagram with real-time red clock line,
 *       service-colored slanted polylines, stop dots, passing straight lines, destination truncation,
 *       click-to-select, zoom/pan, and inline trip quick-edit bar.</li>
 *   <li>Tab 1 (時刻表): OuDia-style vertical timetable matrix (HH:MM / レ / ||) with column paging.</li>
 *   <li>Tab 2 (周期模板 / パターン): Repeating timetable generator that expands cycle slots into
 *       independent trips so users can generate bulk schedules and still customize individual trains.</li>
 * </ul>
 */
public final class DiagramEditorScreen extends Screen {

    private static final int TAB_DIAGRAM = 0;
    private static final int TAB_TIMETABLE = 1;
    private static final int TAB_PATTERNS = 2;

    private static final int FALLBACK_HOP_SECONDS = 90;
    private static final int FALLBACK_DWELL_SECONDS = 20;

    private static final class MutableTrip {
        String tripId;
        String trainNumber;
        String serviceId;
        boolean isUp;
        int carCount;
        long originStationId;
        long destinationStationId;
        int departureSeconds;
        String customDestination;
        String patternGroupId;
        String turnaroundToTripId;

        MutableTrip(DiagramTrip src) {
            this.tripId = src.tripId;
            this.trainNumber = src.trainNumber;
            this.serviceId = src.serviceId;
            this.isUp = src.isUp;
            this.carCount = src.carCount;
            this.originStationId = src.originStationId;
            this.destinationStationId = src.destinationStationId;
            this.departureSeconds = src.departureSeconds;
            this.customDestination = src.customDestination;
            this.patternGroupId = src.patternGroupId;
            this.turnaroundToTripId = src.turnaroundToTripId;
        }

        MutableTrip(String serviceId, boolean isUp, int departureSeconds) {
            this.tripId = DiagramTrip.newTripId();
            this.trainNumber = "";
            this.serviceId = serviceId == null ? "" : serviceId;
            this.isUp = isUp;
            this.carCount = 0;
            this.originStationId = 0L;
            this.destinationStationId = 0L;
            this.departureSeconds = DiagramTrip.normalizeSeconds(departureSeconds);
            this.customDestination = "";
            this.patternGroupId = "";
            this.turnaroundToTripId = "";
        }

        DiagramTrip toImmutable() {
            return new DiagramTrip(
                    tripId, trainNumber, serviceId, isUp, carCount,
                    originStationId, destinationStationId, departureSeconds,
                    customDestination, patternGroupId, turnaroundToTripId
            );
        }
    }

    private static final class MutableSlot {
        String offsetText;
        String serviceId;
        boolean isUp;
        String carCountText;
        long originStationId;
        long destinationStationId;
        String trainNumberPrefix;
        String startNumText;

        MutableSlot(DiagramPattern.PatternSlot src) {
            this.offsetText = DiagramPattern.formatOffsetMSS(src.offsetSeconds);
            this.serviceId = src.serviceId;
            this.isUp = src.isUp;
            this.carCountText = src.carCount > 0 ? String.valueOf(src.carCount) : "0";
            this.originStationId = src.originStationId;
            this.destinationStationId = src.destinationStationId;
            this.trainNumberPrefix = src.trainNumberPrefix;
            this.startNumText = src.startNumber > 0 ? String.valueOf(src.startNumber) : "";
        }

        MutableSlot(String serviceId, boolean isUp, int offsetSeconds) {
            this.offsetText = DiagramPattern.formatOffsetMSS(offsetSeconds);
            this.serviceId = serviceId == null ? "" : serviceId;
            this.isUp = isUp;
            this.carCountText = "0";
            this.originStationId = 0L;
            this.destinationStationId = 0L;
            this.trainNumberPrefix = "M";
            this.startNumText = isUp ? "702" : "701";
        }

        DiagramPattern.PatternSlot toImmutable(boolean patternIsUp) {
            final int offSec = DiagramPattern.parseOffsetSeconds(offsetText, 0);
            final int cars = parseNonNegInt(carCountText, 0);
            final int startNum = parseNonNegInt(startNumText, 0);
            return new DiagramPattern.PatternSlot(
                    offSec, serviceId, patternIsUp, cars,
                    originStationId, destinationStationId, "",
                    trainNumberPrefix, startNum, 2
            );
        }
    }

    private static final class MutablePattern {
        String patternId;
        String mode;
        boolean isUp;
        String startTimeText;
        String endTimeText;
        String intervalText;
        final List<MutableSlot> slots = new ArrayList<>();

        MutablePattern(DiagramPattern src) {
            this.patternId = src.patternId;
            this.mode = src.mode;
            this.isUp = src.isUp;
            this.startTimeText = DiagramTrip.formatTimeHHMM(src.startSeconds);
            this.endTimeText = DiagramTrip.formatTimeHHMM(src.endSeconds);
            this.intervalText = DiagramPattern.formatOffsetMSS(src.intervalSeconds);
            for (DiagramPattern.PatternSlot s : src.slots) {
                this.slots.add(new MutableSlot(s));
            }
        }

        MutablePattern(String defaultServiceId, boolean isUp) {
            this.patternId = DiagramPattern.newPatternId();
            this.mode = DiagramPattern.MODE_OFFSET;
            this.isUp = isUp;
            this.startTimeText = "07:00";
            this.endTimeText = "09:00";
            this.intervalText = "20:00";
            this.slots.add(new MutableSlot(defaultServiceId, isUp, 0));
        }

        int startSecondsForSort() {
            final int s = DiagramTrip.parseTimeSeconds(startTimeText);
            return s >= 0 ? s : Integer.MAX_VALUE;
        }

        int endSecondsForSort() {
            final int e = DiagramTrip.parseTimeSeconds(endTimeText);
            return e >= 0 ? e : Integer.MAX_VALUE;
        }

        String displayRangeLabel() {
            final int s = DiagramTrip.parseTimeSeconds(startTimeText);
            final int e = DiagramTrip.parseTimeSeconds(endTimeText);
            final String sStr = s >= 0 ? DiagramTrip.formatTimeHHMM(s) : startTimeText.trim();
            final String eStr = e >= 0 ? DiagramTrip.formatTimeHHMM(e) : endTimeText.trim();
            return sStr + "-" + eStr;
        }

        DiagramPattern toImmutable() {
            int s = DiagramTrip.parseTimeSeconds(startTimeText);
            if (s < 0) s = 7 * 3600;
            int e = DiagramTrip.parseTimeSeconds(endTimeText);
            if (e < 0) e = 9 * 3600;
            final int intervalSec = Math.max(10, DiagramPattern.parseOffsetSeconds(intervalText, 20 * 60));
            final List<DiagramPattern.PatternSlot> outSlots = new ArrayList<>(slots.size());
            for (MutableSlot ms : slots) {
                outSlots.add(ms.toImmutable(isUp));
            }
            return new DiagramPattern(patternId, displayRangeLabel(), mode, isUp, s, e, intervalSec, outSlots);
        }
    }

    private static final class PlottedPoint {
        final int stopIdx;
        final int timeSec;
        final boolean calls;

        PlottedPoint(int stopIdx, int timeSec, boolean calls) {
            this.stopIdx = stopIdx;
            this.timeSec = timeSec;
            this.calls = calls;
        }
    }

    private final Screen parent;
    private final long defaultSourceDepotId;
    private final List<LineRecord> availableLines = new ArrayList<>();
    private final Map<String, DiagramRecord> workingDiagrams = new LinkedHashMap<>();

    private int activeTab = TAB_DIAGRAM;
    private boolean activeIsUp = false; // Two separate tables: Down (false) / Up (true)
    private String selectedLineId = "";
    private String selectedDiagramId = "";
    private String diagramName = "";
    private boolean diagramActive = true;
    private long diagramSourceDepotId = 0L;
    private final List<MutableTrip> editTrips = new ArrayList<>();
    private final List<MutablePattern> editPatterns = new ArrayList<>();
    private final Map<String, Long> preservedRouteBindings = new LinkedHashMap<>();
    private final Map<String, Long> preservedDepotBindings = new LinkedHashMap<>();
    private final Map<String, List<Long>> preservedSidingAssignments = new LinkedHashMap<>();

    private String selectedTripId = "";
    private String selectedPatternId = "";
    private int patternSlotPage = 0;
    private int timetableColOffset = 0;

    // Diagram canvas viewport (seconds from midnight)
    private double viewStartSec = 6 * 3600;
    private double viewSpanSec = 4 * 3600;
    private boolean panningCanvas = false;
    private double panLastX = 0;

    // Cached layout metrics for rendering & hit-testing
    private int canvasX, canvasY, canvasW, canvasH;
    private int axisW = 76;
    private int headerH = 18;
    private int ttX, ttY, ttW, ttH;
    private int ttColW = 54;
    private int ttVisibleCols = 6;
    private int patListX, patListW, patFormX, patFormW, patDestW;
    private boolean patternsDirty = false;

    private String statusMessage = "";
    private boolean statusIsError = false;
    private long lastSnapshotVersion = -1L;

    public DiagramEditorScreen(Screen parent) {
        this(parent, "", 0L);
    }

    public DiagramEditorScreen(Screen parent, String initialLineId) {
        this(parent, initialLineId, 0L);
    }

    public DiagramEditorScreen(Screen parent, String initialLineId, long sourceDepotId) {
        super(Component.translatable("gui.stationdata.diagram.title"));
        this.parent = parent;
        this.defaultSourceDepotId = sourceDepotId;
        reloadFromSnapshot(initialLineId);
        centerViewOnCurrentTime();
    }

    private void reloadFromSnapshot(String preferLineId) {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        this.lastSnapshotVersion = snap.version;
        availableLines.clear();
        availableLines.addAll(snap.lines.values());
        workingDiagrams.clear();
        workingDiagrams.putAll(snap.diagrams);

        if (preferLineId != null && !preferLineId.isBlank() && snap.lines.containsKey(preferLineId.trim())) {
            selectedLineId = preferLineId.trim();
        } else if (selectedLineId.isEmpty() || !snap.lines.containsKey(selectedLineId)) {
            selectedLineId = availableLines.isEmpty() ? "" : availableLines.get(0).lineId;
        }
        loadLineDiagram(selectedLineId, "");
    }

    private void loadLineDiagram(String lineId, String preferDiagramId) {
        this.selectedLineId = lineId == null ? "" : lineId;
        this.selectedTripId = "";
        this.timetableColOffset = 0;
        this.selectedPatternId = "";
        this.patternSlotPage = 0;

        final List<DiagramRecord> forLine = diagramsForSelectedLine();
        DiagramRecord target = null;
        if (preferDiagramId != null && !preferDiagramId.isEmpty()) {
            for (DiagramRecord d : forLine) {
                if (d.diagramId.equals(preferDiagramId)) {
                    target = d;
                    break;
                }
            }
        }
        if (target == null) {
            for (DiagramRecord d : forLine) {
                if (d.active) {
                    target = d;
                    break;
                }
            }
        }
        if (target == null && !forLine.isEmpty()) {
            target = forLine.get(0);
        }

        if (target != null) {
            loadDiagramIntoForm(target);
        } else {
            startNewDiagram(Component.translatable("gui.stationdata.diagram.default_name").getString());
        }
    }

    private void loadDiagramIntoForm(DiagramRecord rec) {
        this.selectedDiagramId = rec.diagramId;
        this.diagramName = rec.name;
        this.diagramActive = rec.active;
        this.diagramSourceDepotId = defaultSourceDepotId != 0L ? defaultSourceDepotId : rec.sourceDepotId;
        this.editTrips.clear();
        for (DiagramTrip t : rec.trips) {
            this.editTrips.add(new MutableTrip(t));
        }
        this.editPatterns.clear();
        for (DiagramPattern p : rec.patterns) {
            this.editPatterns.add(new MutablePattern(p));
        }
        this.preservedRouteBindings.clear();
        this.preservedRouteBindings.putAll(rec.routeBindings);
        this.preservedDepotBindings.clear();
        this.preservedDepotBindings.putAll(rec.depotBindings);
        this.preservedSidingAssignments.clear();
        this.preservedSidingAssignments.putAll(rec.sidingAssignments);
        this.selectedTripId = "";
        this.patternsDirty = false;
    }

    private void startNewDiagram(String defaultName) {
        this.selectedDiagramId = DiagramRecord.newDiagramId();
        this.diagramName = defaultName;
        this.diagramActive = true;
        this.diagramSourceDepotId = defaultSourceDepotId;
        this.editTrips.clear();
        this.editPatterns.clear();
        this.preservedRouteBindings.clear();
        this.preservedDepotBindings.clear();
        this.preservedSidingAssignments.clear();
        this.selectedTripId = "";
        this.patternsDirty = false;
    }

    private List<DiagramRecord> diagramsForSelectedLine() {
        final List<DiagramRecord> out = new ArrayList<>();
        for (DiagramRecord d : workingDiagrams.values()) {
            if (selectedLineId.equals(d.lineId)) {
                out.add(d);
            }
        }
        return out;
    }

    private LineRecord currentLine() {
        for (LineRecord l : availableLines) {
            if (l.lineId.equals(selectedLineId)) return l;
        }
        return null;
    }

    private void centerViewOnCurrentTime() {
        final int nowSec = currentLocalSeconds();
        this.viewStartSec = Math.max(0, Math.min(DiagramTrip.SECONDS_PER_DAY - viewSpanSec, nowSec - viewSpanSec * 0.35));
    }

    @Override
    protected void init() {
        clearWidgets();

        final int margin = 8;
        final int panelW = this.width - margin * 2;
        final int topY = 6;

        // Top bar: Line selector screen + Diagram selector screen + Save + Back
        int x = margin;
        final LineRecord line = currentLine();
        final String lineLabel = line != null ? line.displayLabel() : Component.translatable("gui.stationdata.label.unselected_line").getString();
        addRenderableWidget(Button.builder(Component.literal(clipByWidth(lineLabel, 96)), b ->
                Minecraft.getInstance().setScreen(new DiagramLineSelectScreen(
                        this,
                        availableLines,
                        selectedLineId,
                        chosenLineId -> loadLineDiagram(chosenLineId, "")
                ))
        ).bounds(x, topY, 104, 18).build());
        x += 108;

        final String diaLabel = diagramName.isEmpty() ? selectedDiagramId : diagramName;
        addRenderableWidget(Button.builder(Component.literal(clipByWidth(diaLabel, 82)), b -> {
            final List<DiagramRecord> list = diagramsForSelectedLine();
            final String curLineLabel = line != null ? line.displayLabel() : "";
            Minecraft.getInstance().setScreen(new DiagramSelectScreen(
                    this,
                    curLineLabel,
                    list,
                    selectedDiagramId,
                    chosenDiaId -> {
                        final DiagramRecord target = workingDiagrams.get(chosenDiaId);
                        if (target != null) {
                            loadDiagramIntoForm(target);
                        }
                    },
                    () -> {
                        final int n = diagramsForSelectedLine().size() + 1;
                        startNewDiagram(Component.translatable("gui.stationdata.diagram.default_name").getString() + " " + n);
                    },
                    deletedDiaId -> {
                        workingDiagrams.remove(deletedDiaId);
                        StationDataNetwork.sendDeleteDiagramC2S(deletedDiaId);
                        if (deletedDiaId.equals(selectedDiagramId)) {
                            loadLineDiagram(selectedLineId, "");
                        }
                    }
            ));
        }).bounds(x, topY, 90, 18).build());
        x += 24;

        // Right anchored Save & Back
        final int backW = 42;
        final int saveW = 78;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.lines.back"), b -> onClose())
                .bounds(this.width - margin - backW, topY, backW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.save_sync"), b -> saveAndSync())
                .bounds(this.width - margin - backW - 4 - saveW, topY, saveW, 18).build());

        // 3 View Tabs + Two-table Direction Switch (Down / Up) right next to tabs
        final int tabY = 28;
        final int tabW = 72;
        int tx = margin;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.tab.chart"), b -> switchTab(TAB_DIAGRAM))
                .bounds(tx, tabY, tabW, 18).build()).active = activeTab != TAB_DIAGRAM;
        tx += tabW + 3;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.tab.timetable"), b -> switchTab(TAB_TIMETABLE))
                .bounds(tx, tabY, tabW, 18).build()).active = activeTab != TAB_TIMETABLE;
        tx += tabW + 3;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.tab.patterns"), b -> switchTab(TAB_PATTERNS))
                .bounds(tx, tabY, tabW + 6, 18).build()).active = activeTab != TAB_PATTERNS;
        tx += tabW + 14;

        final int dirBtnW = 38;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.dir_down"), b -> switchDirection(false))
                .bounds(tx, tabY, dirBtnW, 18).build()).active = activeIsUp;
        tx += dirBtnW + 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.dir_up"), b -> switchDirection(true))
                .bounds(tx, tabY, dirBtnW, 18).build()).active = !activeIsUp;
        tx += dirBtnW + 8;

        // Diagram name box on right of tab row
        final int nameBoxW = Math.min(100, this.width - margin - tx);
        if (nameBoxW >= 54) {
            addBox(this.width - margin - nameBoxW, tabY, nameBoxW, diagramName, s -> diagramName = s);
        }

        final int contentTop = 50;
        final int contentBottom = this.height - 14;

        if (line == null || line.stops.isEmpty()) {
            return;
        }

        if (activeTab == TAB_DIAGRAM) {
            initDiagramTab(margin, contentTop, panelW, contentBottom, line);
        } else if (activeTab == TAB_TIMETABLE) {
            initTimetableTab(margin, contentTop, panelW, contentBottom, line);
        } else {
            initPatternsTab(margin, contentTop, panelW, contentBottom, line);
        }
    }

    private void switchTab(int nextTab) {
        if (this.activeTab == TAB_PATTERNS && nextTab != TAB_PATTERNS) {
            autoExpandPatterns(false);
        }
        this.activeTab = nextTab;
        this.statusMessage = "";
        init();
    }

    private void switchDirection(boolean isUp) {
        if (this.activeIsUp == isUp) return;
        if (this.activeTab == TAB_PATTERNS) {
            autoExpandPatterns(false);
        }
        this.activeIsUp = isUp;
        this.selectedTripId = "";
        this.selectedPatternId = "";
        this.patternSlotPage = 0;
        this.timetableColOffset = 0;
        init();
    }

    private void initDiagramTab(int x0, int y0, int w, int bottomY, LineRecord line) {
        // Toolbar row
        int bx = x0;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.add_trip"), b -> {
            final String defaultSvc = line.services.isEmpty() ? "" : line.services.get(0).id;
            final MutableTrip nt = new MutableTrip(defaultSvc, activeIsUp, currentLocalSeconds() / 60 * 60);
            editTrips.add(nt);
            editTrips.sort(Comparator.comparingInt(t -> t.departureSeconds));
            selectedTripId = nt.tripId;
            init();
        }).bounds(bx, y0, 52, 18).build());
        bx += 56;

        addRenderableWidget(Button.builder(Component.literal("+"), b -> zoomView(0.65))
                .bounds(bx, y0, 18, 18).build());
        bx += 20;
        addRenderableWidget(Button.builder(Component.literal("-"), b -> zoomView(1.5))
                .bounds(bx, y0, 18, 18).build());
        bx += 22;

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.now"), b -> centerViewOnCurrentTime())
                .bounds(bx, y0, 48, 18).build());

        final MutableTrip sel = findSelectedTrip();
        final int editBarH = sel != null ? 46 : 0;

        this.canvasX = x0;
        this.canvasY = y0 + 22;
        this.canvasW = w;
        this.canvasH = Math.max(60, bottomY - canvasY - editBarH - 4);

        if (sel != null) {
            final int ey1 = bottomY - 42;
            final int ey2 = bottomY - 20;
            int ex = x0;

            // Row 1: Departure time, Train number, Service, Direction, Car count
            final EditBox depBox = addBox(ex, ey1, 48, DiagramTrip.formatTimeHHMMSS(sel.departureSeconds), s -> {
                final int parsed = DiagramTrip.parseTimeSeconds(s);
                if (parsed >= 0) {
                    sel.departureSeconds = parsed;
                    editTrips.sort(Comparator.comparingInt(t -> t.departureSeconds));
                }
            });
            depBox.setHint(Component.literal("HH:MM"));
            ex += 52;

            final EditBox numBox = addBox(ex, ey1, 46, sel.trainNumber, s -> sel.trainNumber = s);
            numBox.setHint(Component.literal("1021M"));
            ex += 50;

            final String svcLabel = serviceDisplayName(line, sel.serviceId);
            addRenderableWidget(Button.builder(Component.literal(clipByWidth(svcLabel, 68)), b -> {
                sel.serviceId = cycleServiceId(line, sel.serviceId);
                init();
            }).bounds(ex, ey1, 74, 18).build());
            ex += 78;

            addRenderableWidget(Button.builder(Component.translatable(sel.isUp
                    ? "gui.stationdata.diagram.dir_up" : "gui.stationdata.diagram.dir_down"), b -> {
                sel.isUp = !sel.isUp;
                init();
            }).bounds(ex, ey1, 40, 18).build());
            ex += 44;

            final EditBox carBox = addBox(ex, ey1, 30, String.valueOf(sel.carCount), s -> sel.carCount = parseNonNegInt(s, 0));
            carBox.setHint(Component.literal("0"));
            ex += 34;

            // Copy (+5 min) & Delete
            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.dup_5m"), b -> {
                final MutableTrip copy = new MutableTrip(sel.toImmutable());
                copy.tripId = DiagramTrip.newTripId();
                copy.departureSeconds = DiagramTrip.normalizeSeconds(sel.departureSeconds + 300);
                editTrips.add(copy);
                editTrips.sort(Comparator.comparingInt(t -> t.departureSeconds));
                selectedTripId = copy.tripId;
                init();
            }).bounds(x0 + w - 82, ey1, 46, 18).build());

            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.del"), b -> {
                editTrips.removeIf(t -> t.tripId.equals(sel.tripId));
                selectedTripId = "";
                init();
            }).bounds(x0 + w - 34, ey1, 34, 18).build());

            // Row 2: Origin station, Destination station (行先), and Turnaround pair (往返接续 / 环线)
            final int thirdW = (w - 12) / 3;
            final String origLabel = Component.translatable("gui.stationdata.diagram.origin").getString()
                    + ": " + endpointStationLabel(line, sel.originStationId, true);
            addRenderableWidget(Button.builder(Component.literal(clipByWidth(origLabel, thirdW - 6)), b -> {
                sel.originStationId = cycleEndpointStation(line, sel.originStationId);
                init();
            }).bounds(x0, ey2, thirdW, 18).build());

            final String destLabel = Component.translatable("gui.stationdata.diagram.dest").getString()
                    + ": " + endpointStationLabel(line, sel.destinationStationId, false);
            addRenderableWidget(Button.builder(Component.literal(clipByWidth(destLabel, thirdW - 6)), b -> {
                sel.destinationStationId = cycleEndpointStation(line, sel.destinationStationId);
                init();
            }).bounds(x0 + thirdW + 6, ey2, thirdW, 18).build());

            final LineService selSvc = findService(line, sel.serviceId);
            final boolean isCircular = selSvc != null
                    && selSvc.circularState != null
                    && !"NONE".equalsIgnoreCase(selSvc.circularState);
            final String pairText = isCircular
                    ? Component.translatable("gui.stationdata.diagram.turnaround_circular").getString()
                    : turnaroundLabel(sel);
            final Button pairBtn = addRenderableWidget(Button.builder(
                    Component.literal(clipByWidth(pairText, thirdW - 6)),
                    b -> {
                        if (!isCircular) {
                            sel.turnaroundToTripId = cycleTurnaroundTrip(sel);
                            init();
                        }
                    }).bounds(x0 + (thirdW + 6) * 2, ey2, thirdW, 18).build());
            pairBtn.active = !isCircular;
        }
    }

    private void initTimetableTab(int x0, int y0, int w, int bottomY, LineRecord line) {
        int bx = x0;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.add_trip"), b -> {
            final String defaultSvc = line.services.isEmpty() ? "" : line.services.get(0).id;
            final MutableTrip nt = new MutableTrip(defaultSvc, activeIsUp, currentLocalSeconds() / 60 * 60);
            editTrips.add(nt);
            editTrips.sort(Comparator.comparingInt(t -> t.departureSeconds));
            selectedTripId = nt.tripId;
            init();
        }).bounds(bx, y0, 52, 18).build());
        bx += 56;

        final MutableTrip sel = findSelectedTrip();
        if (sel != null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.edit_in_chart"), b -> {
                viewStartSec = Math.max(0, Math.min(DiagramTrip.SECONDS_PER_DAY - viewSpanSec, sel.departureSeconds - viewSpanSec * 0.25));
                switchTab(TAB_DIAGRAM);
            }).bounds(bx, y0, 62, 18).build());
            bx += 66;

            addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.del"), b -> {
                editTrips.removeIf(t -> t.tripId.equals(sel.tripId));
                selectedTripId = "";
                init();
            }).bounds(bx, y0, 36, 18).build());
        }

        this.ttX = x0;
        this.ttY = y0 + 22;
        this.ttW = w;
        this.ttH = Math.max(60, bottomY - ttY - 4);
        this.ttVisibleCols = Math.max(1, (ttW - axisW) / ttColW);

        final List<MutableTrip> filtered = filteredTrips();
        final int maxOffset = Math.max(0, filtered.size() - ttVisibleCols);
        if (timetableColOffset > maxOffset) timetableColOffset = maxOffset;
        if (timetableColOffset < 0) timetableColOffset = 0;

        final Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            timetableColOffset = Math.max(0, timetableColOffset - ttVisibleCols);
            init();
        }).bounds(x0 + w - 46, y0, 20, 18).build());
        prev.active = timetableColOffset > 0;

        final Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            timetableColOffset = Math.min(maxOffset, timetableColOffset + ttVisibleCols);
            init();
        }).bounds(x0 + w - 22, y0, 20, 18).build());
        next.active = timetableColOffset < maxOffset;
    }

    private List<MutablePattern> currentDirectionPatternsSorted() {
        final List<MutablePattern> list = new ArrayList<>();
        for (MutablePattern mp : editPatterns) {
            if (mp.isUp == activeIsUp) {
                list.add(mp);
            }
        }
        list.sort(Comparator.comparingInt(MutablePattern::startSecondsForSort)
                .thenComparingInt(MutablePattern::endSecondsForSort));
        return list;
    }

    private MutablePattern findSelectedPattern(List<MutablePattern> dirPatterns) {
        if (dirPatterns.isEmpty()) {
            selectedPatternId = "";
            return null;
        }
        for (MutablePattern mp : dirPatterns) {
            if (mp.patternId.equals(selectedPatternId)) {
                return mp;
            }
        }
        final MutablePattern first = dirPatterns.get(0);
        selectedPatternId = first.patternId;
        return first;
    }

    private void initPatternsTab(int x0, int y0, int w, int bottomY, LineRecord line) {
        this.patListX = x0;
        this.patListW = Math.min(116, Math.max(90, w / 4));
        this.patFormX = x0 + patListW + 8;
        this.patFormW = Math.max(180, w - patListW - 8);

        final List<MutablePattern> dirPatterns = currentDirectionPatternsSorted();
        final MutablePattern pat = findSelectedPattern(dirPatterns);

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.pat.add"), b -> {
            final String defSvc = line.services.isEmpty() ? "" : line.services.get(0).id;
            final MutablePattern np = new MutablePattern(defSvc, activeIsUp);
            editPatterns.add(np);
            selectedPatternId = np.patternId;
            patternSlotPage = 0;
            patternsDirty = true;
            init();
        }).bounds(patListX, y0, patListW, 18).build());

        int ly = y0 + 22;
        for (MutablePattern mp : dirPatterns) {
            if (ly + 18 > bottomY) break;
            final String title = mp.displayRangeLabel();
            final Button pb = addRenderableWidget(Button.builder(Component.literal(clipByWidth(title, patListW - 8)), b -> {
                selectedPatternId = mp.patternId;
                patternSlotPage = 0;
                init();
            }).bounds(patListX, ly, patListW, 18).build());
            pb.active = !mp.patternId.equals(selectedPatternId);
            ly += 20;
        }

        if (pat == null) {
            return;
        }

        final boolean isSeqMode = DiagramPattern.MODE_SEQUENCE.equals(pat.mode);

        // Row 1 (boxes at y0 + 11, labels drawn at y0): Start, End, Interval(M:SS), Mode toggle
        final int r1Y = y0 + 11;
        final EditBox startBox = addBox(patFormX, r1Y, 46, pat.startTimeText, s -> {
            pat.startTimeText = s;
            patternsDirty = true;
        });
        startBox.setHint(Component.literal("07:00"));

        final EditBox endBox = addBox(patFormX + 52, r1Y, 46, pat.endTimeText, s -> {
            pat.endTimeText = s;
            patternsDirty = true;
        });
        endBox.setHint(Component.literal("09:00"));

        final int modeX;
        if (!isSeqMode) {
            final EditBox intBox = addBox(patFormX + 104, r1Y, 42, pat.intervalText, s -> {
                pat.intervalText = s;
                patternsDirty = true;
            });
            intBox.setHint(Component.literal("20:00"));
            modeX = patFormX + 152;
        } else {
            modeX = patFormX + 104;
        }

        final int modeW = Math.max(76, patFormW - (modeX - patFormX));
        addRenderableWidget(Button.builder(Component.translatable(isSeqMode
                ? "gui.stationdata.diagram.pat.mode_sequence"
                : "gui.stationdata.diagram.pat.mode_offset"), b -> {
            pat.mode = isSeqMode ? DiagramPattern.MODE_OFFSET : DiagramPattern.MODE_SEQUENCE;
            patternsDirty = true;
            init();
        }).bounds(modeX, r1Y, modeW, 18).build());

        // Row 2: Add Slot + Expand All + Mirror to Opposite + Delete Pattern
        final int row2Y = y0 + 34;
        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.pat.add_slot"), b -> {
            final String defSvc = line.services.isEmpty() ? "" : line.services.get(0).id;
            final int defaultOff = isSeqMode ? 300 : (pat.slots.size() * 300);
            pat.slots.add(new MutableSlot(defSvc, pat.isUp, defaultOff));
            patternsDirty = true;
            init();
        }).bounds(patFormX, row2Y, 48, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.diagram.pat.expand_all"), b -> {
            final int total = autoExpandPatterns(true);
            statusIsError = false;
            statusMessage = Component.translatable("gui.stationdata.diagram.pat.expanded", total, editTrips.size()).getString();
            switchTab(TAB_DIAGRAM);
        }).bounds(patFormX + 51, row2Y, 56, 18).build());

        addRenderableWidget(Button.builder(Component.translatable(pat.isUp
                ? "gui.stationdata.diagram.pat.mirror_to_down"
                : "gui.stationdata.diagram.pat.mirror_to_up"), b -> {
            mirrorPatternToOpposite(pat);
        }).bounds(patFormX + 110, row2Y, 68, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.stationdata.line.svc.del"), b -> {
            editPatterns.removeIf(mp -> mp.patternId.equals(pat.patternId));
            editTrips.removeIf(t -> pat.patternId.equals(t.patternGroupId));
            selectedPatternId = "";
            patternsDirty = true;
            init();
        }).bounds(patFormX + patFormW - 34, row2Y, 34, 18).build());

        // Slot rows (column headers at y0 + 56, rows start at y0 + 68)
        final int slotsTop = y0 + 68;
        final int perPage = Math.max(1, (bottomY - slotsTop - 20) / 22);
        final int totalPages = Math.max(1, (pat.slots.size() + perPage - 1) / perPage);
        if (patternSlotPage >= totalPages) patternSlotPage = totalPages - 1;
        if (patternSlotPage < 0) patternSlotPage = 0;

        this.patDestW = Math.max(52, patFormW - 204);
        final int sStart = patternSlotPage * perPage;
        final int sEnd = Math.min(pat.slots.size(), sStart + perPage);
        int sy = slotsTop;
        for (int i = sStart; i < sEnd; i++) {
            final int sIdx = i;
            final MutableSlot slot = pat.slots.get(sIdx);
            int sx = patFormX;
            final EditBox offBox = addBox(sx, sy, 38, slot.offsetText, s -> {
                slot.offsetText = s;
                patternsDirty = true;
            });
            offBox.setHint(Component.literal(isSeqMode ? "5:00" : "0:00"));
            sx += 40;

            final String svcName = serviceDisplayName(line, slot.serviceId);
            addRenderableWidget(Button.builder(Component.literal(clipByWidth(svcName, 54)), b -> {
                slot.serviceId = cycleServiceId(line, slot.serviceId);
                patternsDirty = true;
                init();
            }).bounds(sx, sy, 60, 18).build());
            sx += 62;

            final String destName = endpointStationLabel(line, slot.destinationStationId, false);
            addRenderableWidget(Button.builder(Component.literal(clipByWidth(destName, patDestW - 6)), b -> {
                slot.destinationStationId = cycleEndpointStation(line, slot.destinationStationId);
                patternsDirty = true;
                init();
            }).bounds(sx, sy, patDestW, 18).build());
            sx += patDestW + 2;

            final EditBox cBox = addBox(sx, sy, 24, slot.carCountText, s -> {
                slot.carCountText = s;
                patternsDirty = true;
            });
            cBox.setHint(Component.literal("0"));
            sx += 26;

            final EditBox nBox = addBox(sx, sy, 28, slot.startNumText, s -> {
                slot.startNumText = s;
                patternsDirty = true;
            });
            nBox.setHint(Component.literal("701"));
            sx += 30;

            final EditBox pBox = addBox(sx, sy, 20, slot.trainNumberPrefix, s -> {
                slot.trainNumberPrefix = s;
                patternsDirty = true;
            });
            pBox.setHint(Component.literal("M"));

            addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                pat.slots.remove(sIdx);
                patternsDirty = true;
                init();
            }).bounds(patFormX + patFormW - 18, sy, 18, 18).build());
            sy += 22;
        }

        if (totalPages > 1) {
            final int py = bottomY - 18;
            addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                patternSlotPage = Math.max(0, patternSlotPage - 1);
                init();
            }).bounds(patFormX + patFormW - 44, py, 20, 18).build()).active = patternSlotPage > 0;
            addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                patternSlotPage = Math.min(totalPages - 1, patternSlotPage + 1);
                init();
            }).bounds(patFormX + patFormW - 20, py, 20, 18).build()).active = patternSlotPage < totalPages - 1;
        }
    }

    /**
     * Automatically expands all patterns into {@code editTrips}, replacing previous trips belonging to
     * those patterns while keeping manually added trips ({@code patternGroupId.isEmpty()}) intact.
     */
    private int autoExpandPatterns(boolean forceAll) {
        if (editPatterns.isEmpty()) {
            patternsDirty = false;
            return 0;
        }
        final Set<String> expandedIds = new HashSet<>();
        for (MutableTrip t : editTrips) {
            if (!t.patternGroupId.isEmpty()) {
                expandedIds.add(t.patternGroupId);
            }
        }
        int totalGenerated = 0;
        boolean changed = false;
        for (MutablePattern mp : editPatterns) {
            final DiagramPattern imm = mp.toImmutable();
            if (!forceAll && !patternsDirty && expandedIds.contains(imm.patternId)) {
                continue;
            }
            editTrips.removeIf(t -> imm.patternId.equals(t.patternGroupId));
            final List<DiagramTrip> generated = imm.expandToTrips();
            for (DiagramTrip g : generated) {
                editTrips.add(new MutableTrip(g));
            }
            totalGenerated += generated.size();
            changed = true;
        }
        if (changed) {
            editTrips.sort(Comparator.comparingInt(t -> t.departureSeconds));
        }
        patternsDirty = false;
        return totalGenerated;
    }

    private void saveAndSync() {
        final LineRecord line = currentLine();
        if (line == null) {
            statusIsError = true;
            statusMessage = Component.translatable("gui.stationdata.diagram.no_line").getString();
            return;
        }
        // Always auto-expand any edited or unexpanded patterns before saving & syncing to MTR
        autoExpandPatterns(false);

        final List<DiagramTrip> trips = new ArrayList<>(editTrips.size());
        for (MutableTrip mt : editTrips) {
            trips.add(mt.toImmutable());
        }
        final List<DiagramPattern> pats = new ArrayList<>(editPatterns.size());
        for (MutablePattern mp : editPatterns) {
            pats.add(mp.toImmutable());
        }
        final String cleanName = diagramName.isBlank()
                ? Component.translatable("gui.stationdata.diagram.default_name").getString()
                : diagramName.trim();
        final long effectiveSourceDepotId = defaultSourceDepotId != 0L ? defaultSourceDepotId : diagramSourceDepotId;
        final DiagramRecord record = new DiagramRecord(
                selectedDiagramId,
                line.lineId,
                cleanName,
                diagramActive,
                effectiveSourceDepotId,
                trips,
                pats,
                preservedRouteBindings,
                preservedDepotBindings,
                preservedSidingAssignments
        );
        workingDiagrams.put(record.diagramId, record);
        StationDataNetwork.sendSaveDiagramC2S(record, true);
        statusIsError = false;
        statusMessage = Component.translatable("gui.stationdata.diagram.saved", trips.size()).getString();
    }

    @Override
    public void tick() {
        super.tick();
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        if (snap.version != lastSnapshotVersion) {
            lastSnapshotVersion = snap.version;
            final DiagramRecord live = snap.diagram(selectedDiagramId);
            if (live != null) {
                preservedRouteBindings.putAll(live.routeBindings);
                preservedDepotBindings.putAll(live.depotBindings);
                preservedSidingAssignments.clear();
                preservedSidingAssignments.putAll(live.sidingAssignments);
                if (live.sourceDepotId != 0L && !live.depotBindings.isEmpty()) {
                    final int groupCount = live.depotBindings.size();
                    int assignedGroups = 0;
                    for (String k : live.depotBindings.keySet()) {
                        final List<Long> sids = live.sidingAssignments.get(k);
                        if (sids != null && !sids.isEmpty()) assignedGroups++;
                    }
                    if (assignedGroups < groupCount) {
                        statusIsError = true;
                        statusMessage = Component.translatable("gui.stationdata.diagram.siding_shortage",
                                groupCount, assignedGroups, groupCount - assignedGroups).getString();
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Mouse interactions (diagram zoom / pan / click-to-select, timetable select)
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        final LineRecord line = currentLine();
        if (line == null || line.stops.isEmpty()) {
            return false;
        }
        if (activeTab == TAB_DIAGRAM && inDiagramPlot(mouseX, mouseY)) {
            if (button == 1 || button == 2) {
                panningCanvas = true;
                panLastX = mouseX;
                return true;
            }
            if (button == 0) {
                final String hit = hitTestTrip(line, mouseX, mouseY);
                if (!hit.equals(selectedTripId)) {
                    selectedTripId = hit;
                    init();
                }
                return true;
            }
        }
        if (activeTab == TAB_TIMETABLE && inRect(mouseX, mouseY, ttX + axisW, ttY, ttW - axisW, ttH)) {
            if (button == 0) {
                final int colIdx = (int) ((mouseX - (ttX + axisW)) / ttColW);
                final List<MutableTrip> filtered = filteredTrips();
                final int dataIdx = timetableColOffset + colIdx;
                if (dataIdx >= 0 && dataIdx < filtered.size()) {
                    selectedTripId = filtered.get(dataIdx).tripId;
                    init();
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (panningCanvas && activeTab == TAB_DIAGRAM) {
            final int plotW = Math.max(1, canvasW - axisW);
            final double dx = mouseX - panLastX;
            panLastX = mouseX;
            viewStartSec -= (dx / plotW) * viewSpanSec;
            clampViewport();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (panningCanvas) {
            panningCanvas = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (activeTab == TAB_DIAGRAM && inDiagramPlot(mouseX, mouseY)) {
            zoomView(delta > 0 ? 0.78 : 1.28);
            return true;
        }
        if (activeTab == TAB_TIMETABLE && inRect(mouseX, mouseY, ttX, ttY, ttW, ttH)) {
            final List<MutableTrip> filtered = filteredTrips();
            final int maxOffset = Math.max(0, filtered.size() - ttVisibleCols);
            timetableColOffset = Math.max(0, Math.min(maxOffset, timetableColOffset + (delta > 0 ? -1 : 1)));
            init();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private void zoomView(double factor) {
        final double center = viewStartSec + viewSpanSec * 0.5;
        viewSpanSec = Math.max(1800, Math.min(DiagramTrip.SECONDS_PER_DAY, viewSpanSec * factor));
        viewStartSec = center - viewSpanSec * 0.5;
        clampViewport();
    }

    private void clampViewport() {
        if (viewStartSec < 0) viewStartSec = 0;
        if (viewStartSec + viewSpanSec > DiagramTrip.SECONDS_PER_DAY) {
            viewStartSec = Math.max(0, DiagramTrip.SECONDS_PER_DAY - viewSpanSec);
        }
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        final LineRecord line = currentLine();
        if (line == null || line.stops.isEmpty()) {
            g.drawCenteredString(this.font, Component.translatable("gui.stationdata.diagram.no_line"),
                    this.width / 2, this.height / 2, 0xFFAAAA);
        } else if (activeTab == TAB_DIAGRAM) {
            renderDiagramCanvas(g, line);
        } else if (activeTab == TAB_TIMETABLE) {
            renderTimetableMatrix(g, line);
        } else {
            renderPatternsHeaders(g);
        }

        if (!statusMessage.isEmpty()) {
            g.drawCenteredString(this.font, statusMessage, this.width / 2, this.height - 11,
                    statusIsError ? 0xFF5555 : 0x66FF99);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderDiagramCanvas(GuiGraphics g, LineRecord line) {
        final int plotX = canvasX + axisW;
        final int plotY = canvasY + headerH;
        final int plotW = Math.max(20, canvasW - axisW);
        final int plotH = Math.max(20, canvasH - headerH);

        // Background + borders
        g.fill(canvasX, canvasY, canvasX + canvasW, canvasY + canvasH, 0xCC12161E);
        g.renderOutline(canvasX, canvasY, canvasW, canvasH, 0xFF3A4458);
        g.fill(canvasX, canvasY, canvasX + canvasW, plotY, 0xFF1B212E);
        g.fill(canvasX, plotY, plotX, canvasY + canvasH, 0xFF181D28);

        final int stopCount = line.stops.size();
        final double rowStep = stopCount > 1 ? (double) (plotH - 16) / (stopCount - 1) : 0;

        // Horizontal station lines + left station axis labels
        for (int i = 0; i < stopCount; i++) {
            final int sy = plotY + 8 + (int) Math.round(i * rowStep);
            g.fill(plotX, sy, plotX + plotW, sy + 1, 0x33FFFFFF);
            final String stName = stationShortName(line.stops.get(i).stationId);
            g.drawString(this.font, clipByWidth(stName, axisW - 6), canvasX + 4, sy - 4, 0xDDDDDD, false);
        }

        // Vertical time gridlines
        final int minorStepSec = viewSpanSec <= 3600 ? 300 : (viewSpanSec <= 4 * 3600 ? 600 : 1800);
        final int firstTick = ((int) Math.floor(viewStartSec / minorStepSec)) * minorStepSec;
        for (int sec = firstTick; sec <= viewStartSec + viewSpanSec; sec += minorStepSec) {
            if (sec < viewStartSec || sec > DiagramTrip.SECONDS_PER_DAY) continue;
            final int sx = timeToScreenX(sec, plotX, plotW);
            final boolean isHour = (sec % 3600 == 0);
            g.fill(sx, plotY, sx + 1, plotY + plotH, isHour ? 0x55FFFFFF : 0x22FFFFFF);
            if (isHour || viewSpanSec <= 2 * 3600) {
                final String lbl = DiagramTrip.formatTimeHHMM(sec);
                g.drawString(this.font, lbl, sx + 2, canvasY + 5, isHour ? 0xFFFFFF : 0x8899AA, false);
            }
        }

        // Clip plotted train lines to plot area
        g.enableScissor(plotX, plotY, plotX + plotW, plotY + plotH);
        try {
            final int fallbackColor = parseHexColor(line.ringColor, 0x44AAFF);
            final List<MutableTrip> visible = filteredTrips();
            for (MutableTrip trip : visible) {
                final List<PlottedPoint> pts = computeTripPoints(line, trip);
                if (pts.isEmpty()) continue;

                final LineService svc = findService(line, trip.serviceId);
                final int rgb = svc != null ? parseHexColor(svc.color, fallbackColor) : fallbackColor;
                final boolean isSelected = trip.tripId.equals(selectedTripId);
                final int argb = (isSelected ? 0xFFFFFFFF : (0xFF000000 | rgb));

                for (int k = 1; k < pts.size(); k++) {
                    final PlottedPoint p0 = pts.get(k - 1);
                    final PlottedPoint p1 = pts.get(k);
                    final int x0 = timeToScreenX(p0.timeSec, plotX, plotW);
                    final int y0 = plotY + 8 + (int) Math.round(p0.stopIdx * rowStep);
                    final int x1 = timeToScreenX(p1.timeSec, plotX, plotW);
                    final int y1 = plotY + 8 + (int) Math.round(p1.stopIdx * rowStep);
                    drawLine(g, x0, y0, x1, y1, argb);
                    if (isSelected) {
                        drawLine(g, x0, y0 + 1, x1, y1 + 1, 0xFF000000 | rgb);
                    }
                }

                // Stop dots & terminus label
                for (int k = 0; k < pts.size(); k++) {
                    final PlottedPoint p = pts.get(k);
                    final int px = timeToScreenX(p.timeSec, plotX, plotW);
                    final int py = plotY + 8 + (int) Math.round(p.stopIdx * rowStep);
                    if (k == pts.size() - 1) {
                        g.fill(px - 2, py - 2, px + 3, py + 3, argb);
                        final String tag = !trip.trainNumber.isEmpty()
                                ? trip.trainNumber
                                : stationShortName(line.stops.get(p.stopIdx).stationId);
                        g.drawString(this.font, clipByWidth(tag, 40), px + 4, py - 4, argb, false);
                    } else if (p.calls) {
                        g.fill(px - 1, py - 1, px + 2, py + 2, argb);
                    }
                }
            }

            // Real-time red clock line
            final int nowSec = currentLocalSeconds();
            if (nowSec >= viewStartSec && nowSec <= viewStartSec + viewSpanSec) {
                final int nx = timeToScreenX(nowSec, plotX, plotW);
                g.fill(nx, plotY, nx + 1, plotY + plotH, 0xFFFF3344);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void renderTimetableMatrix(GuiGraphics g, LineRecord line) {
        g.fill(ttX, ttY, ttX + ttW, ttY + ttH, 0xCC12161E);
        g.renderOutline(ttX, ttY, ttW, ttH, 0xFF3A4458);

        final int hdrH = 34;
        final int rowH = 14;
        g.fill(ttX, ttY, ttX + ttW, ttY + hdrH, 0xFF1B212E);
        g.fill(ttX, ttY + hdrH, ttX + axisW, ttY + ttH, 0xFF181D28);

        final int stopCount = line.stops.size();
        final int maxRows = Math.min(stopCount, Math.max(1, (ttH - hdrH) / rowH));
        for (int r = 0; r < maxRows; r++) {
            final int ry = ttY + hdrH + r * rowH;
            if (r % 2 == 1) {
                g.fill(ttX + axisW, ry, ttX + ttW, ry + rowH, 0x16FFFFFF);
            }
            g.drawString(this.font, clipByWidth(stationShortName(line.stops.get(r).stationId), axisW - 6),
                    ttX + 4, ry + 3, 0xDDDDDD, false);
        }

        final List<MutableTrip> filtered = filteredTrips();
        final int fallbackColor = parseHexColor(line.ringColor, 0x44AAFF);
        for (int c = 0; c < ttVisibleCols; c++) {
            final int dataIdx = timetableColOffset + c;
            if (dataIdx >= filtered.size()) break;
            final MutableTrip trip = filtered.get(dataIdx);
            final int cx = ttX + axisW + c * ttColW;
            final boolean isSel = trip.tripId.equals(selectedTripId);
            if (isSel) {
                g.fill(cx, ttY, cx + ttColW, ttY + ttH, 0x28FFE044);
            }
            g.fill(cx, ttY, cx + 1, ttY + ttH, 0x33FFFFFF);

            final LineService svc = findService(line, trip.serviceId);
            final int rgb = svc != null ? parseHexColor(svc.color, fallbackColor) : fallbackColor;
            g.fill(cx + 1, ttY + 1, cx + ttColW, ttY + 4, 0xFF000000 | rgb);

            final String head1 = !trip.trainNumber.isEmpty() ? trip.trainNumber : (trip.isUp ? "↑" : "↓");
            final String head2 = serviceDisplayName(line, trip.serviceId);
            final String head3 = endpointStationLabel(line, trip.destinationStationId, false);
            g.drawString(this.font, clipByWidth(head1, ttColW - 4), cx + 3, ttY + 6, 0xFFFFFF, false);
            g.drawString(this.font, clipByWidth(head2, ttColW - 4), cx + 3, ttY + 15, 0xFF000000 | rgb, false);
            g.drawString(this.font, clipByWidth(head3, ttColW - 4), cx + 3, ttY + 24, 0xAABBCC, false);

            final Map<Integer, PlottedPoint> byStop = new HashMap<>();
            for (PlottedPoint p : computeTripPoints(line, trip)) {
                byStop.put(p.stopIdx, p);
            }
            for (int r = 0; r < maxRows; r++) {
                final int ry = ttY + hdrH + r * rowH;
                final PlottedPoint pt = byStop.get(r);
                final String cell;
                final int color;
                if (pt == null) {
                    cell = "||";
                    color = 0x556677;
                } else if (!pt.calls) {
                    cell = "レ";
                    color = 0x8899AA;
                } else {
                    cell = DiagramTrip.formatTimeHHMM(pt.timeSec);
                    color = 0xEEEEEE;
                }
                g.drawString(this.font, cell, cx + 6, ry + 3, color, false);
            }
        }
    }

    private void renderPatternsHeaders(GuiGraphics g) {
        g.fill(patListX + patListW + 3, 50, patListX + patListW + 4, this.height - 16, 0x44FFFFFF);
        final MutablePattern pat = findSelectedPattern(currentDirectionPatternsSorted());
        if (pat == null) {
            g.drawString(this.font, Component.translatable("gui.stationdata.diagram.pat.empty"),
                    patFormX, 60, 0xAAAAAA);
            return;
        }
        final boolean isSeqMode = DiagramPattern.MODE_SEQUENCE.equals(pat.mode);
        final int y0 = 50;

        // Top row labels above Start (HH:MM), End (HH:MM), and optional Interval (M:SS)
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.pat.start"), patFormX, y0, 0xCCCCCC);
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.pat.end"), patFormX + 52, y0, 0xCCCCCC);
        if (!isSeqMode) {
            g.drawString(this.font, Component.translatable("gui.stationdata.diagram.pat.interval"), patFormX + 104, y0, 0xCCCCCC);
        }

        // Live preview count on row 2
        final int previewCount = pat.toImmutable().expandToTrips().size();
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.pat.preview", previewCount),
                patFormX + 184, y0 + 39, 0x99E6FF);

        // Complete slot column headers (y0 + 56)
        final int hy = y0 + 56;
        int hx = patFormX;
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.col.offset"), hx, hy, 0xCCCCCC);
        hx += 40;
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.col.service"), hx, hy, 0xCCCCCC);
        hx += 62;
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.col.dest"), hx, hy, 0xCCCCCC);
        hx += patDestW + 2;
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.col.cars"), hx, hy, 0xCCCCCC);
        hx += 26;
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.col.num"), hx, hy, 0xCCCCCC);
        hx += 30;
        g.drawString(this.font, Component.translatable("gui.stationdata.diagram.col.suffix"), hx, hy, 0xCCCCCC);
    }

    // ------------------------------------------------------------------
    // Travel-time calculation, hit-testing, and helper utilities
    // ------------------------------------------------------------------

    private List<PlottedPoint> computeTripPoints(LineRecord line, MutableTrip trip) {
        final List<LineStop> stops = line.stops;
        if (stops.isEmpty()) return Collections.emptyList();

        final LineService svc = findService(line, trip.serviceId);
        final Set<Long> allowed = svc != null ? new HashSet<>(svc.stopStationIds) : Collections.emptySet();
        final Map<Long, Map<Long, Float>> mtrTimes = findMtrPlatformTimes(line);

        final List<PlottedPoint> out = new ArrayList<>();
        final int n = stops.size();
        boolean started = (trip.originStationId == 0L);
        int curSec = trip.departureSeconds;
        long prevPid = 0L;

        for (int step = 0; step < n; step++) {
            final int stopIdx = trip.isUp ? (n - 1 - step) : step;
            final LineStop stop = stops.get(stopIdx);
            if (!started) {
                if (stop.stationId == trip.originStationId) {
                    started = true;
                } else {
                    continue;
                }
            }
            final long pid = stop.resolvePlatform(trip.isUp, trip.carCount);
            if (!out.isEmpty()) {
                int hopSec = FALLBACK_HOP_SECONDS;
                if (prevPid != 0L && pid != 0L && mtrTimes != null) {
                    final Map<Long, Float> sub = mtrTimes.get(prevPid);
                    if (sub != null && sub.containsKey(pid) && sub.get(pid) > 0f) {
                        hopSec = Math.max(10, Math.round(sub.get(pid) / 20.0f));
                    }
                }
                curSec += hopSec;
            }

            final boolean isEndpoint = stop.stationId != 0L
                    && (stop.stationId == trip.originStationId || stop.stationId == trip.destinationStationId);
            final boolean calls = isEndpoint || allowed.isEmpty() || allowed.contains(stop.stationId);
            out.add(new PlottedPoint(stopIdx, curSec, calls));
            if (calls && out.size() > 1) {
                curSec += FALLBACK_DWELL_SECONDS;
            }
            prevPid = pid;

            if (trip.destinationStationId != 0L && stop.stationId == trip.destinationStationId) {
                break;
            }
        }
        return out;
    }

    private Map<Long, Map<Long, Float>> findMtrPlatformTimes(LineRecord line) {
        try {
            for (Depot d : ClientData.DEPOTS) {
                if (d == null || d.platformTimes.isEmpty()) continue;
                for (Long rid : d.routeIds) {
                    if (line.routeIds.contains(rid)) {
                        return d.platformTimes;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private String hitTestTrip(LineRecord line, double mx, double my) {
        final int plotX = canvasX + axisW;
        final int plotY = canvasY + headerH;
        final int plotW = Math.max(20, canvasW - axisW);
        final int plotH = Math.max(20, canvasH - headerH);
        final int stopCount = line.stops.size();
        final double rowStep = stopCount > 1 ? (double) (plotH - 16) / (stopCount - 1) : 0;

        String bestId = "";
        double bestDistSq = 64.0; // 8px threshold
        for (MutableTrip trip : filteredTrips()) {
            final List<PlottedPoint> pts = computeTripPoints(line, trip);
            for (int k = 1; k < pts.size(); k++) {
                final double x0 = timeToScreenX(pts.get(k - 1).timeSec, plotX, plotW);
                final double y0 = plotY + 8 + pts.get(k - 1).stopIdx * rowStep;
                final double x1 = timeToScreenX(pts.get(k).timeSec, plotX, plotW);
                final double y1 = plotY + 8 + pts.get(k).stopIdx * rowStep;
                final double d2 = distToSegmentSq(mx, my, x0, y0, x1, y1);
                if (d2 < bestDistSq) {
                    bestDistSq = d2;
                    bestId = trip.tripId;
                }
            }
        }
        return bestId;
    }

    private static double distToSegmentSq(double px, double py, double x1, double y1, double x2, double y2) {
        final double dx = x2 - x1;
        final double dy = y2 - y1;
        final double lenSq = dx * dx + dy * dy;
        if (lenSq <= 0.0001) {
            return (px - x1) * (px - x1) + (py - y1) * (py - y1);
        }
        final double t = Math.max(0.0, Math.min(1.0, ((px - x1) * dx + (py - y1) * dy) / lenSq));
        final double cx = x1 + t * dx;
        final double cy = y1 + t * dy;
        return (px - cx) * (px - cx) + (py - cy) * (py - cy);
    }

    private static void drawLine(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        final int dx = Math.abs(x1 - x0);
        final int dy = Math.abs(y1 - y0);
        final int steps = Math.max(dx, dy);
        if (steps == 0) {
            g.fill(x0, y0, x0 + 1, y0 + 1, color);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            final int x = x0 + (x1 - x0) * i / steps;
            final int y = y0 + (y1 - y0) * i / steps;
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    private int timeToScreenX(int sec, int plotX, int plotW) {
        return plotX + (int) Math.round(((sec - viewStartSec) / viewSpanSec) * plotW);
    }

    private boolean inDiagramPlot(double mx, double my) {
        return inRect(mx, my, canvasX + axisW, canvasY + headerH, canvasW - axisW, canvasH - headerH);
    }

    private static boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private List<MutableTrip> filteredTrips() {
        final List<MutableTrip> out = new ArrayList<>();
        for (MutableTrip t : editTrips) {
            if (t.isUp != activeIsUp) continue;
            out.add(t);
        }
        return out;
    }

    private static final int DEFAULT_TURNAROUND_SECONDS = 180;

    private void mirrorPatternToOpposite(MutablePattern src) {
        final LineRecord line = currentLine();
        final boolean targetIsUp = !src.isUp;
        final DiagramPattern srcImm = src.toImmutable();
        final MutablePattern copy = new MutablePattern(srcImm);
        copy.patternId = DiagramPattern.newPatternId();
        copy.isUp = targetIsUp;
        copy.slots.clear();

        final boolean isSeqMode = DiagramPattern.MODE_SEQUENCE.equals(srcImm.mode);
        int firstShiftSec = 0;

        for (int i = 0; i < src.slots.size(); i++) {
            final MutableSlot s = src.slots.get(i);
            final DiagramPattern.PatternSlot sImm = s.toImmutable(src.isUp);
            final int shiftSec = estimateTurnaroundShiftSeconds(line, src.isUp, sImm);
            if (i == 0) {
                firstShiftSec = shiftSec;
            }

            final MutableSlot ms = new MutableSlot(s.toImmutable(targetIsUp));
            ms.isUp = targetIsUp;
            ms.originStationId = s.destinationStationId;
            ms.destinationStationId = s.originStationId;
            final int num = parseNonNegInt(s.startNumText, 0);
            if (num > 0) {
                ms.startNumText = String.valueOf(targetIsUp ? num + 1 : Math.max(1, num - 1));
            }
            if (!isSeqMode && srcImm.intervalSeconds > 0) {
                final int nextOffset = (sImm.offsetSeconds + shiftSec) % srcImm.intervalSeconds;
                ms.offsetText = DiagramPattern.formatOffsetMSS(nextOffset);
            }
            copy.slots.add(ms);
        }

        if (isSeqMode && firstShiftSec > 0) {
            copy.startTimeText = DiagramTrip.formatTimeHHMM(DiagramTrip.normalizeSeconds(srcImm.startSeconds + firstShiftSec));
            copy.endTimeText = DiagramTrip.formatTimeHHMM(DiagramTrip.normalizeSeconds(srcImm.endSeconds + firstShiftSec));
        }

        editPatterns.add(copy);
        activeIsUp = targetIsUp;
        selectedPatternId = copy.patternId;
        patternSlotPage = 0;
        patternsDirty = true;
        statusIsError = false;
        statusMessage = firstShiftSec > 0
                ? Component.translatable("gui.stationdata.diagram.pat.mirrored_offset",
                DiagramPattern.formatOffsetMSS(firstShiftSec)).getString()
                : Component.translatable("gui.stationdata.diagram.pat.mirrored").getString();
        init();
    }

    private int estimateTurnaroundShiftSeconds(LineRecord line, boolean srcIsUp, DiagramPattern.PatternSlot slot) {
        if (line == null || line.stops.isEmpty()) {
            return 0;
        }
        final MutableTrip temp = new MutableTrip(slot.serviceId, srcIsUp, 0);
        temp.carCount = slot.carCount;
        temp.originStationId = slot.originStationId;
        temp.destinationStationId = slot.destinationStationId;
        final List<PlottedPoint> pts = computeTripPoints(line, temp);
        if (pts.isEmpty()) {
            return 0;
        }
        final int travelSec = Math.max(0, pts.get(pts.size() - 1).timeSec);
        return travelSec + DEFAULT_TURNAROUND_SECONDS;
    }

    private String turnaroundLabel(MutableTrip sel) {
        if (sel.turnaroundToTripId.isEmpty()) {
            return Component.translatable("gui.stationdata.diagram.turnaround_none").getString();
        }
        for (MutableTrip t : editTrips) {
            if (t.tripId.equals(sel.turnaroundToTripId)) {
                final String num = !t.trainNumber.isEmpty() ? t.trainNumber : DiagramTrip.formatTimeHHMM(t.departureSeconds);
                return Component.translatable("gui.stationdata.diagram.turnaround_to", num).getString();
            }
        }
        return Component.translatable("gui.stationdata.diagram.turnaround_none").getString();
    }

    private String cycleTurnaroundTrip(MutableTrip sel) {
        final List<MutableTrip> candidates = new ArrayList<>();
        for (MutableTrip t : editTrips) {
            if (t.isUp != sel.isUp && t.departureSeconds >= sel.departureSeconds) {
                candidates.add(t);
            }
        }
        if (candidates.isEmpty()) return "";
        if (sel.turnaroundToTripId.isEmpty()) return candidates.get(0).tripId;
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).tripId.equals(sel.turnaroundToTripId)) {
                return (i + 1 < candidates.size()) ? candidates.get(i + 1).tripId : "";
            }
        }
        return candidates.get(0).tripId;
    }

    private MutableTrip findSelectedTrip() {
        if (selectedTripId.isEmpty()) return null;
        for (MutableTrip t : editTrips) {
            if (t.tripId.equals(selectedTripId)) return t;
        }
        return null;
    }

    private static LineService findService(LineRecord line, String serviceId) {
        for (LineService s : line.services) {
            if (s.id.equals(serviceId)) return s;
        }
        return line.services.isEmpty() ? null : line.services.get(0);
    }

    private static String serviceDisplayName(LineRecord line, String serviceId) {
        final LineService s = findService(line, serviceId);
        if (s == null) return "-";
        final String p = s.names.primaryDisplay();
        return p.isEmpty() ? s.id : p;
    }

    private static String cycleServiceId(LineRecord line, String currentId) {
        if (line.services.isEmpty()) return "";
        for (int i = 0; i < line.services.size(); i++) {
            if (line.services.get(i).id.equals(currentId)) {
                return line.services.get((i + 1) % line.services.size()).id;
            }
        }
        return line.services.get(0).id;
    }

    private static long cycleEndpointStation(LineRecord line, long currentStationId) {
        if (line.stops.isEmpty()) return 0L;
        final List<Long> terminable = new ArrayList<>();
        terminable.add(0L); // Full-line endpoint always available
        for (int i = 0; i < line.stops.size(); i++) {
            final LineStop st = line.stops.get(i);
            if (st.canTerminate && st.stationId != 0L && !terminable.contains(st.stationId)) {
                terminable.add(st.stationId);
            }
        }
        if (terminable.size() == 1) {
            return 0L;
        }
        for (int i = 0; i < terminable.size(); i++) {
            if (terminable.get(i) == currentStationId) {
                return terminable.get((i + 1) % terminable.size());
            }
        }
        return 0L;
    }

    private String endpointStationLabel(LineRecord line, long stationId, boolean isOrigin) {
        if (stationId == 0L) {
            return Component.translatable(isOrigin
                    ? "gui.stationdata.diagram.full_start"
                    : "gui.stationdata.diagram.full_end").getString();
        }
        return stationShortName(stationId);
    }

    private String stationShortName(long stationId) {
        final StationRecord rec = StationDataRuntime.lookupStation(stationId);
        if (rec != null) {
            final String p = rec.names.primaryDisplay();
            if (!p.isEmpty()) return p;
        }
        return LineMapPickerScreen.formatStationName(stationId);
    }

    private static int currentLocalSeconds() {
        final Calendar cal = Calendar.getInstance();
        return cal.get(Calendar.HOUR_OF_DAY) * 3600
                + cal.get(Calendar.MINUTE) * 60
                + cal.get(Calendar.SECOND);
    }

    private EditBox addBox(int x, int y, int w, String initial, java.util.function.Consumer<String> onChange) {
        final EditBox box = new EditBox(this.font, x, y, w, 18, Component.empty());
        box.setMaxLength(64);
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

    private static int parseNonNegInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parseHexColor(String raw, int fallback) {
        if (raw != null) {
            String s = raw.trim();
            if (s.startsWith("#")) s = s.substring(1);
            else if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
            if (s.length() == 6) {
                try {
                    return Integer.parseInt(s, 16) & 0xFFFFFF;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return fallback & 0xFFFFFF;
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
