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
import io.ballerina.runtime.api.creators.ErrorCreator;
import io.ballerina.runtime.api.utils.StringUtils;
import io.ballerina.runtime.observability.ObserverContext;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

import javax.management.MBeanServer;
import javax.management.ObjectName;
import javax.management.StandardMBean;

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
        String tags = CdcTracingUtil.spanTags(observer, details, "onCreate").toString();
        Assert.assertFalse(tags.contains("root"));
        Assert.assertFalse(tags.contains("s3cret"));
    }

    @Test
    public void testMySqlStreamingEvent() {
        CdcEventDetails details = CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE);
        Assert.assertEquals(details.eventType(), "create");
        Assert.assertEquals(details.destination(), "inventory.customers");
        Assert.assertNull(details.snapshot());
        Assert.assertEquals(details.backfill(), "false");
        Assert.assertEquals(details.position(), "mysql-bin.000003:154");
        Assert.assertEquals(details.createdMillis(), 1764000000000L);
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
        Assert.assertEquals(details.destination(), "none");
        Assert.assertEquals(details.backfill(), "false");
        Assert.assertEquals(details.createdMillis(), -1);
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
    public void testOnlyTheFirstStopResets() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        observer.batchStarted(3);
        observer.closed();
        Assert.assertEquals(observer.inflight(), 0);
        // A late completion of the stopped engine
        observer.batchStarted(2);
        observer.closed();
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
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.NEW);
        Assert.assertTrue(observer.linkTransition(true));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.UP);
        Assert.assertFalse(observer.linkTransition(true));
        Assert.assertTrue(observer.linkTransition(false));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.DOWN);
        Assert.assertFalse(observer.linkTransition(false));
        Assert.assertTrue(observer.linkTransition(true));
        observer.linkClosed();
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
        Assert.assertFalse(observer.linkTransition(true));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
    }

    @Test
    public void testLinkClosedBeforeConnecting() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        observer.linkClosed();
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
        Assert.assertFalse(observer.linkTransition(true));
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
        Assert.assertEquals(new CdcEngineMetricsReader.Sample(true, 8192, 8000).queued(), 192);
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
        Assert.assertEquals(new CdcEngineMetricsReader(null).read().queued(), -1);
    }

    @Test
    public void testSpanTags() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        Map<String, String> tags = CdcTracingUtil.spanTags(observer,
                CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE), "onCreate");
        Assert.assertEquals(tags.get("server.address"), "db.example.com");
        Assert.assertEquals(tags.get("server.port"), "3306");
        Assert.assertEquals(tags.get("consumer.group"), "orders-engine");
        Assert.assertEquals(tags.get("destination.kind"), "table");
        Assert.assertEquals(tags.get("destination.name"), "inventory.customers");
        Assert.assertEquals(tags.get("event.type"), "create");
        Assert.assertEquals(tags.get("event.backfill"), "false");
        Assert.assertEquals(tags.get("event.position"), "mysql-bin.000003:154");
        Assert.assertEquals(tags.get("event.created"), "1764000000000");
        Assert.assertEquals(tags.get("handler.name"), "onCreate");
        Assert.assertFalse(tags.containsKey("transaction.id"));
        Assert.assertFalse(tags.containsKey("vendor.event_type"));
        Assert.assertEquals(tags.get("event.size"), String.valueOf(MYSQL_CREATE.length()));
    }

    @Test
    public void testSpanTagsWithoutEvent() {
        Map<String, String> tags = CdcTracingUtil.spanTags(new CdcEventObserver(false, new Properties()), null,
                "onError");
        Assert.assertEquals(tags.get("server.address"), "none");
        Assert.assertFalse(tags.containsKey("consumer.group"));
        Assert.assertFalse(tags.containsKey("event.type"));
    }

    @Test
    public void testRuntimeContextTags() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        ObserverContext context = new ObserverContext();
        observer.tagRuntimeContext(context, CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE));
        Map<String, ?> tags = context.getAllTags().stream()
                .collect(java.util.stream.Collectors.toMap(tag -> tag.getKey(), tag -> tag.getValue()));
        Assert.assertEquals(tags.get("module"), "mysql.cdc");
        Assert.assertEquals(tags.get("protocol"), "binlog");
        Assert.assertEquals(tags.get("type"), "listener");
        Assert.assertEquals(tags.get("destination.template"), "inventory.customers");
        Assert.assertFalse(tags.containsKey("handler.name"));
    }

    @Test
    public void testErrorType() {
        Assert.assertEquals(CdcEventObserver.errorType(null), "none");
        Assert.assertEquals(CdcEventObserver.errorType(new IllegalStateException()), "IllegalStateException");
    }

    @Test
    public void testDisabledObserverIgnoresEveryCall() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        CdcEventDetails details = CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE);
        observer.started();
        observer.pollingStarted();
        observer.received(details);
        observer.skipped(details);
        observer.bound(details, "onCreate", System.nanoTime(), null);
        observer.settled(details, "onCreate");
        observer.batchFinished();
        observer.sample(new CdcEngineMetricsReader.Sample(true, 10, 5));
        observer.closed();
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.NEW);
        Assert.assertEquals(observer.inflight(), 0);
    }

    @Test
    public void testEventsWithoutDetails() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        observer.batchStarted(1);
        observer.received(null);
        observer.skipped(null);
        observer.bound(null, "onCreate", System.nanoTime(), new IllegalStateException());
        observer.settled(CdcEventDetails.of(json(MYSQL_CREATE), MYSQL_CREATE), "onCreate");
        Assert.assertEquals(observer.inflight(), 0);
        observer.batchFinished();
        Assert.assertEquals(observer.inflight(), 0);
    }

    @Test
    public void testSamplesMoveTheLink() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        observer.sample(null);
        // Not connected before streaming started is not a lost link
        observer.sample(new CdcEngineMetricsReader.Sample(false, -1, -1));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.NEW);
        observer.sample(new CdcEngineMetricsReader.Sample(true, 100, 40));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.UP);
        observer.sample(new CdcEngineMetricsReader.Sample(null, 100, 100));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.UP);
        observer.sample(new CdcEngineMetricsReader.Sample(false, 100, 100));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.DOWN);
        observer.pollingStarted();
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.UP);
        observer.closed();
        observer.sample(new CdcEngineMetricsReader.Sample(true, 100, 50));
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);
    }

    @Test
    public void testStartAndStopSampling() {
        CdcEventObserver observer = new CdcEventObserver(true, mysqlProperties());
        observer.started();
        observer.started();
        observer.closed();
        Assert.assertEquals(observer.linkState(), CdcEventObserver.LinkState.CLOSED);

        Properties properties = mysqlProperties();
        properties.remove("topic.prefix");
        CdcEventObserver withoutPrefix = new CdcEventObserver(true, properties);
        withoutPrefix.started();
        withoutPrefix.closed();
        Assert.assertEquals(withoutPrefix.linkState(), CdcEventObserver.LinkState.CLOSED);
    }

    @Test
    public void testCreateFromProperties() {
        CdcEventObserver observer = CdcEventObserver.create(mysqlProperties());
        Assert.assertEquals(observer.getModule(), "mysql.cdc");
        Assert.assertEquals(observer.getConsumerGroup(), "orders-engine");
    }

    @Test
    public void testBlankEngineName() {
        Properties properties = mysqlProperties();
        properties.setProperty("name", "  ");
        Assert.assertEquals(new CdcEventObserver(false, properties).getConsumerGroup(), "none");
    }

    @Test
    public void testHostAndPortForms() {
        Assert.assertEquals(CdcEventObserver.canonicalHost("[::1]"), "::1");
        Assert.assertEquals(CdcEventObserver.canonicalHost("[]"), "none");
        Assert.assertEquals(CdcEventObserver.canonicalHost("  "), "none");
        Assert.assertEquals(CdcEventObserver.portOf(" 5432 "), "5432");
        Assert.assertEquals(CdcEventObserver.portOf("port"), "none");
        Assert.assertEquals(CdcEventObserver.portOf(null), "none");
        Assert.assertEquals(CdcEventObserver.portOf(" "), "none");
    }

    @Test
    public void testErrorTypeOfBallerinaError() {
        String type = CdcEventObserver.errorType(ErrorCreator.createError(StringUtils.fromString("failed")));
        Assert.assertNotEquals(type, "none");
        Assert.assertFalse(type.isEmpty());
    }

    @Test
    public void testRuntimeContextWithoutEvent() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        observer.tagRuntimeContext(null, null);
        ObserverContext context = new ObserverContext();
        observer.tagRuntimeContext(context, null);
        Assert.assertTrue(context.getAllTags().stream().anyMatch(tag ->
                tag.getKey().equals("destination.template") && tag.getValue().equals("none")));
    }

    @Test
    public void testEventDetailsEdgeCases() {
        CdcEventDetails noSource = CdcEventDetails.of(json("{\"op\":\"t\"}"), "{}");
        Assert.assertEquals(noSource.eventType(), "truncate");
        Assert.assertEquals(noSource.destination(), "none");
        Assert.assertNull(noSource.position());
        Assert.assertEquals(noSource.createdMillis(), -1);
        Assert.assertFalse(noSource.isTableEvent());

        Assert.assertEquals(CdcEventDetails.of(json("{\"op\":\"m\"}"), "{}").eventType(), "message");
        Assert.assertEquals(CdcEventDetails.of(json("{\"op\":\"x\"}"), "{}").eventType(), "none");
        Assert.assertEquals(CdcEventDetails.of(json("{\"after\":{}}"), "{}").eventType(), "none");
        Assert.assertEquals(CdcEventDetails.of(json("{\"op\":\"c\",\"source\":\"text\"}"), "{}").destination(),
                "none");

        CdcEventDetails noTable = CdcEventDetails.of(json("{\"op\":\"c\",\"source\":{\"db\":\"shop\","
                + "\"ts_ms\":\"later\",\"file\":\"bin.1\",\"pos\":7,\"row\":2}}"), "{}");
        Assert.assertEquals(noTable.destination(), "none");
        Assert.assertEquals(noTable.createdMillis(), -1);
        Assert.assertEquals(noTable.position(), "bin.1:7:2");

        Assert.assertNull(CdcEventDetails.position(json("{\"file\":\"bin.1\"}")));
        Assert.assertNull(CdcEventDetails.position(json("{\"file\":\"\",\"pos\":1}")));
        Assert.assertEquals(CdcEventDetails.position(json("{\"change_lsn\":\"\",\"scn\":\"99\"}")), "99");
        Assert.assertEquals(CdcEventDetails.destination(json("{\"db\":\"shop\",\"schema\":\"\","
                + "\"table\":\"orders\"}")), "shop.orders");
        Assert.assertEquals(CdcEventDetails.destination(json("{\"table\":\"orders\"}")), "none");
    }

    @Test
    public void testSpanTagsOfANonTableEvent() {
        CdcEventDetails details = new CdcEventDetails("transaction", "none", null, null, -1, 10);
        Map<String, String> tags = CdcTracingUtil.spanTags(new CdcEventObserver(false, mysqlProperties()), details,
                "onCreate");
        Assert.assertFalse(tags.containsKey("destination.kind"));
        Assert.assertFalse(tags.containsKey("event.position"));
        Assert.assertFalse(tags.containsKey("event.created"));
        Assert.assertEquals(tags.get("event.type"), "transaction");
    }

    @Test
    public void testNoHandlerContextWithoutObservability() {
        CdcEventObserver observer = new CdcEventObserver(false, mysqlProperties());
        // Observability is off in these tests
        Assert.assertNull(CdcTracingUtil.handlerProperties(observer, null, "onCreate"));
        Assert.assertNull(CdcTracingUtil.createHandlerContext(null, null, "onCreate"));
    }

    @Test
    public void testDeliveryContextWithoutSpan() {
        CdcDeliveryObserverContext context = new CdcDeliveryObserverContext(
                new CdcEventObserver(false, mysqlProperties()), null, "onError");
        context.setSpan(null);
        Assert.assertNull(context.getSpan());
    }

    @Test
    public void testCompletionCallbackFailsTheStartup() {
        CompletableFuture<Void> startup = new CompletableFuture<>();
        CdcCompletionCallback callback = new CdcCompletionCallback(startup);
        Assert.assertFalse(callback.isInvoked());
        callback.handle(false, "connect failed", new IllegalStateException("refused"));
        Assert.assertTrue(callback.isInvoked());
        Assert.assertTrue(startup.isCompletedExceptionally());

        CdcCompletionCallback withoutFuture = new CdcCompletionCallback();
        withoutFuture.handle(false, "failed", null);
        Assert.assertTrue(withoutFuture.isInvoked());
    }

    /**
     * The connector metrics the reader reads, as Debezium registers them.
     */
    public interface FakeConnectorMetricsMBean {
        boolean isConnected();

        long getQueueTotalCapacity();

        long getQueueRemainingCapacity();
    }

    private record FakeConnectorMetrics(boolean connected, long capacity, long remaining)
            implements FakeConnectorMetricsMBean {
        @Override
        public boolean isConnected() {
            if (capacity < 0) {
                throw new IllegalStateException("unavailable");
            }
            return connected;
        }

        @Override
        public long getQueueTotalCapacity() {
            if (capacity < 0) {
                throw new IllegalStateException("unavailable");
            }
            return capacity;
        }

        @Override
        public long getQueueRemainingCapacity() {
            return remaining;
        }
    }

    @Test
    public void testReadsTheStreamingMetricsOfItsServer() throws Exception {
        MBeanServer server = ManagementFactory.getPlatformMBeanServer();
        List<ObjectName> names = new ArrayList<>();
        try {
            register(server, names, "context=streaming,server=obs-test", new FakeConnectorMetrics(true, 100, 60));
            register(server, names, "context=streaming,server=" + ObjectName.quote("obs-test") + ",task=1",
                    new FakeConnectorMetrics(false, 50, 50));
            register(server, names, "context=snapshot,server=obs-test", new FakeConnectorMetrics(true, 900, 0));
            register(server, names, "context=streaming,server=obs-other", new FakeConnectorMetrics(true, 900, 0));
            register(server, names, "context=streaming,server=obs-broken", new FakeConnectorMetrics(true, -1, 5));

            CdcEngineMetricsReader.Sample sample = new CdcEngineMetricsReader("obs-test").read();
            Assert.assertEquals(sample.connected(), Boolean.FALSE);
            Assert.assertEquals(sample.queueCapacity(), 150);
            Assert.assertEquals(sample.queued(), 40);

            CdcEngineMetricsReader.Sample broken = new CdcEngineMetricsReader("obs-broken").read();
            Assert.assertNull(broken.connected());
            Assert.assertEquals(broken.queued(), -1);
        } finally {
            for (ObjectName name : names) {
                server.unregisterMBean(name);
            }
        }
    }

    private static void register(MBeanServer server, List<ObjectName> names, String keys,
                                 FakeConnectorMetrics metrics) throws Exception {
        ObjectName name = new ObjectName("debezium.mysql:type=connector-metrics," + keys);
        server.registerMBean(new StandardMBean(metrics, FakeConnectorMetricsMBean.class), name);
        names.add(name);
    }
}
