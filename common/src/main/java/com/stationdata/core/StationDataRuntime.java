package com.stationdata.core;

import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;

/**
 * Lock-free runtime registry holding the active server & client immutable snapshots.
 */
public final class StationDataRuntime {
    private static volatile StationDataStore serverStore;
    private static volatile StationDataSnapshot serverSnapshot = StationDataSnapshot.EMPTY;
    private static volatile StationDataSnapshot clientSnapshot = StationDataSnapshot.EMPTY;
    private static volatile Thread serverThread;

    private StationDataRuntime() {
    }

    public static void attachServer(StationDataStore store, Thread thread) {
        serverStore = store;
        serverThread = thread;
        serverSnapshot = store == null ? StationDataSnapshot.EMPTY : store.snapshot();
    }

    public static void updateServerSnapshot(StationDataSnapshot snapshot) {
        serverSnapshot = snapshot == null ? StationDataSnapshot.EMPTY : snapshot;
    }

    public static void detachServer() {
        serverStore = null;
        serverThread = null;
        serverSnapshot = StationDataSnapshot.EMPTY;
    }

    public static StationDataStore serverStore() {
        return serverStore;
    }

    public static void updateClientSnapshot(StationDataSnapshot snapshot) {
        clientSnapshot = snapshot == null ? StationDataSnapshot.EMPTY : snapshot;
    }

    public static void resetClient() {
        clientSnapshot = StationDataSnapshot.EMPTY;
    }

    public static StationDataSnapshot clientSnapshot() {
        return clientSnapshot;
    }

    public static StationDataSnapshot serverSnapshot() {
        return serverSnapshot;
    }

    /**
     * Returns the appropriate immutable snapshot for the calling thread.
     * - On server thread -> serverSnapshot.
     * - On client / PIDS async / render thread -> clientSnapshot (falling back to serverSnapshot in singleplayer).
     */
    public static StationDataSnapshot readSnapshot() {
        final Thread srv = serverThread;
        if (srv != null && Thread.currentThread() == srv) {
            return serverSnapshot;
        }
        final StationDataSnapshot cli = clientSnapshot;
        if (cli != null && cli.version > 0L) {
            return cli;
        }
        return serverSnapshot;
    }

    public static StationRecord lookupStation(long stationId) {
        return readSnapshot().station(stationId);
    }
}
