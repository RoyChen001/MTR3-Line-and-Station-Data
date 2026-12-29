package com.stationdata.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable snapshot of all stations and lines, safe for lock-free concurrent reads across
 * server, render, PIDS async, and script threads.
 */
public final class StationDataSnapshot {
    public static final StationDataSnapshot EMPTY = new StationDataSnapshot(0L, Collections.emptyMap(), Collections.emptyMap());
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public final long version;
    public final Map<Long, StationRecord> stations;
    public final Map<String, LineRecord> lines;

    private final Map<Long, LineRecord> routeIdToLine;
    private final Map<String, List<StationRecord>> interchangeGroups;

    public StationDataSnapshot(long version, Map<Long, StationRecord> stations, Map<String, LineRecord> lines) {
        this.version = version;

        final Map<Long, StationRecord> stCopy = new LinkedHashMap<>();
        if (stations != null) {
            stCopy.putAll(stations);
        }
        this.stations = Collections.unmodifiableMap(stCopy);

        final Map<String, LineRecord> lnCopy = new LinkedHashMap<>();
        if (lines != null) {
            for (Map.Entry<String, LineRecord> e : lines.entrySet()) {
                final LineRecord rec = e.getValue();
                if (rec != null && !rec.lineId.isEmpty()) {
                    lnCopy.put(rec.lineId, rec);
                }
            }
        }
        this.lines = Collections.unmodifiableMap(lnCopy);

        final Map<Long, LineRecord> routeIndex = new HashMap<>();
        for (LineRecord line : this.lines.values()) {
            for (Long routeId : line.routeIds) {
                if (routeId != null && routeId != 0L) {
                    routeIndex.putIfAbsent(routeId, line);
                }
            }
        }
        this.routeIdToLine = Collections.unmodifiableMap(routeIndex);

        final Map<String, List<StationRecord>> groups = new HashMap<>();
        for (StationRecord st : this.stations.values()) {
            if (!st.interchangeGroup.isEmpty()) {
                groups.computeIfAbsent(st.interchangeGroup, k -> new ArrayList<>()).add(st);
            }
        }
        final Map<String, List<StationRecord>> frozenGroups = new HashMap<>();
        for (Map.Entry<String, List<StationRecord>> e : groups.entrySet()) {
            frozenGroups.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
        }
        this.interchangeGroups = Collections.unmodifiableMap(frozenGroups);
    }

    public StationRecord station(long stationId) {
        return stations.get(stationId);
    }

    public LineRecord line(String lineIdOrKey) {
        if (lineIdOrKey == null || lineIdOrKey.isBlank()) {
            return null;
        }
        final String trimmed = lineIdOrKey.trim();
        final LineRecord exact = lines.get(trimmed);
        if (exact != null) {
            return exact;
        }
        if (StationNumbering.isDefaultKey(trimmed)) {
            return null;
        }
        for (LineRecord rec : lines.values()) {
            if (!rec.numberingKey.isEmpty() && rec.numberingKey.equalsIgnoreCase(trimmed)) {
                return rec;
            }
        }
        return null;
    }

    public LineRecord lineForRoute(long routeId) {
        return routeId == 0L ? null : routeIdToLine.get(routeId);
    }

    /**
     * Exact Numbering lookup by lineKey. Strictly returns null for "default" / blank / unknown.
     */
    public StationNumbering numberingFor(long stationId, String lineKey) {
        if (StationNumbering.isDefaultKey(lineKey)) {
            return null;
        }
        final StationRecord st = stations.get(stationId);
        return st == null ? null : st.numberingFor(lineKey);
    }

    /**
     * Resolves line via routeId -> lines.json (unique lineId), then returns that station's Numbering
     * for that line's numberingKey.
     */
    public StationNumbering numberingForRoute(long stationId, long routeId) {
        final LineRecord line = lineForRoute(routeId);
        if (line == null || line.numberingKey.isEmpty()) {
            return null;
        }
        return numberingFor(stationId, line.numberingKey);
    }

    public List<StationRecord> interchangeStations(long stationId) {
        final StationRecord st = stations.get(stationId);
        if (st == null) {
            return Collections.emptyList();
        }
        if (st.interchangeGroup.isEmpty()) {
            return List.of(st);
        }
        return interchangeGroups.getOrDefault(st.interchangeGroup, List.of(st));
    }

    // ------------------------------------------------------------------
    // JSON Serialization (stations.json, lines.json, and network bundle)
    // ------------------------------------------------------------------

    public String stationsToJson() {
        return GSON.toJson(stationsToJsonObject(this.stations));
    }

    public String linesToJson() {
        final JsonObject root = new JsonObject();
        root.add("lines", linesToJsonObject(this.lines));
        return GSON.toJson(root);
    }

    public String toBundleJson() {
        final JsonObject root = new JsonObject();
        root.addProperty("version", version);
        root.add("stations", stationsToJsonObject(this.stations));
        root.add("lines", linesToJsonObject(this.lines));
        return GSON.toJson(root);
    }

    public static StationDataSnapshot fromBundleJson(String json) {
        if (json == null || json.isBlank()) {
            return EMPTY;
        }
        final JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        final long ver = root.has("version") ? root.get("version").getAsLong() : 1L;
        final Map<Long, StationRecord> st = root.has("stations") && root.get("stations").isJsonObject()
                ? parseStationsObject(root.getAsJsonObject("stations"))
                : Collections.emptyMap();
        final Map<String, LineRecord> ln = root.has("lines") && root.get("lines").isJsonObject()
                ? parseLinesObject(root.getAsJsonObject("lines"))
                : Collections.emptyMap();
        return new StationDataSnapshot(ver, st, ln);
    }

    public static Map<Long, StationRecord> parseStationsJson(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        final JsonElement parsed = JsonParser.parseString(json);
        if (!parsed.isJsonObject()) {
            return new LinkedHashMap<>();
        }
        final JsonObject obj = parsed.getAsJsonObject();
        if (obj.has("stations") && obj.get("stations").isJsonObject()) {
            return parseStationsObject(obj.getAsJsonObject("stations"));
        }
        return parseStationsObject(obj);
    }

    public static Map<String, LineRecord> parseLinesJson(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        final JsonElement parsed = JsonParser.parseString(json);
        if (!parsed.isJsonObject()) {
            return new LinkedHashMap<>();
        }
        final JsonObject obj = parsed.getAsJsonObject();
        if (obj.has("lines") && obj.get("lines").isJsonObject()) {
            return parseLinesObject(obj.getAsJsonObject("lines"));
        }
        return parseLinesObject(obj);
    }

    public static JsonObject stationsToJsonObject(Map<Long, StationRecord> map) {
        final JsonObject out = new JsonObject();
        for (StationRecord st : map.values()) {
            out.add(String.valueOf(st.stationId), stationToJson(st));
        }
        return out;
    }

    public static JsonObject stationToJson(StationRecord st) {
        final JsonObject o = new JsonObject();
        if (!st.mtrName.isEmpty()) {
            o.addProperty("_mtrName", st.mtrName);
        }
        if (!st.dimension.isEmpty()) {
            o.addProperty("dimension", st.dimension);
        }
        o.add("names", namesToJson(st.names));
        if (!st.interchangeGroup.isEmpty()) {
            o.addProperty("interchangeGroup", st.interchangeGroup);
        }
        if (!st.areas.isEmpty()) {
            final JsonArray arr = new JsonArray();
            for (StationArea a : st.areas) {
                final JsonObject ao = new JsonObject();
                ao.addProperty("x1", a.minX);
                ao.addProperty("z1", a.minZ);
                ao.addProperty("x2", a.maxX);
                ao.addProperty("z2", a.maxZ);
                if (a.minY != null) ao.addProperty("minY", a.minY);
                if (a.maxY != null) ao.addProperty("maxY", a.maxY);
                arr.add(ao);
            }
            o.add("areas", arr);
        }
        final JsonObject nums = new JsonObject();
        for (StationNumbering n : st.numberings.values()) {
            final JsonObject no = new JsonObject();
            no.addProperty("numbering", n.numbering);
            if (!n.shape.isEmpty()) no.addProperty("shape", n.shape);
            if (!n.ringColor.isEmpty()) no.addProperty("ringColor", n.ringColor);
            if (!n.bgColor.isEmpty()) no.addProperty("bgColor", n.bgColor);
            if (!n.textColor.isEmpty()) no.addProperty("textColor", n.textColor);
            nums.add(n.lineKey, no);
        }
        o.add("numberings", nums);
        return o;
    }

    public static StationRecord parseStationEntry(long stationId, JsonObject o) {
        final String mtrName = optString(o, "_mtrName");
        final String dim = optString(o, "dimension");
        final LocalizedNames names = o.has("names") && o.get("names").isJsonObject()
                ? parseNames(o.getAsJsonObject("names"))
                : LocalizedNames.parseFromMtr(mtrName);
        final String group = optString(o, "interchangeGroup");

        final List<StationArea> areas = new ArrayList<>();
        if (o.has("areas") && o.get("areas").isJsonArray()) {
            for (JsonElement elem : o.getAsJsonArray("areas")) {
                if (!elem.isJsonObject()) continue;
                final JsonObject ao = elem.getAsJsonObject();
                if (ao.has("x1") && ao.has("z1") && ao.has("x2") && ao.has("z2")) {
                    final Integer minY = ao.has("minY") && ao.get("minY").isJsonPrimitive() ? ao.get("minY").getAsInt() : null;
                    final Integer maxY = ao.has("maxY") && ao.get("maxY").isJsonPrimitive() ? ao.get("maxY").getAsInt() : null;
                    areas.add(new StationArea(
                            ao.get("x1").getAsInt(),
                            ao.get("z1").getAsInt(),
                            ao.get("x2").getAsInt(),
                            ao.get("z2").getAsInt(),
                            minY, maxY));
                }
            }
        }

        final Map<String, StationNumbering> nums = new LinkedHashMap<>();
        if (o.has("numberings") && o.get("numberings").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("numberings").entrySet()) {
                final String key = e.getKey().trim();
                if (StationNumbering.isDefaultKey(key)) {
                    continue;
                }
                final JsonElement val = e.getValue();
                if (val.isJsonPrimitive()) {
                    final String strVal = val.getAsString().trim();
                    if (!strVal.isEmpty()) {
                        nums.put(key, new StationNumbering(key, strVal, "", "", "", ""));
                    }
                } else if (val.isJsonObject()) {
                    final JsonObject no = val.getAsJsonObject();
                    final String numStr = optString(no, "numbering");
                    if (!numStr.isEmpty()) {
                        nums.put(key, new StationNumbering(
                                key,
                                numStr,
                                optString(no, "shape"),
                                optString(no, "ringColor"),
                                optString(no, "bgColor"),
                                optString(no, "textColor")
                        ));
                    }
                }
            }
        }
        return new StationRecord(stationId, dim, mtrName, names, group, areas, nums);
    }

    private static Map<Long, StationRecord> parseStationsObject(JsonObject obj) {
        final Map<Long, StationRecord> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            if (entry.getKey().startsWith("_") || !entry.getValue().isJsonObject()) {
                continue;
            }
            try {
                final long id = Long.parseLong(entry.getKey().trim());
                out.put(id, parseStationEntry(id, entry.getValue().getAsJsonObject()));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static JsonObject linesToJsonObject(Map<String, LineRecord> map) {
        final JsonObject out = new JsonObject();
        for (LineRecord line : map.values()) {
            out.add(line.lineId, lineToJson(line));
        }
        return out;
    }

    public static JsonObject lineToJson(LineRecord line) {
        final JsonObject o = new JsonObject();
        if (!line.numberingKey.isEmpty()) {
            o.addProperty("numbering", line.numberingKey);
        }
        if (!line.names.isEmpty()) {
            o.add("names", namesToJson(line.names));
        }
        if (!line.shape.isEmpty() || !line.ringColor.isEmpty() || !line.bgColor.isEmpty() || !line.textColor.isEmpty()) {
            final JsonObject badge = new JsonObject();
            if (!line.shape.isEmpty()) badge.addProperty("shape", line.shape);
            if (!line.ringColor.isEmpty()) badge.addProperty("ringColor", line.ringColor);
            if (!line.bgColor.isEmpty()) badge.addProperty("bgColor", line.bgColor);
            if (!line.textColor.isEmpty()) badge.addProperty("textColor", line.textColor);
            o.add("badge", badge);
        }
        if (!line.transportMode.isEmpty()) {
            o.addProperty("transportMode", line.transportMode);
        }
        if (!line.stops.isEmpty()) {
            final JsonArray stopsArr = new JsonArray();
            for (LineStop stop : line.stops) {
                final JsonObject so = new JsonObject();
                if (stop.stationId != 0L) so.addProperty("stationId", stop.stationId);
                if (stop.downPlatformId != 0L) so.addProperty("downPlatformId", stop.downPlatformId);
                if (stop.upPlatformId != 0L) so.addProperty("upPlatformId", stop.upPlatformId);
                if (!stop.downByCars.isEmpty()) {
                    so.add("downByCars", carMapToJson(stop.downByCars));
                }
                if (!stop.upByCars.isEmpty()) {
                    so.add("upByCars", carMapToJson(stop.upByCars));
                }
                stopsArr.add(so);
            }
            o.add("stops", stopsArr);
        }
        if (!line.services.isEmpty()) {
            final JsonArray svcArr = new JsonArray();
            for (LineService svc : line.services) {
                final JsonObject so = new JsonObject();
                so.addProperty("id", svc.id);
                so.add("names", namesToJson(svc.names));
                if (!svc.routeNameOverride.isEmpty()) so.addProperty("routeNameOverride", svc.routeNameOverride);
                if (!svc.color.isEmpty()) so.addProperty("color", svc.color);
                so.addProperty("directionMode", svc.directionMode);
                if (!svc.carCounts.isEmpty()) {
                    final JsonArray cars = new JsonArray();
                    for (Integer c : svc.carCounts) {
                        cars.add(c);
                    }
                    so.add("carCounts", cars);
                }
                final JsonArray sids = new JsonArray();
                for (Long sid : svc.stopStationIds) {
                    sids.add(sid);
                }
                so.add("stopStationIds", sids);
                so.addProperty("routeType", svc.routeType);
                so.addProperty("isLightRailRoute", svc.isLightRailRoute);
                so.addProperty("isHidden", svc.isHidden);
                so.addProperty("disableNextStationAnnouncements", svc.disableNextStationAnnouncements);
                so.addProperty("circularState", svc.circularState);
                if (!svc.mtrRouteIds.isEmpty()) {
                    final JsonObject rmap = new JsonObject();
                    for (Map.Entry<String, Long> e : svc.mtrRouteIds.entrySet()) {
                        rmap.addProperty(e.getKey(), e.getValue());
                    }
                    so.add("mtrRouteIds", rmap);
                }
                svcArr.add(so);
            }
            o.add("services", svcArr);
        }
        final JsonArray rids = new JsonArray();
        for (Long rid : line.routeIds) {
            rids.add(rid);
        }
        o.add("routeIds", rids);
        if (!line.extensions.isEmpty()) {
            o.add("extensions", GSON.toJsonTree(line.extensions));
        }
        return o;
    }

    private static JsonObject carMapToJson(Map<Integer, Long> map) {
        final JsonObject obj = new JsonObject();
        for (Map.Entry<Integer, Long> e : map.entrySet()) {
            obj.addProperty(String.valueOf(e.getKey()), e.getValue());
        }
        return obj;
    }

    private static Map<Integer, Long> parseCarMap(JsonObject obj) {
        if (obj == null) {
            return Collections.emptyMap();
        }
        final Map<Integer, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            if (!e.getValue().isJsonPrimitive()) continue;
            try {
                final int cars = Integer.parseInt(e.getKey().trim());
                final long pid = e.getValue().getAsLong();
                if (cars > 0 && pid != 0L) {
                    out.put(cars, pid);
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static LineRecord parseLineEntry(String lineId, JsonObject o) {
        // Backward compatible with v1 numberingKey / symbol fields
        String numbering = optString(o, "numbering");
        if (numbering.isEmpty()) numbering = optString(o, "numberingKey");
        if (numbering.isEmpty()) numbering = optString(o, "symbol");

        final LocalizedNames names = o.has("names") && o.get("names").isJsonObject()
                ? parseNames(o.getAsJsonObject("names"))
                : LocalizedNames.EMPTY;
        String shape = "";
        String ringColor = "";
        String bgColor = "";
        String textColor = "";
        if (o.has("badge") && o.get("badge").isJsonObject()) {
            final JsonObject b = o.getAsJsonObject("badge");
            shape = optString(b, "shape");
            ringColor = optString(b, "ringColor");
            bgColor = optString(b, "bgColor");
            textColor = optString(b, "textColor");
        }
        final String transportMode = optString(o, "transportMode");

        // Track v1 platformId -> stationId mapping for seamless service migration
        final Map<Long, Long> v1PlatformToStation = new HashMap<>();
        final List<LineStop> stops = new ArrayList<>();
        if (o.has("stops") && o.get("stops").isJsonArray()) {
            for (JsonElement elem : o.getAsJsonArray("stops")) {
                if (!elem.isJsonObject()) continue;
                final JsonObject so = elem.getAsJsonObject();
                final long sid = optLong(so, "stationId");
                long downPid = optLong(so, "downPlatformId");
                final long upPid = optLong(so, "upPlatformId");
                final long legacyPid = optLong(so, "platformId");
                if (downPid == 0L && legacyPid != 0L) {
                    downPid = legacyPid;
                }
                if (legacyPid != 0L && sid != 0L) {
                    v1PlatformToStation.put(legacyPid, sid);
                }
                if (downPid != 0L && sid != 0L) {
                    v1PlatformToStation.putIfAbsent(downPid, sid);
                }
                final Map<Integer, Long> downByCars = so.has("downByCars") && so.get("downByCars").isJsonObject()
                        ? parseCarMap(so.getAsJsonObject("downByCars"))
                        : Collections.emptyMap();
                final Map<Integer, Long> upByCars = so.has("upByCars") && so.get("upByCars").isJsonObject()
                        ? parseCarMap(so.getAsJsonObject("upByCars"))
                        : Collections.emptyMap();
                if (sid != 0L || downPid != 0L || upPid != 0L) {
                    stops.add(new LineStop(sid, downPid, upPid, downByCars, upByCars));
                }
            }
        }

        final List<LineService> services = new ArrayList<>();
        if (o.has("services") && o.get("services").isJsonArray()) {
            for (JsonElement elem : o.getAsJsonArray("services")) {
                if (!elem.isJsonObject()) continue;
                final JsonObject so = elem.getAsJsonObject();

                // Multilingual names (v2) with v1 single "name" migration
                final LocalizedNames svcNames = so.has("names") && so.get("names").isJsonObject()
                        ? parseNames(so.getAsJsonObject("names"))
                        : LocalizedNames.parseFromMtr(optString(so, "name"));

                final String dirMode = so.has("directionMode")
                        ? optString(so, "directionMode")
                        : LineService.DIR_DOWN; // v1 services were single-direction

                final List<Integer> carCounts = new ArrayList<>();
                if (so.has("carCounts") && so.get("carCounts").isJsonArray()) {
                    for (JsonElement ce : so.getAsJsonArray("carCounts")) {
                        if (ce.isJsonPrimitive()) {
                            try {
                                final int c = ce.getAsInt();
                                if (c > 0) carCounts.add(c);
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }

                // v2 stopStationIds with v1 stopPlatformIds migration
                final List<Long> stopStationIds = new ArrayList<>();
                if (so.has("stopStationIds") && so.get("stopStationIds").isJsonArray()) {
                    for (JsonElement pe : so.getAsJsonArray("stopStationIds")) {
                        if (pe.isJsonPrimitive()) {
                            try {
                                final long v = pe.getAsLong();
                                if (v != 0L) stopStationIds.add(v);
                            } catch (Exception ignored) {
                            }
                        }
                    }
                } else if (so.has("stopPlatformIds") && so.get("stopPlatformIds").isJsonArray()) {
                    final Set<Long> migratedSids = new LinkedHashSet<>();
                    for (JsonElement pe : so.getAsJsonArray("stopPlatformIds")) {
                        if (pe.isJsonPrimitive()) {
                            try {
                                final long pid = pe.getAsLong();
                                final Long mappedSid = v1PlatformToStation.get(pid);
                                if (mappedSid != null && mappedSid != 0L) {
                                    migratedSids.add(mappedSid);
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    }
                    stopStationIds.addAll(migratedSids);
                }

                // v2 mtrRouteIds map with v1 single mtrRouteId migration
                final Map<String, Long> mtrRouteIds = new LinkedHashMap<>();
                if (so.has("mtrRouteIds") && so.get("mtrRouteIds").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> re : so.getAsJsonObject("mtrRouteIds").entrySet()) {
                        if (re.getValue().isJsonPrimitive()) {
                            try {
                                final long rid = re.getValue().getAsLong();
                                if (rid != 0L) {
                                    mtrRouteIds.put(re.getKey().trim(), rid);
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    }
                } else {
                    final long legacyRid = optLong(so, "mtrRouteId");
                    if (legacyRid != 0L) {
                        mtrRouteIds.put(LineService.routeSlotKey(false, 0), legacyRid);
                    }
                }

                services.add(new LineService(
                        optString(so, "id"),
                        svcNames,
                        optString(so, "routeNameOverride"),
                        optString(so, "color"),
                        dirMode,
                        carCounts,
                        stopStationIds,
                        optString(so, "routeType"),
                        optBoolean(so, "isLightRailRoute", true),
                        optBoolean(so, "isHidden", false),
                        optBoolean(so, "disableNextStationAnnouncements", false),
                        optString(so, "circularState"),
                        mtrRouteIds
                ));
            }
        }

        final Set<Long> routeIds = new LinkedHashSet<>();
        if (o.has("routeIds") && o.get("routeIds").isJsonArray()) {
            for (JsonElement elem : o.getAsJsonArray("routeIds")) {
                if (elem.isJsonPrimitive()) {
                    try {
                        routeIds.add(elem.getAsLong());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        Map<String, Object> ext = Collections.emptyMap();
        if (o.has("extensions") && o.get("extensions").isJsonObject()) {
            ext = GSON.fromJson(o.get("extensions"), Map.class);
        }
        return new LineRecord(lineId, numbering, names, shape, ringColor, bgColor, textColor,
                transportMode, stops, services, routeIds, ext);
    }

    private static Map<String, LineRecord> parseLinesObject(JsonObject obj) {
        final Map<String, LineRecord> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            final String lineId = entry.getKey().trim();
            if (lineId.isEmpty() || lineId.startsWith("_") || !entry.getValue().isJsonObject()) {
                continue;
            }
            out.put(lineId, parseLineEntry(lineId, entry.getValue().getAsJsonObject()));
        }
        return out;
    }

    private static long optLong(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
            return 0L;
        }
        try {
            return o.get(key).getAsLong();
        } catch (Exception e) {
            return 0L;
        }
    }

    private static boolean optBoolean(JsonObject o, String key, boolean fallback) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return o.get(key).getAsBoolean();
        } catch (Exception e) {
            return fallback;
        }
    }

    private static JsonObject namesToJson(LocalizedNames n) {
        final JsonObject o = new JsonObject();
        o.addProperty("ja", n.ja);
        o.addProperty("en", n.en);
        if (!n.zh.isEmpty()) o.addProperty("zh", n.zh);
        if (!n.ko.isEmpty()) o.addProperty("ko", n.ko);
        if (!n.ruby.isEmpty()) o.addProperty("ruby", n.ruby);
        return o;
    }

    private static LocalizedNames parseNames(JsonObject o) {
        return new LocalizedNames(
                optString(o, "ja"),
                optString(o, "en"),
                optString(o, "zh"),
                optString(o, "ko"),
                optString(o, "ruby")
        );
    }

    private static String optString(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
            return "";
        }
        try {
            return o.get(key).getAsString().trim();
        } catch (Exception e) {
            return "";
        }
    }
}
