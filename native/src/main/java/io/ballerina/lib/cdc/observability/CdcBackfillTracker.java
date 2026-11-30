/*
 * Copyright (c) 2026, WSO2 LLC. (https://www.wso2.com).
 *
 * WSO2 LLC. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package io.ballerina.lib.cdc.observability;

import java.io.PrintStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Follows the initial snapshot of each table from the {@code source.snapshot} marker of the change events. Incremental
 * snapshots run alongside streaming, so they are not followed.
 */
final class CdcBackfillTracker {

    private static final PrintStream ERR_OUT = System.err;

    // Bounds the number of series; the tables beyond it have no backfill state
    static final int MAX_TABLES = 1000;

    private final Map<String, String> states = new LinkedHashMap<>();
    private int running;
    private boolean overflowed;

    // Returns the tables whose state changed, with their new state
    synchronized Map<String, String> onEvent(CdcEventDetails details) {
        Map<String, String> changes = new LinkedHashMap<>();
        if (details == null) {
            return changes;
        }
        String snapshot = details.snapshot();
        if (snapshot == null) {
            if (details.isTableEvent() || CdcObservabilityConstants.EVENT_TYPE_TRANSACTION
                    .equals(details.eventType())) {
                finishRunning(CdcObservabilityConstants.BACKFILL_COMPLETED, changes);
            }
            return changes;
        }
        if (CdcEventDetails.SNAPSHOT_INCREMENTAL.equals(snapshot) || !details.isTableEvent()) {
            return changes;
        }
        String table = details.destination();
        String state = states.get(table);
        if (state == null && states.size() < MAX_TABLES) {
            state = CdcObservabilityConstants.BACKFILL_RUNNING;
            states.put(table, state);
            changes.put(table, state);
            running++;
        } else if (state == null && !overflowed) {
            overflowed = true;
            ERR_OUT.println("warning: The backfill state is reported for the first " + MAX_TABLES
                    + " snapshotted tables only.");
        }
        if (CdcObservabilityConstants.BACKFILL_RUNNING.equals(state)
                && CdcEventDetails.SNAPSHOT_LAST_IN_DATA_COLLECTION.equals(snapshot)) {
            states.put(table, CdcObservabilityConstants.BACKFILL_COMPLETED);
            changes.put(table, CdcObservabilityConstants.BACKFILL_COMPLETED);
            running--;
        }
        if (CdcEventDetails.SNAPSHOT_LAST.equals(snapshot)) {
            finishRunning(CdcObservabilityConstants.BACKFILL_COMPLETED, changes);
        }
        return changes;
    }

    synchronized Map<String, String> abort() {
        Map<String, String> changes = new LinkedHashMap<>();
        finishRunning(CdcObservabilityConstants.BACKFILL_ABORTED, changes);
        return changes;
    }

    synchronized String stateOf(String table) {
        return states.get(table);
    }

    synchronized boolean isOverflowed() {
        return overflowed;
    }

    // Streaming events call this for every row, so it returns at once when no table is running
    private void finishRunning(String finalState, Map<String, String> changes) {
        if (running == 0) {
            return;
        }
        for (Map.Entry<String, String> entry : states.entrySet()) {
            if (CdcObservabilityConstants.BACKFILL_RUNNING.equals(entry.getValue())) {
                entry.setValue(finalState);
                changes.put(entry.getKey(), finalState);
            }
        }
        running = 0;
    }
}
