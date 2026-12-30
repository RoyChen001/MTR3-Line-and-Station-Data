package com.stationdata;

import com.stationdata.api.LineDataApi;
import com.stationdata.api.LineServiceView;
import com.stationdata.api.LineView;
import com.stationdata.api.NumberingView;
import com.stationdata.api.StationDataApi;
import com.stationdata.api.StationView;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.core.StationDataStore;
import com.stationdata.core.StationMtrBridge;
import com.stationdata.data.DiagramPattern;
import com.stationdata.data.DiagramRecord;
import com.stationdata.data.DiagramTrip;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.LineStop;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StationDataTest {

    @AfterEach
    void tearDown() {
        StationDataRuntime.detachServer();
        StationDataRuntime.resetClient();
    }

    @Test
    void realTimeReconciliationDeduplicatesPreservesFieldsAndRemovesDeleted(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        final List<StationDataStore.MtrStationBrief> initial = List.of(
                new StationDataStore.MtrStationBrief(1001L, "渋谷|Shibuya", new StationArea(-10, -10, 10, 10)),
                new StationDataStore.MtrStationBrief(1002L, "新宿|Shinjuku", new StationArea(100, 100, 140, 140))
        );
        final StationDataStore.ReconcileResult r1 = store.reconcileDimension("minecraft:overworld", initial);
        assertTrue(r1.changed);
        assertEquals(2, r1.added);
        assertEquals(2, r1.snapshot.stations.size());

        // Re-running with identical MTR stations must not duplicate
        final StationDataStore.ReconcileResult r2 = store.reconcileDimension("minecraft:overworld", initial);
        assertFalse(r2.changed);
        assertEquals(0, r2.added);

        // User enriches Shibuya with 4-lang names, ruby, connected station, 3D areas, and dual numbering (C-01 + Cb-01)
        final StationRecord enriched = new StationRecord(
                1001L,
                "minecraft:overworld",
                new LocalizedNames("渋谷", "Shibuya", "涩谷", "시부야", "しぶや"),
                List.of(1002L),
                List.of(new StationArea(-50, 40, -10, 50, 80, 10), new StationArea(-10, 40, 10, 10, 80, 60)),
                List.of(
                        new StationNumbering("line_c", "C", "01", "circle", "#00BB85", "#FFFFFF", "#000000"),
                        new StationNumbering("line_c", "Cb", "01", "circle", "#00BB85", "#FFFFFF", "#000000")
                )
        );
        store.upsertStation(enriched);

        // External MTR delete of Shinjuku (1002L) removes it while preserving Shibuya's enriched data
        final StationDataStore.ReconcileResult r3 = store.reconcileDimension("minecraft:overworld", List.of(initial.get(0)));
        assertTrue(r3.changed);
        assertEquals(1, r3.removed);
        assertNull(r3.snapshot.station(1002L));
        final StationRecord shibuya = r3.snapshot.station(1001L);
        assertNotNull(shibuya);
        assertEquals("涩谷", shibuya.names.zh);
        assertEquals(2, shibuya.areas.size());
        assertEquals(2, shibuya.numberingsForLine("line_c").size());
    }

    @Test
    void multiDimensionReconciliationDoesNotPruneUnassignedManualRecordsPrematurely(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        final StationRecord manual = new StationRecord(
                2001L, "",
                new LocalizedNames("秋葉原", "Akihabara", "", "", ""),
                Collections.emptyList(),
                List.of(new StationArea(0, 0, 10, 10)),
                Collections.emptyList()
        );
        store.upsertStation(manual);

        // Reconciling another dimension must not prune unassigned record
        store.reconcileDimension("minecraft:the_nether", Collections.emptyList());
        assertNotNull(store.snapshot().station(2001L));

        // Explicit prune with all live IDs across all dimensions removes truly missing unassigned records
        assertEquals(1, store.pruneUnassignedMissing(Set.of(1001L)));
        assertNull(store.snapshot().station(2001L));
    }

    @Test
    void stationDataAndLineDataApisAreCleanlySeparatedAndSupportDualNumbering(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        final StationRecord station = new StationRecord(
                10L, "minecraft:overworld",
                new LocalizedNames("綾瀬", "Ayase", "绫濑", "아야세", "あやせ"),
                List.of(11L),
                List.of(new StationArea(-100, 30, 20, 100, 70, 80)),
                List.of(
                        new StationNumbering("default", "BAD", "00", "", "", "", ""),
                        new StationNumbering("line_c", "C", "19", "circle", "#00BB85", "#FFFFFF", "#000000"),
                        new StationNumbering("line_c", "Cb", "01", "circle", "#00BB85", "#FFFFFF", "#000000"),
                        new StationNumbering("line_jl", "JL", "19", "square", "#808080", "#FFFFFF", "#000000")
                )
        );
        store.upsertStation(station);

        final LineRecord chiyoda = new LineRecord(
                "line_c", "C",
                new LocalizedNames("千代田線", "Chiyoda Line", "千代田线", "치요다선", ""),
                "circle", "#00BB85", "#FFFFFF", "#000000", "TRAIN",
                List.of(
                        new LineStop(10L, 1001L, 1002L, Map.of(6, 1006L, 10, 1010L), Map.of(10, 2010L)),
                        new LineStop(11L, 1101L, 1102L)
                ),
                List.of(
                        new LineService("svc_local",
                                new LocalizedNames("各駅停車", "Local", "各站停车", "", ""),
                                "", "", LineService.DIR_BOTH, List.of(6, 10), List.of(10L, 11L),
                                "NORMAL", true, false, false, "NONE",
                                Map.of("DOWN:10", 9001L, "UP:10", 9002L))
                ),
                Set.of(9001L, 9002L),
                Collections.emptyMap()
        );
        store.upsertLine(chiyoda);

        StationDataRuntime.attachServer(store, Thread.currentThread());

        // StationDataApi: "default" / blank / unknown ALWAYS return empty list
        assertTrue(StationDataApi.numberings(10L, "default").isEmpty());
        assertTrue(StationDataApi.numberings(10L, "").isEmpty());
        assertTrue(StationDataApi.numberings(10L, null).isEmpty());

        // Dual numbering under the same lineId (C-19 + Cb-01) preserved without overwriting
        final List<NumberingView> cNums = StationDataApi.numberings(10L, "line_c");
        assertEquals(2, cNums.size());
        assertEquals("C", cNums.get(0).prefix());
        assertEquals("19", cNums.get(0).number());
        assertEquals("Cb", cNums.get(1).prefix());
        assertEquals("01", cNums.get(1).number());

        final StationView stView = StationDataApi.station(10L);
        assertNotNull(stView);
        assertArrayEquals(new long[]{11L}, stView.connectedStationIds());
        assertTrue(stView.allAreas()[0].contains(0, 50, 50));
        assertFalse(stView.allAreas()[0].contains(0, 10, 50)); // below minY=30

        // LineDataApi: dedicated line & service queries
        final LineView lineView = LineDataApi.lineForRoute(9001L);
        assertNotNull(lineView);
        assertEquals("line_c", lineView.lineId());
        assertEquals("C", lineView.numberingKey());
        assertEquals(2, lineView.allStops().length);
        assertEquals(1, lineView.allServices().length);

        final LineServiceView svcView = LineDataApi.serviceForRoute(9001L);
        assertNotNull(svcView);
        assertEquals("各駅停車", svcView.ja());
        assertEquals("Local", svcView.en());
        assertArrayEquals(new int[]{6, 10}, svcView.carCounts());
        assertArrayEquals(new long[]{10L, 11L}, svcView.stopStationIds());
    }

    @Test
    void multiRectangle3dBoundsAndJsonGzipRoundTripWork(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        // L-shaped 3D station
        final StationRecord lStation = new StationRecord(
                500L, "minecraft:overworld",
                new LocalizedNames("大手町", "Otemachi", "", "", "おおてまち"),
                List.of(501L, 502L),
                List.of(
                        new StationArea(-120, 20, 40, -40, 60, 180),
                        new StationArea(-40, 20, 90, 110, 60, 140)
                ),
                List.of(
                        new StationNumbering("line_m", "M", "18", "circle", "#F62E36", "#FFFFFF", "#000000"),
                        new StationNumbering("line_m", "Mb", "18", "circle", "#F62E36", "#FFFFFF", "#000000")
                )
        );
        assertTrue(lStation.containsPoint(-80, 40, 50));
        assertFalse(lStation.containsPoint(-80, 80, 50)); // above y2=60
        assertFalse(lStation.containsPoint(50, 40, 50));  // concave cutout

        store.upsertStation(lStation);
        store.upsertLine(new LineRecord(
                "line_m", "M",
                new LocalizedNames("丸ノ内線", "Marunouchi Line", "丸之内线", "", ""),
                "circle", "#F62E36", "#FFFFFF", "#000000", "TRAIN",
                List.of(new LineStop(500L, 2001L, 2002L, Map.of(6, 2006L), Collections.emptyMap())),
                List.of(new LineService("svc_m",
                        new LocalizedNames("普通", "Local", "普通", "", ""),
                        "", "", LineService.DIR_DOWN, List.of(6), List.of(500L),
                        "NORMAL", true, false, false, "NONE",
                        Map.of("DOWN:6", 101L))),
                Set.of(101L),
                Collections.emptyMap()
        ));

        // Disk reload + GZIP bundle round-trip
        final StationDataStore reloaded = new StationDataStore(tmp);
        final StationDataSnapshot diskSnap = reloaded.loadFromDisk();
        assertEquals(lStation, diskSnap.station(500L));
        assertEquals(2006L, diskSnap.line("line_m").stops.get(0).resolvePlatform(false, 6));
        assertEquals(2001L, diskSnap.line("line_m").stops.get(0).resolvePlatform(false, 8));

        final byte[] gz = StationDataNetwork.gzip(diskSnap.toBundleJson());
        final StationDataSnapshot decoded = StationDataSnapshot.fromBundleJson(StationDataNetwork.gunzip(gz));
        assertEquals(lStation, decoded.station(500L));
        assertEquals("svc_m", decoded.serviceForRoute(101L).id);

        // Server route-binding merge prevents duplicate MTR Route creation across repeated saves
        final LineRecord clientResave = new LineRecord(
                "line_m", "M",
                new LocalizedNames("丸ノ内線", "Marunouchi Line", "", "", ""),
                "circle", "#F62E36", "#FFFFFF", "#000000", "TRAIN",
                List.of(new LineStop(500L, 2001L, 2002L)),
                List.of(new LineService("svc_m",
                        new LocalizedNames("普通", "Local", "", "", ""),
                        "", "", LineService.DIR_DOWN, List.of(6), List.of(500L),
                        "NORMAL", true, false, false, "NONE",
                        Collections.emptyMap())),
                Collections.emptySet(),
                Collections.emptyMap()
        );
        final LineRecord merged = StationDataNetwork.mergeServerRouteBindings(diskSnap, "line_m", clientResave);
        assertEquals(101L, merged.services.get(0).mtrRouteIds.get("DOWN:6"));

        // O(1) delete event cleanup
        assertFalse(reloaded.onMtrRouteDeleted(99999L));
        assertTrue(reloaded.onMtrRouteDeleted(101L));
        assertNull(reloaded.snapshot().lineForRoute(101L));
        assertNull(reloaded.snapshot().serviceForRoute(101L));
    }

    @Test
    void bidirectionalInterchangeLinksSyncAndCleanOnDelete(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        final StationRecord a = new StationRecord(
                101L, "minecraft:overworld",
                new LocalizedNames("渋谷", "Shibuya", "", "", ""),
                Collections.emptyList(), List.of(new StationArea(0, 0, 10, 10)), Collections.emptyList()
        );
        final StationRecord b = new StationRecord(
                102L, "minecraft:overworld",
                new LocalizedNames("渋谷(地铁)", "Shibuya Metro", "", "", ""),
                Collections.emptyList(), List.of(new StationArea(10, 0, 20, 10)), Collections.emptyList()
        );
        store.upsertStation(a);
        store.upsertStation(b);

        // Linking B from A automatically adds A to B
        store.upsertStationWithBidirectionalLinks(a.withConnectedStationIds(List.of(102L)));
        assertEquals(List.of(102L), store.snapshot().station(101L).connectedStationIds);
        assertEquals(List.of(101L), store.snapshot().station(102L).connectedStationIds);

        // Removing B from A automatically removes A from B
        store.upsertStationWithBidirectionalLinks(a.withConnectedStationIds(Collections.emptyList()));
        assertTrue(store.snapshot().station(101L).connectedStationIds.isEmpty());
        assertTrue(store.snapshot().station(102L).connectedStationIds.isEmpty());

        // Re-link and delete B -> dangling link removed from A
        store.upsertStationWithBidirectionalLinks(a.withConnectedStationIds(List.of(102L)));
        assertTrue(store.removeStation(102L));
        assertTrue(store.snapshot().station(101L).connectedStationIds.isEmpty());
    }

    @Test
    void diagramPatternExpansionPersistenceAndPartialDestinationPlatforms(@TempDir Path tmp) throws Exception {
        // 1. Repeating cycle pattern expansion (07:00..08:00 every 20 min, 2 slots per cycle)
        final DiagramPattern.PatternSlot slotExp = new DiagramPattern.PatternSlot(
                0, "svc_exp", false, 10, 0L, 0L, "", "M", 701, 2
        );
        final DiagramPattern.PatternSlot slotLoc = new DiagramPattern.PatternSlot(
                5 * 60, "svc_loc", false, 8, 0L, 300L, "", "K", 702, 2
        );
        final DiagramPattern pat = new DiagramPattern(
                "pat_rush", "早高峰", 7 * 3600, 8 * 3600, 20 * 60, List.of(slotExp, slotLoc)
        );
        final List<DiagramTrip> expanded = pat.expandToTrips();
        // Cycles at 07:00 (2), 07:20 (2), 07:40 (2), 08:00 (only +0m fits <= 08:00 -> 1) = 7 trips
        assertEquals(7, expanded.size());
        assertEquals(7 * 3600, expanded.get(0).departureSeconds);
        assertEquals("701M", expanded.get(0).trainNumber);
        assertEquals(7 * 3600 + 300, expanded.get(1).departureSeconds);
        assertEquals("702K", expanded.get(1).trainNumber);
        assertEquals(300L, expanded.get(1).destinationStationId);

        // 1b. M:SS offset parsing & formatting relative to cycle 0:00
        assertEquals(210, DiagramPattern.parseOffsetSeconds("3:30", -1));
        assertEquals(300, DiagramPattern.parseOffsetSeconds("5", -1));
        assertEquals("3:30", DiagramPattern.formatOffsetMSS(210));
        assertEquals("20:00", DiagramPattern.formatOffsetMSS(1200));

        // 1c. Fixed-sequence cycle mode (MODE_SEQUENCE: per-slot M:SS offsets without cycle box)
        final DiagramPattern.PatternSlot seqExp = new DiagramPattern.PatternSlot(
                6 * 60, "svc_exp", false, 10, 0L, 0L, "", "M", 701, 2
        );
        final DiagramPattern.PatternSlot seqLoc = new DiagramPattern.PatternSlot(
                4 * 60, "svc_loc", false, 8, 0L, 300L, "", "K", 702, 2
        );
        final DiagramPattern seqPat = new DiagramPattern(
                "pat_seq", "", DiagramPattern.MODE_SEQUENCE, false, 9 * 3600, 9 * 3600 + 20 * 60, 5 * 60,
                List.of(seqExp, seqLoc)
        );
        assertEquals("09:00-09:20", seqPat.displayRangeName());
        final List<DiagramTrip> seqTrips = seqPat.expandToTrips();
        // 09:00 (exp), 09:04 (loc), 09:10 (exp), 09:14 (loc), 09:20 (exp) = 5 trips
        assertEquals(5, seqTrips.size());
        assertEquals(9 * 3600, seqTrips.get(0).departureSeconds);
        assertEquals(9 * 3600 + 240, seqTrips.get(1).departureSeconds);
        assertEquals(9 * 3600 + 600, seqTrips.get(2).departureSeconds);
        assertEquals("svc_exp", seqTrips.get(0).serviceId);
        assertEquals("svc_loc", seqTrips.get(1).serviceId);
        assertEquals(300L, seqTrips.get(1).destinationStationId);
        assertEquals("svc_exp", seqTrips.get(2).serviceId);
        assertEquals("703M", seqTrips.get(2).trainNumber);

        // 2. Partial origin..destination platform resolution
        final List<LineStop> stops = List.of(
                new LineStop(100L, 1001L, 1002L),
                new LineStop(200L, 2001L, 2002L),
                new LineStop(300L, 3001L, 3002L),
                new LineStop(400L, 4001L, 4002L)
        );
        // Short-turn local terminating at station 300
        final List<Long> shortDown = StationMtrBridge.resolveDiagramPlatformSequence(
                stops, Collections.emptySet(), false, 0, 0L, 300L
        );
        assertEquals(List.of(1001L, 2001L, 3001L), shortDown);
        // Express skipping station 200 in up direction from 400 to 100
        final List<Long> expUp = StationMtrBridge.resolveDiagramPlatformSequence(
                stops, Set.of(100L, 300L, 400L), true, 0, 400L, 100L
        );
        assertEquals(List.of(4002L, 3002L, 1002L), expUp);

        // 3. Persistence & GZIP bundle round-trip
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();
        final DiagramRecord dia = new DiagramRecord(
                "dia_weekday", "line_jy", "平日ダイヤ", true,
                expanded, List.of(pat),
                Map.of("k1", 5001L), Map.of("k1", 6001L)
        );
        store.replaceDiagram(dia);

        final byte[] gz = StationDataNetwork.gzip(store.snapshot().toBundleJson());
        final StationDataSnapshot decoded = StationDataSnapshot.fromBundleJson(StationDataNetwork.gunzip(gz));
        assertNotNull(decoded.diagram("dia_weekday"));
        assertEquals(7, decoded.diagram("dia_weekday").trips.size());
        assertEquals(1, decoded.diagram("dia_weekday").patterns.size());
        assertEquals(6001L, decoded.diagram("dia_weekday").depotBindings.get("k1"));

        final StationDataStore reloaded = new StationDataStore(tmp);
        reloaded.loadFromDisk();
        assertEquals(dia, reloaded.snapshot().diagram("dia_weekday"));
    }

    @Test
    void sidingRebalanceKeepsUnchangedRedistributesOnChangeAndHandlesShortage(@TempDir Path tmp) throws Exception {
        final List<Long> pool = List.of(9001L, 9002L, 9003L, 9004L);
        final Map<String, Integer> counts = Map.of("exp", 20, "loc", 10);

        // Initial rebalance: 4 sidings across exp (20) & loc (10)
        final Map<String, List<Long>> first = StationMtrBridge.rebalanceSidingAssignments(
                Set.of("exp", "loc"), counts, pool, Collections.emptyMap()
        );
        assertEquals(1, first.get("loc").size());
        assertEquals(3, first.get("exp").size());

        // Same active keys -> kept verbatim (zero rebalance)
        final Map<String, List<Long>> unchanged = StationMtrBridge.rebalanceSidingAssignments(
                Set.of("exp", "loc"), Map.of("exp", 99, "loc", 1), pool, first
        );
        assertEquals(first, unchanged);

        // Adding a new key triggers full rebalance with no duplicate siding IDs
        final Map<String, List<Long>> added = StationMtrBridge.rebalanceSidingAssignments(
                Set.of("exp", "loc", "rap"), Map.of("exp", 20, "loc", 10, "rap", 15), pool, first
        );
        assertEquals(3, added.size());
        assertTrue(added.get("exp").size() >= 1);
        assertTrue(added.get("loc").size() >= 1);
        assertTrue(added.get("rap").size() >= 1);
        final java.util.Set<Long> unique = new java.util.HashSet<>();
        for (List<Long> list : added.values()) {
            for (Long sid : list) {
                assertTrue(unique.add(sid), "Siding must never be assigned to two groups");
            }
        }
        assertEquals(4, unique.size());

        // Shortage: only 2 sidings for 3 groups -> highest traffic gets them, lowest left unassigned
        final Map<String, List<Long>> shortage = StationMtrBridge.rebalanceSidingAssignments(
                Set.of("exp", "loc", "rap"), Map.of("exp", 20, "rap", 15, "loc", 5),
                List.of(9001L, 9002L), added
        );
        assertEquals(2, shortage.size());
        assertTrue(shortage.containsKey("exp"));
        assertTrue(shortage.containsKey("rap"));
        assertFalse(shortage.containsKey("loc"));

        // JSON persistence round-trip for sidingAssignments
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();
        final DiagramRecord dia = new DiagramRecord(
                "dia_siding", "line_jy", "平日ダイヤ", true, 777L,
                Collections.emptyList(), Collections.emptyList(),
                Map.of("exp", 5001L), Map.of("exp", 6001L), added
        );
        store.replaceDiagram(dia);
        final StationDataStore reloaded = new StationDataStore(tmp);
        reloaded.loadFromDisk();
        assertEquals(added, reloaded.snapshot().diagram("dia_siding").sidingAssignments);
    }
}
