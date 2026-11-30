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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import static io.ballerina.lib.cdc.observability.CdcObservabilityConstants.NONE;

/**
 * The parts of a Debezium change event payload that the metrics use.
 *
 * @param eventType     {@code event.type}, or {@code none}
 * @param destination   the table as {@code db.table} or {@code db.schema.table}, or {@code none}
 * @param snapshot      Debezium's {@code source.snapshot} marker, or {@code null} for a streaming event
 * @param createdMillis the source commit time in epoch milliseconds, or -1
 * @param size          the size of the change event in bytes
 */
public record CdcEventDetails(String eventType, String destination, String snapshot, long createdMillis,
                              long size) {

    static final String SNAPSHOT_FALSE = "false";
    static final String SNAPSHOT_TRUE = "true";
    static final String SNAPSHOT_LAST_IN_DATA_COLLECTION = "last_in_data_collection";
    static final String SNAPSHOT_LAST = "last";
    static final String SNAPSHOT_INCREMENTAL = "incremental";

    public static CdcEventDetails of(JsonObject payload, String value) {
        long size = utf8Length(value);
        if (payload == null) {
            return new CdcEventDetails(NONE, NONE, null, -1, size);
        }
        JsonObject source = object(payload, "source");
        String operation = string(payload, "op");
        String eventType = eventType(payload, operation);
        String snapshot = source == null ? null : string(source, "snapshot");
        if (SNAPSHOT_FALSE.equals(snapshot)) {
            snapshot = null;
        }
        long created = source == null ? -1 : number(source, "ts_ms");
        return new CdcEventDetails(eventType, destination(source), snapshot, created, size);
    }

    public String backfill() {
        return snapshot == null ? SNAPSHOT_FALSE : SNAPSHOT_TRUE;
    }

    boolean isTableEvent() {
        return !NONE.equals(destination);
    }

    static String eventType(JsonObject payload, String operation) {
        if (operation != null) {
            return switch (operation) {
                case "c" -> CdcObservabilityConstants.EVENT_TYPE_CREATE;
                case "u" -> CdcObservabilityConstants.EVENT_TYPE_UPDATE;
                case "d" -> CdcObservabilityConstants.EVENT_TYPE_DELETE;
                case "r" -> CdcObservabilityConstants.EVENT_TYPE_READ;
                case "t" -> CdcObservabilityConstants.EVENT_TYPE_TRUNCATE;
                case "m" -> CdcObservabilityConstants.EVENT_TYPE_MESSAGE;
                default -> NONE;
            };
        }
        if (payload.has("status") && payload.has("id")) {
            return CdcObservabilityConstants.EVENT_TYPE_TRANSACTION;
        }
        if (payload.has("ddl") || payload.has("tableChanges")) {
            return CdcObservabilityConstants.EVENT_TYPE_SCHEMA_CHANGE;
        }
        return NONE;
    }

    // The same form the listener matches cdc:ServiceConfig tables against: db.table, or db.schema.table
    static String destination(JsonObject source) {
        if (source == null) {
            return NONE;
        }
        String database = string(source, "db");
        String table = string(source, "table");
        if (database == null || database.isEmpty() || table == null || table.isEmpty()) {
            return NONE;
        }
        String schema = string(source, "schema");
        return schema == null || schema.isEmpty() ? database + "." + table : database + "." + schema + "." + table;
    }

    static long utf8Length(String value) {
        if (value == null) {
            return 0;
        }
        long length = 0;
        int count = value.length();
        for (int i = 0; i < count; i++) {
            char c = value.charAt(i);
            if (c < 0x80) {
                length++;
            } else if (c < 0x800) {
                length += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < count && Character.isLowSurrogate(value.charAt(i + 1))) {
                length += 4;
                i++;
            } else {
                length += 3;
            }
        }
        return length;
    }

    private static JsonObject object(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static long number(JsonObject object, String key) {
        JsonElement element = object.get(key);
        try {
            return element != null && element.isJsonPrimitive() ? element.getAsLong() : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
