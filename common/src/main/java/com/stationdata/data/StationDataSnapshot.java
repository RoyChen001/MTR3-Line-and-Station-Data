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
                final String key = e.getKey() == null ? "" : e.getKey().trim();
                if (!StationNumbering.isDefaultKey(key) && e.getValue() != null) {
                    lnCopy.put(key, e.getValue());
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

    public LineRecord line(String lineKey) {
        if (StationNumbering.isDefaultKey(lineKey)) {
            return null;
        }
        final String trimmed = lineKey.trim();
        final LineRecord exact = lines.get(trimmed);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, LineRecord> e : lines.entrySet()) {
            if (e.getKey().equalsIgnoreCase(trimmed)) {
                return e.getValue();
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
     * Resolves lineKey via routeId -> lines.json, then returns that station's Numbering for that line.
     */
    public StationNumbering numberingForRoute(long stationId, long routeId) {
        final LineRecord line = lineForRoute(routeId);
        if (line == null) {
            return null;
        }
        return numberingFor(stationId, line.lineKey);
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
            final JsonObject o = new JsonObject();
            if (!line.names.isEmpty()) {
                o.add("names", namesToJson(line.names));
            }
            if (!line.symbol.isEmpty()) {
                o.addProperty("symbol", line.symbol);
            }
            if (!line.shape.isEmpty() || !line.ringColor.isEmpty() || !line.bgColor.isEmpty() || !line.textColor.isEmpty()) {
                final JsonObject badge = new JsonObject();
                if (!line.shape.isEmpty()) badge.addProperty("shape", line.shape);
                if (!line.ringColor.isEmpty()) badge.addProperty("ringColor", line.ringColor);
                if (!line.bgColor.isEmpty()) badge.addProperty("bgColor", line.bgColor);
                if (!line.textColor.isEmpty()) badge.addProperty("textColor", line.textColor);
                o.add("badge", badge);
            }
            final JsonArray rids = new JsonArray();
            for (Long rid : line.routeIds) {
                rids.add(rid);
            }
            o.add("routeIds", rids);
            if (!line.extensions.isEmpty()) {
                o.add("extensions", GSON.toJsonTree(line.extensions));
            }
            out.add(line.lineKey, o);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, LineRecord> parseLinesObject(JsonObject obj) {
        final Map<String, LineRecord> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            final String key = entry.getKey().trim();
            if (key.startsWith("_") || StationNumbering.isDefaultKey(key) || !entry.getValue().isJsonObject()) {
                continue;
            }
            final JsonObject o = entry.getValue().getAsJsonObject();
            final LocalizedNames names = o.has("names") && o.get("names").isJsonObject()
                    ? parseNames(o.getAsJsonObject("names"))
                    : LocalizedNames.EMPTY;
            final String symbol = optString(o, "symbol");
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
            out.put(key, new LineRecord(key, symbol, names, shape, ringColor, bgColor, textColor, routeIds, ext));
        }
        return out;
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
