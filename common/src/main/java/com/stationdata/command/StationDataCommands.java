package com.stationdata.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.core.StationDataStore;
import com.stationdata.core.StationMtrBridge;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ColumnPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * In-game management commands under {@code /stationdata}.
 */
public final class StationDataCommands {

    private StationDataCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("stationdata")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("edit")
                        .then(Commands.argument("stationId", LongArgumentType.longArg())
                                .executes(ctx -> {
                                    final ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    final long stationId = LongArgumentType.getLong(ctx, "stationId");
                                    StationDataNetwork.sendOpenEditorS2C(player, stationId);
                                    return 1;
                                })))
                .then(Commands.literal("reload")
                        .executes(ctx -> {
                            final CommandSourceStack src = ctx.getSource();
                            final MinecraftServer server = src.getServer();
                            final StationDataStore store = StationDataRuntime.serverStore();
                            if (store == null) {
                                src.sendFailure(Component.literal("[StationData] Store not initialized."));
                                return 0;
                            }
                            try {
                                store.loadFromDisk();
                                StationMtrBridge.reconcileAllLevels(server, true, true);
                                final StationDataSnapshot snap = store.snapshot();
                                src.sendSuccess(() -> Component.literal(
                                        "[StationData] Reloaded " + snap.stations.size() + " stations, "
                                                + snap.lines.size() + " lines (v" + snap.version + ") and synced."), true);
                                return 1;
                            } catch (Exception e) {
                                src.sendFailure(Component.literal("[StationData] Reload failed: " + e.getMessage()));
                                return 0;
                            }
                        }))
                .then(Commands.literal("bounds")
                        .then(Commands.literal("set")
                                .then(Commands.argument("stationId", LongArgumentType.longArg())
                                        .then(Commands.argument("pos1", ColumnPosArgument.columnPos())
                                                .then(Commands.argument("pos2", ColumnPosArgument.columnPos())
                                                        .executes(ctx -> updateBounds(
                                                                ctx.getSource(),
                                                                LongArgumentType.getLong(ctx, "stationId"),
                                                                ColumnPosArgument.getColumnPos(ctx, "pos1"),
                                                                ColumnPosArgument.getColumnPos(ctx, "pos2"),
                                                                false))))))
                        .then(Commands.literal("add")
                                .then(Commands.argument("stationId", LongArgumentType.longArg())
                                        .then(Commands.argument("pos1", ColumnPosArgument.columnPos())
                                                .then(Commands.argument("pos2", ColumnPosArgument.columnPos())
                                                        .executes(ctx -> updateBounds(
                                                                ctx.getSource(),
                                                                LongArgumentType.getLong(ctx, "stationId"),
                                                                ColumnPosArgument.getColumnPos(ctx, "pos1"),
                                                                ColumnPosArgument.getColumnPos(ctx, "pos2"),
                                                                true))))))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("stationId", LongArgumentType.longArg())
                                        .executes(ctx -> clearBounds(
                                                ctx.getSource(),
                                                LongArgumentType.getLong(ctx, "stationId"))))))
                .then(Commands.literal("lines")
                        .executes(ctx -> {
                            final ServerPlayer player = ctx.getSource().getPlayerOrException();
                            StationDataNetwork.sendOpenLinesEditorS2C(player);
                            return 1;
                        }))
                .then(Commands.literal("line")
                        .then(Commands.literal("list")
                                .executes(ctx -> listLines(ctx.getSource())))
                        .then(Commands.literal("bind")
                                .then(Commands.argument("lineKey", StringArgumentType.word())
                                        .then(Commands.argument("routeId", LongArgumentType.longArg())
                                                .executes(ctx -> bindRoute(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "lineKey"),
                                                        LongArgumentType.getLong(ctx, "routeId"),
                                                        true)))))
                        .then(Commands.literal("unbind")
                                .then(Commands.argument("lineKey", StringArgumentType.word())
                                        .then(Commands.argument("routeId", LongArgumentType.longArg())
                                                .executes(ctx -> bindRoute(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "lineKey"),
                                                        LongArgumentType.getLong(ctx, "routeId"),
                                                        false)))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("lineKey", StringArgumentType.word())
                                        .executes(ctx -> deleteLine(
                                                ctx.getSource(),
                                                StringArgumentType.getString(ctx, "lineKey"))))))
                .then(Commands.literal("inspect")
                        .then(Commands.literal("station")
                                .then(Commands.argument("stationId", LongArgumentType.longArg())
                                        .executes(ctx -> inspectStation(
                                                ctx.getSource(),
                                                LongArgumentType.getLong(ctx, "stationId")))))
                        .then(Commands.literal("route")
                                .then(Commands.argument("routeId", LongArgumentType.longArg())
                                        .executes(ctx -> inspectRoute(
                                                ctx.getSource(),
                                                LongArgumentType.getLong(ctx, "routeId")))))));
    }

    private static int updateBounds(CommandSourceStack src, long stationId, ColumnPos p1, ColumnPos p2, boolean append) {
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null) {
            src.sendFailure(Component.literal("[StationData] Store not initialized."));
            return 0;
        }
        final StationRecord existing = store.snapshot().station(stationId);
        if (existing == null) {
            src.sendFailure(Component.literal("[StationData] Unknown stationId: " + stationId));
            return 0;
        }
        final StationArea area = new StationArea(p1.x(), p1.z(), p2.x(), p2.z());
        final List<StationArea> nextAreas = append
                ? StationDataStore.copyAreasWithAdded(existing.areas, area)
                : List.of(area);
        final StationRecord updated = existing.withAreas(nextAreas);
        try {
            final StationDataSnapshot snap = store.upsertStation(updated);
            StationDataRuntime.updateServerSnapshot(snap);
            final ServerLevel level = src.getLevel();
            StationMtrBridge.applyStationToMtr(src.getServer(), level, updated, null, null, true);
            StationDataNetwork.broadcastSnapshot(src.getServer(), snap);
            src.sendSuccess(() -> Component.literal(
                    "[StationData] Station " + stationId + " now has " + updated.areas.size()
                            + " area(s); enclosing=" + updated.enclosingBounds()), true);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal("[StationData] Failed to update bounds: " + e.getMessage()));
            return 0;
        }
    }

    private static int clearBounds(CommandSourceStack src, long stationId) {
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null) {
            src.sendFailure(Component.literal("[StationData] Store not initialized."));
            return 0;
        }
        final StationRecord existing = store.snapshot().station(stationId);
        if (existing == null) {
            src.sendFailure(Component.literal("[StationData] Unknown stationId: " + stationId));
            return 0;
        }
        final StationRecord updated = existing.withAreas(Collections.emptyList());
        try {
            final StationDataSnapshot snap = store.upsertStation(updated);
            StationDataRuntime.updateServerSnapshot(snap);
            StationMtrBridge.applyStationToMtr(src.getServer(), src.getLevel(), updated, null, null, true);
            StationDataNetwork.broadcastSnapshot(src.getServer(), snap);
            src.sendSuccess(() -> Component.literal("[StationData] Cleared custom areas for station " + stationId), true);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal("[StationData] Failed to clear bounds: " + e.getMessage()));
            return 0;
        }
    }

    private static int inspectStation(CommandSourceStack src, long stationId) {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        final StationRecord st = snap.station(stationId);
        if (st == null) {
            src.sendFailure(Component.literal("[StationData] Station not found: " + stationId));
            return 0;
        }
        final StringBuilder sb = new StringBuilder();
        sb.append("[StationData] Station ").append(stationId)
                .append(" | MTR=").append(st.names.toMtrBilingual())
                .append(" | names=").append(st.names)
                .append(" | group=").append(st.interchangeGroup.isEmpty() ? "(none)" : st.interchangeGroup)
                .append(" | areas=").append(st.areas)
                .append(" | numberings=").append(st.numberings.values())
                .append(" | defaultNumbering=").append(st.numberingFor("default"));
        src.sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int inspectRoute(CommandSourceStack src, long routeId) {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        final LineRecord line = snap.lineForRoute(routeId);
        if (line == null) {
            src.sendSuccess(() -> Component.literal(
                    "[StationData] Route " + routeId + " is not mapped to any line (default: no Numbering)."), false);
            return 1;
        }
        final StringBuilder matched = new StringBuilder();
        if (!line.numberingKey.isEmpty()) {
            for (StationRecord st : snap.stations.values()) {
                final StationNumbering num = st.numberingFor(line.numberingKey);
                if (num != null) {
                    if (matched.length() > 0) matched.append(", ");
                    matched.append(st.names.ja).append("=").append(num.numbering);
                }
            }
        }
        src.sendSuccess(() -> Component.literal(
                "[StationData] Route " + routeId + " -> lineId=" + line.lineId
                        + " numberingKey=" + (line.numberingKey.isEmpty() ? "(none)" : line.numberingKey)
                        + " symbol=" + line.symbol + " names=" + line.names
                        + " | stationNumberings=[" + matched + "]"), false);
        return 1;
    }

    private static int listLines(CommandSourceStack src) {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        if (snap.lines.isEmpty()) {
            src.sendSuccess(() -> Component.literal("[StationData] No lines defined yet. Use /stationdata lines to open the editor."), false);
            return 1;
        }
        final StringBuilder sb = new StringBuilder("[StationData] Lines (" + snap.lines.size() + "):");
        for (LineRecord line : snap.lines.values()) {
            sb.append("\n  - ").append(line.lineId)
                    .append(" ").append(line.displayLabel())
                    .append(" stops=").append(line.stops.size())
                    .append(" services=").append(line.services.size())
                    .append(" routes=").append(line.routeIds.size());
        }
        src.sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int bindRoute(CommandSourceStack src, String rawIdOrKey, long routeId, boolean add) {
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null) {
            src.sendFailure(Component.literal("[StationData] Store not initialized."));
            return 0;
        }
        final String key = rawIdOrKey == null ? "" : rawIdOrKey.trim();
        if (key.isEmpty()) {
            src.sendFailure(Component.literal("[StationData] lineId cannot be empty."));
            return 0;
        }
        final LineRecord existing = store.snapshot().line(key);
        if (!add && existing == null) {
            src.sendFailure(Component.literal("[StationData] Unknown line: " + key));
            return 0;
        }
        final Set<Long> nextRoutes = new LinkedHashSet<>(existing != null ? existing.routeIds : Collections.emptySet());
        if (add) {
            nextRoutes.add(routeId);
        } else {
            nextRoutes.remove(routeId);
        }
        final LineRecord updated = existing != null
                ? existing.withServicesAndRoutes(existing.services, nextRoutes)
                : new LineRecord(LineRecord.newLineId(), StationNumbering.isDefaultKey(key) ? "" : key,
                        LocalizedNames.EMPTY, "circle", "", "", "", "TRAIN",
                        Collections.emptyList(), Collections.emptyList(), nextRoutes, Collections.emptyMap());
        try {
            final StationDataSnapshot snap = store.upsertLine(updated);
            StationDataRuntime.updateServerSnapshot(snap);
            StationDataNetwork.broadcastSnapshot(src.getServer(), snap);
            src.sendSuccess(() -> Component.literal(
                    "[StationData] " + (add ? "Bound" : "Unbound") + " route " + routeId
                            + (add ? " -> " : " from ") + updated.lineId + " (total routes=" + updated.routeIds.size() + ")."), true);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal("[StationData] Failed to update line: " + e.getMessage()));
            return 0;
        }
    }

    private static int deleteLine(CommandSourceStack src, String rawIdOrKey) {
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null) {
            src.sendFailure(Component.literal("[StationData] Store not initialized."));
            return 0;
        }
        final LineRecord existing = store.snapshot().line(rawIdOrKey);
        if (existing == null) {
            src.sendFailure(Component.literal("[StationData] Unknown line: " + rawIdOrKey));
            return 0;
        }
        try {
            if (!store.removeLine(existing.lineId)) {
                src.sendFailure(Component.literal("[StationData] Unknown line: " + existing.lineId));
                return 0;
            }
            final StationDataSnapshot snap = store.snapshot();
            StationDataRuntime.updateServerSnapshot(snap);
            StationDataNetwork.broadcastSnapshot(src.getServer(), snap);
            src.sendSuccess(() -> Component.literal("[StationData] Deleted line '" + existing.lineId + "'."), true);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal("[StationData] Failed to delete line: " + e.getMessage()));
            return 0;
        }
    }
}
