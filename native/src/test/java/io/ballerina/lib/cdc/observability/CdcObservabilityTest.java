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

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.ballerina.lib.cdc.CdcCompletionCallback;
import io.ballerina.runtime.observability.ObserverContext;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.Map;
import java.util.Properties;

/**
 * Tests the parts of the CDC observability that do not need a database.
 */
public class CdcObservabilityTest {

    private static final String MYSQL_CREATE = "{\"before\":null,\"after\":{\"id\":1001,\"name\":\"Ann\"},"
            + "\"source\":{\"version\":\"3.5.1.Final\",\"connector\":\"mysql\",\"name\":\"cdc\","
            + "\"ts_ms\":1764000000000,\"snapshot\":\"false\",\"db\":\"inventory\",\"table\":\"customers\","
            + "\"server_id\":223344,\"gtid\":\"3E11FA47-71CA-11E1-9E33-C80AA9429562:23\","
            + "\"file\":\"mysql-bin.000003\",\"pos\":154,\"row\":0,\"thread\":7},"
            + "\"op\":\"c\",\"ts_ms\":1764000000123,\"transaction\":null}";
    private static final String POSTGRES_SNAPSHOT = "{\"before\":null,\"after\":{\"id\":1},"
            + "\"source\":{\"connector\":\"postgresql\",\"ts_ms\":1764000000000,\"snapshot\":\"first\","
            + "\"db\":\"shop\",\"schema\":\"public\",\"table\":\"orders\",\"txId\":768,\"lsn\":24023128},"
            + "\"op\":\"r\",\"ts_ms\":1764000000500}";

    private static JsonObject json(String value) {
        return new Gson().fromJson(value, JsonObject.class);
    }

    private static CdcEventDetails snapshotRow(String table, String marker) {
        return new CdcEventDetails(CdcObservabilityConstants.EVENT_TYPE_READ, "r", table, marker, null, -1, null, 0);
    }

    private static CdcEventDetails streamingRow(String table) {
        return new CdcEventDetails(CdcObservabilityConstants.EVENT_TYPE_CREATE, "c", table, null, null, -1, null, 0);
    }

    private static Properties mysqlProperties() {
        Properties properties = new Properties();
        properties.setProperty("connector.class", "io.debezium.connector.mysql.MySqlConnector");
        properties.setProperty("database.hostname", "DB.Example.COM");
        properties.setProperty("database.port", "3306");
        properties.setProperty("database.user", "root");
        properties.setProperty("database.password", "s3cret");
        properties.setProperty("name", "orders-engine");
        properties.setProperty("topic.prefix", "cdc");
        return properties;
    }

    @Test
    public void testIdentityOfMySql() {
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.mysql.MySqlConnector", null),
                new String[]{"mysql.cdc", "binlog"});
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.mariadb.MariaDbConnector", null),
                new String[]{"mysql.cdc", "binlog"});
    }

    @Test
    public void testIdentityOfPostgreSql() {
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.postgresql.PostgresConnector", null),
                new String[]{"postgresql.cdc", "logical_replication"});
    }

    @Test
    public void testIdentityOfSqlServer() {
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.sqlserver.SqlServerConnector", null),
                new String[]{"mssql.cdc", "change_tables"});
    }

    @Test
    public void testIdentityOfOracle() {
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.oracle.OracleConnector", null),
                new String[]{"oracledb.cdc", "logminer"});
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.oracle.OracleConnector", "XStream"),
                new String[]{"oracledb.cdc", "xstream"});
        Assert.assertEquals(CdcEventObserver.identityOf("io.debezium.connector.oracle.OracleConnector", "olr"),
                new String[]{"oracledb.cdc", "openlogreplicator"});
    }

    @Test
    public void testIdentityOfUnknownConnector() {
        Assert.assertEquals(CdcEventObserver.identityOf(null, null), new String[]{"cdc", "none"});
        Assert.assertEquals(CdcEventObserver.identityOf("com.example.MyConnector", null), new String[]{"cdc", "none"});
    }

    @Test
    public void testServerAddress() {
        Assert.assertEquals(CdcEventObserver.canonicalHost(" DB.Example.COM "), "db.example.com");
        Assert.assertEquals(CdcEventObserver.canonicalHost("[::1]"), "::1");
        Assert.assertEquals(CdcEventObserver.canonicalHost(null), "none");
        Assert.assertEquals(CdcEventObserver.canonicalHost(""), "none");
        Assert.assertEquals(CdcEventObserver.portOf("5432"), "5432");
        Assert.assertEquals(CdcEventObserver.portOf("not-a-port"), "none");
        Assert.assertEquals(CdcEventObserver.portOf(null), "none");
    }

    @Test
    public void testObserverReadsNoCredentials() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        Assert.assertEquals(observer.getModule(), "mysql.cdc");
        Assert.assertEquals(observer.getProtocol(), "binlog");
        Assert.assertEquals(observer.getServerAddress(), "db.example.com");
        Assert.assertEquals(observer.getServerPort(), "3306");
        Assert.assertEquals(observer.getConsumerGroup(), "orders-engine");
        CdcEventDetails details = CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE);
        String tags = CdcTracingUtil.spanTags(observer, details).toString();
        Assert.assertFalse(tags.contains("root"));
        Assert.assertFalse(tags.contains("s3cret"));
    }

    @Test
    public void testMySqlStreamingEvent() {
        CdcEventDetails details = CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE);
        Assert.assertEquals(details.eventType(), "create");
        Assert.assertEquals(details.operation(), "c");
        Assert.assertEquals(details.destination(), "inventory.customers");
        Assert.assertNull(details.snapshot());
        Assert.assertEquals(details.backfill(), "false");
        Assert.assertEquals(details.position(), "mysql-bin.000003:154");
        Assert.assertEquals(details.createdMillis(), 1764000000000L);
        Assert.assertEquals(details.transactionId(), "3E11FA47-71CA-11E1-9E33-C80AA9429562:23");
        Assert.assertEquals(details.size(), MYSQL_CREATE.length());
    }

    @Test
    public void testPostgreSqlSnapshotEvent() {
        CdcEventDetails details = CdcEventDetails.of(json(POSTGRES_SNAPSHOT), POSTGRES_SNAPSHOT);
        Assert.assertEquals(details.eventType(), "read");
        Assert.assertEquals(details.destination(), "shop.public.orders");
        Assert.assertEquals(details.snapshot(), "first");
        Assert.assertEquals(details.backfill(), "true");
        Assert.assertEquals(details.position(), "24023128");
        Assert.assertEquals(details.transactionId(), "768");
    }

    @Test
    public void testOperationsToEventTypes() {
        String[][] cases = {{"c", "create"}, {"u", "update"}, {"d", "delete"}, {"r", "read"}, {"t", "truncate"},
                {"m", "message"}, {"x", "none"}};
        for (String[] operation : cases) {
            JsonObject payload = json("{\"op\":\"" + operation[0] + "\"}");
            Assert.assertEquals(CdcEventDetails.of(payload, null).eventType(), operation[1], operation[0]);
        }
    }

    @Test
    public void testTransactionEvent() {
        String value = "{\"status\":\"BEGIN\",\"id\":\"571:53195829\",\"event_count\":null,\"ts_ms\":1764000000000}";
        CdcEventDetails details = CdcEventDetails.of(json(value), value);
        Assert.assertEquals(details.eventType(), "transaction");
        Assert.assertEquals(details.transactionId(), "571:53195829");
        Assert.assertEquals(details.destination(), "none");
        Assert.assertEquals(details.backfill(), "false");
        Assert.assertEquals(details.createdMillis(), -1);
    }

    @Test
    public void testTransactionBlockWins() {
        String value = "{\"op\":\"u\",\"source\":{\"db\":\"d\",\"table\":\"t\",\"gtid\":\"g:1\"},"
                + "\"transaction\":{\"id\":\"tx-9\",\"total_order\":1,\"data_collection_order\":1}}";
        Assert.assertEquals(CdcEventDetails.of(json(value), value).transactionId(), "tx-9");
    }

    @Test
    public void testSchemaChangeEvent() {
        String value = "{\"source\":{\"db\":\"inventory\",\"table\":\"customers\",\"ts_ms\":1764000000000},"
                + "\"databaseName\":\"inventory\",\"ddl\":\"ALTER TABLE customers ADD COLUMN age INT\","
                + "\"tableChanges\":[]}";
        CdcEventDetails details = CdcEventDetails.of(json(value), value);
        Assert.assertEquals(details.eventType(), "schema_change");
        Assert.assertEquals(details.destination(), "inventory.customers");
    }

    @Test
    public void testPositionOfOtherDatabases() {
        Assert.assertEquals(CdcEventDetails.position(json("{\"change_lsn\":\"00000027:00000758:0003\","
                + "\"commit_lsn\":\"00000027:00000758:0005\"}")), "00000027:00000758:0003");
        Assert.assertEquals(CdcEventDetails.position(json("{\"scn\":\"2122185\",\"commit_scn\":\"2122188\"}")),
                "2122185");
        Assert.assertEquals(CdcEventDetails.position(json("{\"file\":\"bin.1\",\"pos\":10,\"row\":2}")),
                "bin.1:10:2");
        Assert.assertNull(CdcEventDetails.position(json("{\"db\":\"d\"}")));
        Assert.assertNull(CdcEventDetails.position(null));
    }

    @Test
    public void testMissingPayload() {
        CdcEventDetails details = CdcEventDetails.of(null, null);
        Assert.assertEquals(details.eventType(), "none");
        Assert.assertEquals(details.destination(), "none");
        Assert.assertEquals(details.size(), 0);
    }

    @Test
    public void testUtf8Length() {
        Assert.assertEquals(CdcEventDetails.utf8Length("abc"), 3);
        Assert.assertEquals(CdcEventDetails.utf8Length(String.valueOf((char) 0xe9)), 2);
        Assert.assertEquals(CdcEventDetails.utf8Length(String.valueOf((char) 0x20ac)), 3);
        Assert.assertEquals(CdcEventDetails.utf8Length(new String(Character.toChars(0x1F600))), 4);
        Assert.assertEquals(CdcEventDetails.utf8Length(null), 0);
    }

    @Test
    public void testLag() {
        Assert.assertEquals(CdcEventObserver.lagSeconds(1_000L, 3_500L), 2.5);
        // A source clock ahead of ours is no lag
        Assert.assertEquals(CdcEventObserver.lagSeconds(5_000L, 3_500L), 0.0);
    }

    @Test
    public void testSnapshotRunsAndCompletesPerTable() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        Assert.assertEquals(tracker.onEvent(snapshotRow("db.a", "first")), Map.of("db.a", "running"));
        Assert.assertTrue(tracker.onEvent(snapshotRow("db.a", "true")).isEmpty());
        Assert.assertEquals(tracker.onEvent(snapshotRow("db.a", "last_in_data_collection")),
                Map.of("db.a", "completed"));
        Assert.assertEquals(tracker.onEvent(snapshotRow("db.b", "first_in_data_collection")),
                Map.of("db.b", "running"));
        Assert.assertEquals(tracker.onEvent(snapshotRow("db.b", "last")), Map.of("db.b", "completed"));
        Assert.assertEquals(tracker.stateOf("db.a"), "completed");
        Assert.assertEquals(tracker.stateOf("db.b"), "completed");
    }

    @Test
    public void testSnapshotLastCompletesEveryTable() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        tracker.onEvent(snapshotRow("db.a", "first"));
        tracker.onEvent(snapshotRow("db.b", "true"));
        Assert.assertEquals(tracker.onEvent(snapshotRow("db.b", "last")),
                Map.of("db.a", "completed", "db.b", "completed"));
    }

    @Test
    public void testStreamingEventCompletesSnapshot() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        tracker.onEvent(snapshotRow("db.a", "true"));
        Assert.assertEquals(tracker.onEvent(streamingRow("db.c")), Map.of("db.a", "completed"));
        Assert.assertNull(tracker.stateOf("db.c"));
    }

    @Test
    public void testStoppedSnapshotIsAborted() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        tracker.onEvent(snapshotRow("db.a", "first"));
        tracker.onEvent(snapshotRow("db.a", "last_in_data_collection"));
        tracker.onEvent(snapshotRow("db.b", "true"));
        Assert.assertEquals(tracker.abort(), Map.of("db.b", "aborted"));
        Assert.assertEquals(tracker.stateOf("db.a"), "completed");
        Assert.assertTrue(tracker.abort().isEmpty());
    }

    @Test
    public void testIncrementalSnapshotIsNotFollowed() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        CdcEventDetails row = snapshotRow("db.a", "incremental");
        Assert.assertEquals(row.backfill(), "true");
        Assert.assertTrue(tracker.onEvent(row).isEmpty());
        Assert.assertNull(tracker.stateOf("db.a"));
    }

    @Test
    public void testNoSnapshotNoState() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        Assert.assertTrue(tracker.onEvent(streamingRow("db.a")).isEmpty());
        Assert.assertTrue(tracker.abort().isEmpty());
    }

    @Test
    public void testTableSnapshottedAfterOthersCompletedStillCompletes() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        tracker.onEvent(snapshotRow("db.a", "first"));
        tracker.onEvent(snapshotRow("db.a", "last_in_data_collection"));
        Assert.assertTrue(tracker.onEvent(streamingRow("db.a")).isEmpty());
        tracker.onEvent(snapshotRow("db.b", "first"));
        Assert.assertEquals(tracker.onEvent(streamingRow("db.a")), Map.of("db.b", "completed"));
        Assert.assertTrue(tracker.onEvent(streamingRow("db.a")).isEmpty());
    }

    @Test
    public void testTablesBeyondTheBoundHaveNoState() {
        CdcBackfillTracker tracker = new CdcBackfillTracker();
        for (int i = 0; i < CdcBackfillTracker.MAX_TABLES; i++) {
            tracker.onEvent(snapshotRow("db.t" + i, "true"));
        }
        Assert.assertFalse(tracker.isOverflowed());
        Assert.assertTrue(tracker.onEvent(snapshotRow("db.extra", "true")).isEmpty());
        Assert.assertNull(tracker.stateOf("db.extra"));
        Assert.assertTrue(tracker.isOverflowed());
    }

    @Test
    public void testSnapshotEndMarkers() {
        Assert.assertTrue(CdcEventObserver.endsSnapshot(null));
        Assert.assertTrue(CdcEventObserver.endsSnapshot("last"));
        Assert.assertFalse(CdcEventObserver.endsSnapshot("true"));
        Assert.assertFalse(CdcEventObserver.endsSnapshot("last_in_data_collection"));
    }

    @Test
    public void testOnlyTheFirstStopResets() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        observer.batchStarted(3);
        observer.closed();
        Assert.assertEquals(observer.inflight(), 0);
        // A late completion of the stopped engine
        observer.batchStarted(2);
        observer.failed(new IllegalStateException());
        Assert.assertEquals(observer.inflight(), 2);
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
    }

    @Test
    public void testLateEngineCompletionKeepsTheGauge() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        CdcCompletionCallback callback = new CdcCompletionCallback(null, observer);
        observer.pollingStarted();
        observer.batchStarted(3);
        callback.handle(true, "stopped", null);
        Assert.assertEquals(observer.inflight(), 0);
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
        observer.batchStarted(2);
        callback.handle(true, "stopped", null);
        callback.handle(false, "failed", new IllegalStateException());
        Assert.assertEquals(observer.inflight(), 2);
    }

    @Test
    public void testLinkOpensFailsReconnectsAndCloses() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        Assert.assertEquals(observer.linkTransition(true), "opened");
        Assert.assertNull(observer.linkTransition(true));
        Assert.assertEquals(observer.linkTransition(false), "failed");
        Assert.assertNull(observer.linkTransition(false));
        Assert.assertEquals(observer.linkTransition(true), "reconnected");
        Assert.assertEquals(observer.linkClosed(false), "closed");
        Assert.assertNull(observer.linkClosed(false));
        Assert.assertNull(observer.linkTransition(true));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
    }

    @Test
    public void testEngineFailureFailsTheLink() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        observer.linkTransition(true);
        Assert.assertEquals(observer.linkClosed(true), "failed");
    }

    @Test
    public void testFailureBeforeConnecting() {
        Assert.assertEquals(new CdcEventObserver(false, mysqlProperties()).linkClosed(true), "failed");
        Assert.assertNull(new CdcEventObserver(false, mysqlProperties()).linkClosed(false));
    }

    @Test
    public void testFailureAfterLinkWentDownIsCountedOnce() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        observer.linkTransition(true);
        observer.linkTransition(false);
        Assert.assertNull(observer.linkClosed(true));
    }

    @Test
    public void testDisabledObserverRecordsNothing() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        observer.batchStarted(5);
        Assert.assertEquals(observer.inflight(), 0);
    }

    @Test
    public void testInflightNeverGoesNegative() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        observer.batchStarted(2);
        observer.settled(null, "none");
        Assert.assertEquals(observer.inflight(), 1);
        observer.settled(null, "none");
        observer.settled(null, "none");
        Assert.assertEquals(observer.inflight(), 0);
        observer.batchFinished();
        Assert.assertEquals(observer.inflight(), 0);
    }

    @Test
    public void testQueueSample() {
        Assert.assertEquals(new CdcEngineMetricsReader.Sample(true, 8192, 8000, false).queued(), 192);
        Assert.assertEquals(CdcEngineMetricsReader.Sample.EMPTY.queued(), -1);
    }

    @Test
    public void testUnquoteObjectNameValue() {
        Assert.assertEquals(CdcEngineMetricsReader.unquote("cdc"), "cdc");
        Assert.assertEquals(CdcEngineMetricsReader.unquote("\"my:prefix\""), "my:prefix");
        Assert.assertNull(CdcEngineMetricsReader.unquote(null));
    }

    @Test
    public void testNoMetricsWithoutMBeans() {
        CdcEngineMetricsReader.Sample sample = new CdcEngineMetricsReader("no-such-prefix").read();
        Assert.assertNull(sample.connected());
        Assert.assertEquals(sample.queued(), -1);
        Assert.assertNull(new CdcEngineMetricsReader(null).read().snapshotAborted());
    }

    @Test
    public void testSpanTags() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        Map<String, String> tags = CdcTracingUtil.spanTags(observer,
                CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE));
        Assert.assertEquals(tags.get("server.address"), "db.example.com");
        Assert.assertEquals(tags.get("server.port"), "3306");
        Assert.assertEquals(tags.get("consumer.group"), "orders-engine");
        Assert.assertEquals(tags.get("destination.kind"), "table");
        Assert.assertEquals(tags.get("destination.name"), "inventory.customers");
        Assert.assertEquals(tags.get("event.type"), "create");
        Assert.assertEquals(tags.get("event.backfill"), "false");
        Assert.assertEquals(tags.get("event.position"), "mysql-bin.000003:154");
        Assert.assertEquals(tags.get("event.created"), "1764000000000");
        Assert.assertEquals(tags.get("transaction.id"), "3E11FA47-71CA-11E1-9E33-C80AA9429562:23");
        Assert.assertEquals(tags.get("vendor.event_type"), "c");
        Assert.assertEquals(tags.get("event.size"), String.valueOf(MYSQL_CREATE.length()));
    }

    @Test
    public void testSpanTagsWithoutEvent() {
        Map<String, String> tags = CdcTracingUtil.spanTags(new CdcEventObserver(false, new Properties()), null);
        Assert.assertEquals(tags.get("server.address"), "none");
        Assert.assertFalse(tags.containsKey("consumer.group"));
        Assert.assertFalse(tags.containsKey("event.type"));
    }

    @Test
    public void testRuntimeContextTags() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        ObserverContext context = new ObserverContext();
        observer.tagRuntimeContext(context, CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE), "onCreate");
        Map<String, ?> tags = context.getAllTags().stream()
                .collect(java.util.stream.Collectors.toMap(tag -> tag.getKey(), tag -> tag.getValue()));
        Assert.assertEquals(tags.get("module"), "mysql.cdc");
        Assert.assertEquals(tags.get("protocol"), "binlog");
        Assert.assertEquals(tags.get("type"), "listener");
        Assert.assertEquals(tags.get("destination.template"), "inventory.customers");
        Assert.assertEquals(tags.get("handler.name"), "onCreate");
    }

    @Test
    public void testErrorType() {
        Assert.assertEquals(CdcEventObserver.errorType(null), "none");
        Assert.assertEquals(CdcEventObserver.errorType(new IllegalStateException()), "IllegalStateException");
    }
}
