package com.stationdata;

import com.stationdata.api.NumberingView;
import com.stationdata.api.StationDataApi;
import com.stationdata.api.StationView;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.core.StationDataStore;
import com.stationdata.data.LineRecord;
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
                "F", "F",
                new LocalizedNames("副都心線", "Fukutoshin Line", "副都心线", "후쿠토신선", ""),
                "circle", "#9C5E31", "#FFFFFF", "",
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
                "JY", "JY",
                new LocalizedNames("山手線", "Yamanote Line", "山手线", "야마노테선", ""),
                "square", "#9ACD32", "#FFFFFF", "",
                Set.of(101L, 102L),
                Map.of("operator", "JR East")
        ));

        // Disk reload round-trip
        final StationDataStore reloaded = new StationDataStore(tmp);
        final StationDataSnapshot diskSnap = reloaded.loadFromDisk();
        assertEquals(st, diskSnap.station(777L));
        assertEquals("JY-01", diskSnap.numberingForRoute(777L, 101L).numbering);

        // GZIP bundle network round-trip
        final byte[] gz = StationDataNetwork.gzip(diskSnap.toBundleJson());
        final StationDataSnapshot decoded = StationDataSnapshot.fromBundleJson(StationDataNetwork.gunzip(gz));
        assertEquals(diskSnap.version, decoded.version);
        assertEquals(st, decoded.station(777L));
        assertEquals("JR East", decoded.line("JY").extensions.get("operator"));

        // Line rename (replaceLine) and deletion (removeLine) persistence
        final LineRecord renamedLine = new LineRecord(
                "JK", "JK",
                new LocalizedNames("京浜東北線", "Keihin-Tohoku Line", "", "", ""),
                "square", "#00B2E5", "#FFFFFF", "",
                Set.of(101L, 102L, 103L),
                Map.of("operator", "JR East")
        );
        final StationDataSnapshot afterRename = reloaded.replaceLine("JY", renamedLine);
        assertNull(afterRename.line("JY"));
        assertNotNull(afterRename.line("JK"));
        assertEquals("JK", afterRename.lineForRoute(103L).lineKey);

        assertTrue(reloaded.removeLine("JK"));
        assertNull(reloaded.snapshot().line("JK"));
        assertNull(reloaded.snapshot().lineForRoute(101L));
    }
}
