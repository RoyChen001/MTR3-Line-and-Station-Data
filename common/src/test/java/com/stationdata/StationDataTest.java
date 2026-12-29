package com.stationdata;

import com.stationdata.api.NumberingView;
import com.stationdata.api.StationDataApi;
import com.stationdata.api.StationView;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.core.StationDataStore;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class StationDataTest {

    @AfterEach
    void cleanup() {
        StationDataRuntime.detachServer();
        StationDataRuntime.resetClient();
    }

    @Test
    void reconcileDeduplicatesAndSyncsAddEditDeleteInRealTime(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        final List<StationDataStore.MtrStationBrief> initial = List.of(
                new StationDataStore.MtrStationBrief(1001L, "渋谷|Shibuya", new StationArea(-10, -10, 10, 10)),
                new StationDataStore.MtrStationBrief(1002L, "新宿|Shinjuku", new StationArea(100, 100, 140, 140))
        );

        // First scan adds both stations
        final StationDataStore.ReconcileResult r1 = store.reconcileDimension("minecraft:overworld", initial);
        assertTrue(r1.changed);
        assertEquals(2, r1.added);
        assertEquals(2, r1.snapshot.stations.size());

        // Repeated scans MUST NOT duplicate
        final StationDataStore.ReconcileResult r2 = store.reconcileDimension("minecraft:overworld", initial);
        assertFalse(r2.changed);
        assertEquals(0, r2.added);
        assertEquals(2, r2.snapshot.stations.size());

        final StationDataStore.ReconcileResult r3 = store.reconcileDimension("minecraft:overworld", initial);
        assertFalse(r3.changed);
        assertEquals(2, r3.snapshot.stations.size());

        // User edits Shibuya with 4-lang, ruby, and Numbering
        final Map<String, StationNumbering> nums = new LinkedHashMap<>();
        nums.put("JY", new StationNumbering("JY", "JY-20", "square", "#9ACD32", "#FFFFFF", ""));
        nums.put("F", new StationNumbering("F", "F-16", "circle", "#9C5E31", "#FFFFFF", ""));
        final StationRecord edited = new StationRecord(
                1001L, "minecraft:overworld", "渋谷|Shibuya",
                new LocalizedNames("渋谷", "Shibuya", "涩谷", "시부야", "しぶや"),
                "shibuya",
                List.of(new StationArea(-10, -10, 10, 10)),
                nums
        );
        store.upsertStation(edited);

        // External MTR rename updates ja/en while preserving zh/ko/ruby/numberings/group
        final List<StationDataStore.MtrStationBrief> renamed = List.of(
                new StationDataStore.MtrStationBrief(1001L, "渋谷新|Shibuya New", new StationArea(-10, -10, 10, 10)),
                new StationDataStore.MtrStationBrief(1002L, "新宿|Shinjuku", new StationArea(100, 100, 140, 140))
        );
        final StationDataStore.ReconcileResult r4 = store.reconcileDimension("minecraft:overworld", renamed);
        assertTrue(r4.changed);
        assertEquals(1, r4.updated);
        final StationRecord afterRename = r4.snapshot.station(1001L);
        assertEquals("渋谷新", afterRename.names.ja);
        assertEquals("Shibuya New", afterRename.names.en);
        assertEquals("涩谷", afterRename.names.zh);
        assertEquals("시부야", afterRename.names.ko);
        assertEquals("しぶや", afterRename.names.ruby);
        assertEquals("shibuya", afterRename.interchangeGroup);
        assertEquals("JY-20", afterRename.numberingFor("JY").numbering);

        // Add another dimension station so we verify dimension-scoped deletion
        store.reconcileDimension("minecraft:the_nether", List.of(
                new StationDataStore.MtrStationBrief(2001L, "地獄|Nether", null)
        ));
        assertEquals(3, store.snapshot().stations.size());

        // Real-time deletion in overworld removes 1002 but preserves 1001 and nether 2001
        final StationDataStore.ReconcileResult r5 = store.reconcileDimension("minecraft:overworld", List.of(
                new StationDataStore.MtrStationBrief(1001L, "渋谷新|Shibuya New", new StationArea(-10, -10, 10, 10))
        ));
        assertTrue(r5.changed);
        assertEquals(1, r5.removed);
        assertNull(r5.snapshot.station(1002L));
        assertNotNull(r5.snapshot.station(1001L));
        assertNotNull(r5.snapshot.station(2001L));

        // Manual entry without dimension MUST NOT be deleted when scanning another dimension
        final StationRecord manualUnassigned = new StationRecord(
                3001L, "", "品川|Shinagawa",
                new LocalizedNames("品川", "Shinagawa", "品川", "시나가와", "しながわ"),
                "", List.of(), Collections.emptyMap()
        );
        store.upsertStation(manualUnassigned);
        store.reconcileDimension("minecraft:the_end", Collections.emptyList());
        assertNotNull(store.snapshot().station(3001L));

        // Scanning its actual dimension binds dimension and preserves it
        store.reconcileDimension("minecraft:overworld", List.of(
                new StationDataStore.MtrStationBrief(1001L, "渋谷新|Shibuya New", new StationArea(-10, -10, 10, 10)),
                new StationDataStore.MtrStationBrief(3001L, "品川|Shinagawa", null)
        ));
        assertEquals("minecraft:overworld", store.snapshot().station(3001L).dimension);
        assertEquals("しながわ", store.snapshot().station(3001L).names.ruby);

        // Truly stale unassigned manual entry IS cleaned by pruneUnassignedMissing across all dimensions
        store.upsertStation(new StationRecord(
                4001L, "", "廃駅|Closed",
                new LocalizedNames("廃駅", "Closed", "", "", ""),
                "", List.of(), Collections.emptyMap()
        ));
        assertEquals(1, store.pruneUnassignedMissing(Set.of(1001L, 2001L, 3001L)));
        assertNull(store.snapshot().station(4001L));
        assertNotNull(store.snapshot().station(3001L));
    }

    @Test
    void defaultNeverReturnsNumberingAndSupportsUnlimitedMultiLineInterchange(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        // Include 5 lines + illegal "default" key (must be stripped!)
        final Map<String, StationNumbering> nums = new LinkedHashMap<>();
        nums.put("default", new StationNumbering("default", "BAD-00", "", "", "", ""));
        nums.put("JY", new StationNumbering("JY", "JY-20", "square", "#9ACD32", "#FFFFFF", ""));
        nums.put("F", new StationNumbering("F", "F-16", "circle", "#9C5E31", "#FFFFFF", ""));
        nums.put("G", new StationNumbering("G", "G-01", "circle", "#FF9500", "#FFFFFF", ""));
        nums.put("Z", new StationNumbering("Z", "Z-01", "circle", "#8F76D6", "#FFFFFF", ""));
        nums.put("DT", new StationNumbering("DT", "DT-01", "square", "#20A288", "solid", ""));

        final StationRecord jrShibuya = new StationRecord(
                10L, "minecraft:overworld", "渋谷|Shibuya",
                new LocalizedNames("渋谷", "Shibuya", "涩谷", "시부야", "しぶや"),
                "shibuya_hub", List.of(), nums
        );
        final StationRecord metroShibuya = new StationRecord(
                11L, "minecraft:overworld", "渋谷|Shibuya",
                new LocalizedNames("渋谷", "Shibuya", "涩谷", "시부야", "しぶや"),
                "shibuya_hub", List.of(), Map.of("F", nums.get("F"))
        );
        store.upsertStation(jrShibuya);
        store.upsertStation(metroShibuya);

        // One line with 3 different train-type MTR routeIds
        final LineRecord fukutoshin = new LineRecord(
                "line_f_main", "F",
                new LocalizedNames("副都心線", "Fukutoshin Line", "副都心线", "후쿠토신선", ""),
                "circle", "#9C5E31", "#FFFFFF", "", "TRAIN",
                List.of(
                        new LineStop(10L, 1001L, 1002L, Map.of(8, 1008L, 10, 1010L), Map.of(8, 2008L)),
                        new LineStop(11L, 1101L, 1102L)
                ),
                List.of(
                        new LineService("svc_local",
                                new LocalizedNames("各駅停車", "Local", "各站停车", "", ""),
                                "", "", LineService.DIR_BOTH, List.of(8, 10), List.of(10L, 11L),
                                "NORMAL", true, false, false, "NONE",
                                Map.of("DOWN:8", 9001L, "UP:8", 9002L)),
                        new LineService("svc_exp",
                                new LocalizedNames("急行", "Express", "急行", "", ""),
                                "", "#EE5A1C", LineService.DIR_DOWN, Collections.emptyList(), List.of(10L),
                                "NORMAL", true, false, false, "NONE",
                                Map.of("DOWN:0", 9003L))
                ),
                Set.of(9001L, 9002L, 9003L),
                Collections.emptyMap()
        );
        store.upsertLine(fukutoshin);

        StationDataRuntime.attachServer(store, Thread.currentThread());

        // "default" / blank / null / unmapped route ALWAYS return null
        assertNull(StationDataApi.numbering(10L, "default"));
        assertNull(StationDataApi.numbering(10L, "DEFAULT"));
        assertNull(StationDataApi.numbering(10L, ""));
        assertNull(StationDataApi.numbering(10L, null));
        assertNull(StationDataApi.numberingForRoute(10L, 99999L));

        final StationView view = StationDataApi.station(10L);
        assertNotNull(view);
        assertEquals(5, view.allNumberings().length);
        assertNull(view.numbering("default"));

        // Hyphenated Numbering preserved & parsed cleanly
        final NumberingView jy = StationDataApi.numbering(10L, "JY");
        assertNotNull(jy);
        assertEquals("JY-20", jy.numbering());
        assertEquals("JY", jy.prefix());
        assertEquals("20", jy.number());
        assertEquals("JY20", jy.compact());

        // All 3 train-type routeIds on Line F resolve to F-16
        for (long rid : new long[]{9001L, 9002L, 9003L}) {
            final NumberingView fNum = StationDataApi.numberingForRoute(10L, rid);
            assertNotNull(fNum);
            assertEquals("F-16", fNum.numbering());
        }

        // Multi-station interchange complex lookup
        final List<StationView> hub = StationDataApi.interchangeStations(10L);
        assertEquals(2, hub.size());
    }

    @Test
    void multiRectangleIrregularStationBoundsWorkPrecisely() {
        // L-shaped station: vertical wing [-120..-40, 40..180] + horizontal wing [-40..110, 90..140]
        final StationRecord lStation = new StationRecord(
                500L, "minecraft:overworld", "大手町|Otemachi",
                new LocalizedNames("大手町", "Otemachi", "", "", "おおてまち"),
                "",
                List.of(
                        new StationArea(-120, 40, -40, 180),
                        new StationArea(-40, 90, 110, 140)
                ),
                Collections.emptyMap()
        );

        // Inside vertical wing
        assertTrue(lStation.containsPoint(-80, 50));
        // Inside horizontal wing
        assertTrue(lStation.containsPoint(80, 120));
        // Inside concave cutout of enclosing AABB [-120..110, 40..180] -> MUST be false!
        assertFalse(lStation.containsPoint(50, 50));
        assertFalse(lStation.containsPoint(50, 170));

        // Enclosing AABB matches outer extremes
        final StationArea aabb = lStation.enclosingBounds();
        assertEquals(new StationArea(-120, 40, 110, 180), aabb);

        // Neighbor station sitting cleanly inside the L cutout does NOT intersect!
        final List<StationArea> neighborInCutout = List.of(new StationArea(10, 45, 90, 80));
        assertFalse(lStation.intersectsAny(neighborInCutout));

        // Neighbor overlapping horizontal wing DOES intersect
        final List<StationArea> overlapping = List.of(new StationArea(100, 100, 150, 150));
        assertTrue(lStation.intersectsAny(overlapping));
    }

    @Test
    void jsonAndGzipRoundTripPreservesAllData(@TempDir Path tmp) throws Exception {
        final StationDataStore store = new StationDataStore(tmp);
        store.loadFromDisk();

        final StationRecord st = new StationRecord(
                777L, "minecraft:overworld", "東京|Tokyo",
                new LocalizedNames("東京", "Tokyo", "东京", "도쿄", "とうきょう"),
                "tokyo_central",
                List.of(new StationArea(0, 0, 50, 50), new StationArea(50, 20, 100, 40)),
                Map.of("JY", new StationNumbering("JY", "JY-01", "square", "#9ACD32", "#FFFFFF", "#111111"))
        );
        store.upsertStation(st);
        store.upsertLine(new LineRecord(
                "line_jy_1", "JY",
                new LocalizedNames("山手線", "Yamanote Line", "山手线", "야마노테선", ""),
                "square", "#9ACD32", "#FFFFFF", "", "TRAIN",
                List.of(
                        new LineStop(777L, 2001L, 2002L, Map.of(6, 2006L, 12, 2012L), Map.of(12, 3012L)),
                        new LineStop(778L, 2101L, 2102L)
                ),
                List.of(new LineService("svc_jy_outer",
                        new LocalizedNames("外回り", "Outer", "外环", "", ""),
                        "", "", LineService.DIR_DOWN, List.of(12), List.of(777L, 778L),
                        "NORMAL", true, false, false, "CLOCKWISE",
                        Map.of("DOWN:12", 101L))),
                Set.of(101L, 102L),
                Map.of("operator", "JR East")
        ));

        // Duplicate name & duplicate Numbering symbol on a second distinct line (different lineId)
        store.upsertLine(new LineRecord(
                "line_jy_2", "JY",
                new LocalizedNames("山手線", "Yamanote Line", "山手线", "야마노테선", ""),
                "square", "#9ACD32", "#FFFFFF", "", "TRAIN",
                List.of(new LineStop(777L, 3001L, 3002L)),
                List.of(new LineService("svc_jy_inner",
                        new LocalizedNames("内回り", "Inner", "内环", "", ""),
                        "", "", LineService.DIR_UP, Collections.emptyList(), List.of(777L),
                        "NORMAL", true, false, false, "ANTICLOCKWISE",
                        Map.of("UP:0", 201L))),
                Set.of(201L),
                Collections.emptyMap()
        ));

        // Disk reload round-trip
        final StationDataStore reloaded = new StationDataStore(tmp);
        final StationDataSnapshot diskSnap = reloaded.loadFromDisk();
        assertEquals(st, diskSnap.station(777L));
        assertEquals(2, diskSnap.lines.size());
        assertEquals("line_jy_1", diskSnap.lineForRoute(101L).lineId);
        assertEquals("line_jy_2", diskSnap.lineForRoute(201L).lineId);
        assertEquals("JY-01", diskSnap.numberingForRoute(777L, 101L).numbering);
        assertEquals("JY-01", diskSnap.numberingForRoute(777L, 201L).numbering);
        assertEquals(2, diskSnap.line("line_jy_1").stops.size());
        assertEquals(1, diskSnap.line("line_jy_1").services.size());

        // Per-car-count platform resolution with fallback to default
        final LineStop tokyoStop = diskSnap.line("line_jy_1").stops.get(0);
        assertEquals(2006L, tokyoStop.resolvePlatform(false, 6));
        assertEquals(2012L, tokyoStop.resolvePlatform(false, 12));
        assertEquals(2001L, tokyoStop.resolvePlatform(false, 8));  // unconfigured carCount -> fallback to default down
        assertEquals(3012L, tokyoStop.resolvePlatform(true, 12));
        assertEquals(2002L, tokyoStop.resolvePlatform(true, 6));   // unconfigured carCount -> fallback to default up

        // Multilingual fallback & MTR name combination without requiring Japanese
        assertEquals("江东线|Koto Line", new LocalizedNames("", "Koto Line", "江东线", "", "").toMtrBilingual());
        assertEquals("江东线 各站停车|Koto Line Local", LocalizedNames.combineForMtr(
                new LocalizedNames("", "Koto Line", "江东线", "", ""),
                new LocalizedNames("", "Local", "各站停车", "", "")
        ));
        assertEquals("강동선 급행", LocalizedNames.combineForMtr(
                new LocalizedNames("", "", "", "강동선", ""),
                new LocalizedNames("", "", "", "급행", "")
        ));

        // Backward compatibility with v1 lines.json format
        final String v1Json = """
                {
                  "lines": {
                    "line_legacy1": {
                      "numberingKey": "J",
                      "symbol": "J",
                      "names": { "ja": "江東線", "en": "Koto Line" },
                      "stops": [ { "platformId": 5501, "stationId": 777 } ],
                      "services": [
                        {
                          "id": "svc_old",
                          "name": "各駅停車|Local",
                          "stopPlatformIds": [5501],
                          "mtrRouteId": 8801
                        }
                      ],
                      "routeIds": [8801]
                    }
                  }
                }
                """;
        final Map<String, LineRecord> migrated = StationDataSnapshot.parseLinesJson(v1Json);
        final LineRecord legacy = migrated.get("line_legacy1");
        assertNotNull(legacy);
        assertEquals("J", legacy.numberingKey);
        assertEquals(1, legacy.stops.size());
        assertEquals(5501L, legacy.stops.get(0).downPlatformId);
        assertEquals("各駅停車", legacy.services.get(0).names.ja);
        assertEquals("Local", legacy.services.get(0).names.en);
        assertEquals(List.of(777L), legacy.services.get(0).stopStationIds);
        assertEquals(8801L, legacy.services.get(0).mtrRouteIds.get("DOWN:0"));

        // GZIP bundle network round-trip
        final byte[] gz = StationDataNetwork.gzip(diskSnap.toBundleJson());
        final StationDataSnapshot decoded = StationDataSnapshot.fromBundleJson(StationDataNetwork.gunzip(gz));
        assertEquals(diskSnap.version, decoded.version);
        assertEquals(st, decoded.station(777L));
        assertEquals("JR East", decoded.line("line_jy_1").extensions.get("operator"));

        // Event-driven O(1) cleanup when an MTR route is deleted
        assertFalse(reloaded.onMtrRouteDeleted(999999L)); // untracked route -> no-op
        assertTrue(reloaded.onMtrRouteDeleted(101L));
        assertNull(reloaded.snapshot().lineForRoute(101L));
        assertTrue(reloaded.snapshot().line("line_jy_1").services.get(0).mtrRouteIds.isEmpty());
        assertNotNull(reloaded.snapshot().lineForRoute(102L)); // untouched route remains

        // Server route-binding merge prevents duplicate MTR Route creation across repeated saves
        final LineRecord clientResaveWithoutBindings = new LineRecord(
                "line_jy_2", "JY",
                new LocalizedNames("山手線", "Yamanote Line", "", "", ""),
                "square", "#9ACD32", "#FFFFFF", "", "TRAIN",
                List.of(new LineStop(777L, 3001L, 3002L)),
                List.of(new LineService("svc_jy_inner",
                        new LocalizedNames("内回り", "Inner", "", "", ""),
                        "", "", LineService.DIR_UP, Collections.emptyList(), List.of(777L),
                        "NORMAL", true, false, false, "ANTICLOCKWISE",
                        Collections.emptyMap())),
                Collections.emptySet(),
                Collections.emptyMap()
        );
        final LineRecord merged = StationDataNetwork.mergeServerRouteBindings(
                reloaded.snapshot(), "line_jy_2", clientResaveWithoutBindings);
        assertEquals(201L, merged.services.get(0).mtrRouteIds.get("UP:0"));
        assertTrue(merged.routeIds.contains(201L));

        // Line replacement and deletion persistence
        final LineRecord updatedLine = new LineRecord(
                "line_jy_1", "JK",
                new LocalizedNames("京浜東北線", "Keihin-Tohoku Line", "", "", ""),
                "square", "#00B2E5", "#FFFFFF", "", "TRAIN",
                Collections.emptyList(), Collections.emptyList(),
                Set.of(102L, 103L),
                Map.of("operator", "JR East")
        );
        final StationDataSnapshot afterReplace = reloaded.replaceLine("line_jy_1", updatedLine);
        assertEquals("JK", afterReplace.lineForRoute(103L).numberingKey);

        assertTrue(reloaded.removeLine("line_jy_1"));
        assertNull(reloaded.snapshot().line("line_jy_1"));
        assertNull(reloaded.snapshot().lineForRoute(103L));
        assertNotNull(reloaded.snapshot().line("line_jy_2")); // duplicate-named sibling unaffected
    }
}
