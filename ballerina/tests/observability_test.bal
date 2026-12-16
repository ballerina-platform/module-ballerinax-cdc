// Copyright (c) 2026, WSO2 LLC. (https://www.wso2.com).
//
// WSO2 LLC. licenses this file to you under the Apache License,
// Version 2.0 (the "License"); you may not use this file except
// in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

import ballerina/file;
import ballerina/lang.runtime;
import ballerina/observe;
import ballerina/observe.mockextension;
import ballerina/test;

// Observability is turned on for the tests in tests/resources/config-test.toml. This test runs a MySQL listener with
// its own engine name and tables, so the series and spans it checks are its own.

const string OBS_ENGINE = "cdc-observability-test";
const string OBS_ITEMS = "store_db.obs_items";
const string OBS_FAILURES = "store_db.obs_failures";
const string OBS_GROUP = "observability";
// Tests that read the mock tracer's spans. The mock tracer cannot return spans in a GraalVM native image, so the
// build leaves this group out of GraalVM test runs.
const string OBS_SPAN_GROUP = "observability-spans";

int obsReadCount = 0;
int obsCreateCount = 0;
int obsUpdateCount = 0;
int obsDeleteCount = 0;
int obsFailedUpdateCount = 0;
string[] obsErrorMessages = [];

// Each handler counts only a row it received, so the waits below also check that the payload reached the handler
Service obsItemsService =
@ServiceConfig {tables: OBS_ITEMS}
service object {
    remote function onRead(record {} after) returns error? {
        if after.length() > 0 {
            obsReadCount += 1;
        }
    }

    remote function onCreate(record {} after) returns error? {
        if after.length() > 0 {
            obsCreateCount += 1;
        }
    }

    remote function onUpdate(record {} before, record {} after) returns error? {
        if before.length() > 0 && after.length() > 0 {
            obsUpdateCount += 1;
        }
    }

    remote function onDelete(record {} before) returns error? {
        if before.length() > 0 {
            obsDeleteCount += 1;
        }
    }
};

type ObsWrongRow record {|
    string missing;
|};

ObsWrongRow[] obsBoundWrongRows = [];

// No onRead, a binding failure on create, a handler that returns an error on update and one that panics on delete
Service obsFailuresService =
@ServiceConfig {tables: OBS_FAILURES}
service object {
    // The rows have no 'missing' column, so binding fails and this never runs
    remote function onCreate(ObsWrongRow after) returns error? {
        obsBoundWrongRows.push(after);
    }

    remote function onUpdate(record {} before, record {} after) returns error? {
        obsFailedUpdateCount += 1;
        return error(string `update rejected: ${before["name"].toString()} -> ${after["name"].toString()}`);
    }

    remote function onDelete(record {} before) returns error? {
        panic error(string `delete panicked: row ${before["id"].toString()}`);
    }

    remote function onError(Error e) returns error? {
        obsErrorMessages.push(e.message());
    }
};

// The tag keys of each event_* metric, from the observability design
final readonly & map<string[]> OBS_ALLOWED_TAG_KEYS = {
    "event_total": ["module", "protocol", "type", "server.address", "server.port", "destination.template",
        "destination.kind", "consumer.group", "destination.partition", "event.stage", "event.outcome",
        "event.outcome_reason", "handler.name", "event.type", "event.backfill"],
    "event_bytes_transferred_total": ["module", "protocol", "type", "server.address", "server.port",
        "destination.template", "destination.kind", "direction"],
    "event_databinding_duration_seconds": ["module", "protocol", "type", "server.address", "server.port",
        "destination.template", "destination.kind", "handler.name", "error.type"],
    "event_inprogress": ["module", "protocol", "type", "server.address", "server.port", "destination.template",
        "destination.kind", "consumer.group", "destination.partition", "inprogress.kind"],
    "event_links_active": ["module", "protocol", "type", "server.address", "server.port", "destination.template",
        "link.kind"]
};

// Tags whose values are unbounded: spans only
final readonly & string[] OBS_EVENT_SCOPED_TAGS = ["event.id", "event.position", "event.created", "event.size",
    "destination.name"];

final readonly & map<string> OBS_SERVER_TAGS = {
    "module": "mysql.cdc",
    "protocol": "binlog",
    "type": "listener",
    "server.address": "localhost",
    "server.port": port.toString()
};

function obsMetricValue(string name, map<string> tags) returns float {
    float total = 0;
    foreach observe:Metric metric in observe:getAllMetrics() {
        if metric.name != name || !obsHasTags(metric.tags, tags) {
            continue;
        }
        int|float value = metric.value;
        total += value is int ? <float>value : value;
    }
    return total;
}

function obsHasTags(map<string> actual, map<string> expected) returns boolean {
    foreach [string, string] [key, value] in expected.entries() {
        if actual[key] != value {
            return false;
        }
    }
    return true;
}

function obsEventTags(string 'table, string stage, string outcome, string handlerName, string eventType,
        string backfill = "false", string reason = "none") returns map<string> {
    map<string> tags = {
        "destination.template": 'table,
        "destination.kind": "table",
        "consumer.group": OBS_ENGINE,
        "destination.partition": "none",
        "event.stage": stage,
        "event.outcome": outcome,
        "event.outcome_reason": reason,
        "handler.name": handlerName,
        "event.type": eventType,
        "event.backfill": backfill
    };
    foreach [string, string] [key, value] in OBS_SERVER_TAGS.entries() {
        tags[key] = value;
    }
    return tags;
}

function obsEventCount(map<string> tags) returns int => <int>obsMetricValue("event_total", tags);

function obsLinksActive() returns float => obsMetricValue("event_links_active", {
    "module": "mysql.cdc",
    "server.address": "localhost",
    "server.port": port.toString(),
    "link.kind": "connection"
});

function obsInProgress(string kind) returns float => obsMetricValue("event_inprogress", {
    "consumer.group": OBS_ENGINE,
    "inprogress.kind": kind
});

// Polls the condition every 100 ms for up to the given number of seconds
function obsWaitUntil(function () returns boolean condition, decimal timeoutSeconds = 60) returns boolean {
    int attempts = <int>(timeoutSeconds * 10);
    foreach int i in 0 ..< attempts {
        if condition() {
            return true;
        }
        runtime:sleep(0.1);
    }
    return condition();
}

// The mock tracer keeps the spans per service, and the runtime names the services of this package
// ballerinax_cdc_svc_<N>, so the spans of this listener are found by its engine name
function obsHandlerSpans() returns mockextension:Span[] {
    mockextension:Span[] spans = [];
    foreach int i in 0 ..< 200 {
        foreach mockextension:Span span in mockextension:getFinishedSpans(string `ballerinax_cdc_svc_${i}`) {
            if span.tags["consumer.group"] == OBS_ENGINE {
                spans.push(span);
            }
        }
    }
    return spans;
}

function obsSpanCount(string handlerName, string eventType) returns int =>
    obsHandlerSpans().filter(span => span.tags["handler.name"] == handlerName
        && span.tags["event.type"] == eventType).length();

function obsResetTables() returns error? {
    _ = check mysqlClient->execute(`DROP TABLE IF EXISTS obs_items`);
    _ = check mysqlClient->execute(`DROP TABLE IF EXISTS obs_failures`);
    _ = check mysqlClient->execute(`CREATE TABLE obs_items (id INT PRIMARY KEY, name VARCHAR(64), qty INT)`);
    _ = check mysqlClient->execute(`CREATE TABLE obs_failures (id INT PRIMARY KEY, name VARCHAR(64))`);
    _ = check mysqlClient->execute(`INSERT INTO obs_items VALUES (1, 'snapshot-a', 1), (2, 'snapshot-b', 2)`);
    _ = check mysqlClient->execute(`INSERT INTO obs_failures VALUES (1, 'snapshot-only')`);
}

function obsDropTables() returns error? {
    _ = check mysqlClient->execute(`DROP TABLE IF EXISTS obs_items`);
    _ = check mysqlClient->execute(`DROP TABLE IF EXISTS obs_failures`);
}

boolean obsListenerStopped = false;
float obsLinksBeforeStart = 0;

@test:Config {groups: [OBS_GROUP]}
function testObservedListenerLifecycle() returns error? {
    check obsResetTables();
    // Start from a fresh snapshot even if an earlier run was killed before the suite cleanup
    ignoreSchemaHistoryCleanupResult(file:remove("tmp/observability", file:RECURSIVE));
    obsLinksBeforeStart = obsLinksActive();

    MockListener obsListener = trackMockListener(new ({
        engineName: OBS_ENGINE,
        offsetStorage: {fileName: "tmp/observability/offsets.dat"},
        internalSchemaStorage: {fileName: "tmp/observability/dbhistory.dat"},
        database: {
            username,
            password,
            port,
            includedDatabases: database,
            includedTables: [OBS_ITEMS, OBS_FAILURES]
        }
    }));
    check obsListener.attach(obsItemsService);
    check obsListener.attach(obsFailuresService);
    check obsListener.'start();

    test:assertTrue(obsWaitUntil(() => obsReadCount == 2), "the snapshot rows were not read");

    _ = check mysqlClient->execute(`INSERT INTO obs_items VALUES (10, 'a', 1)`);
    _ = check mysqlClient->execute(`INSERT INTO obs_items VALUES (11, 'b', 1)`);
    _ = check mysqlClient->execute(`INSERT INTO obs_items VALUES (12, 'c', 1)`);
    _ = check mysqlClient->execute(`UPDATE obs_items SET qty = 5 WHERE id = 10`);
    _ = check mysqlClient->execute(`DELETE FROM obs_items WHERE id = 11`);
    test:assertTrue(obsWaitUntil(() => obsCreateCount == 3 && obsUpdateCount == 1 && obsDeleteCount == 1),
            "the streamed changes were not handled");

    _ = check mysqlClient->execute(`INSERT INTO obs_failures VALUES (2, 'cannot bind')`);
    _ = check mysqlClient->execute(`UPDATE obs_failures SET name = 'rejected' WHERE id = 1`);
    _ = check mysqlClient->execute(`DELETE FROM obs_failures WHERE id = 2`);
    // The binding failure and the panic both reach onError
    test:assertTrue(obsWaitUntil(() => obsErrorMessages.length() == 2 && obsFailedUpdateCount == 1),
            "the failing changes were not handled");
    test:assertEquals(obsBoundWrongRows.length(), 0, "a row without the 'missing' column was bound");

    // An event is settled after its handler returns
    test:assertTrue(obsWaitUntil(() => obsEventCount(obsEventTags(OBS_FAILURES, "settled", "accepted", "onDelete",
            "delete")) == 1), "the last event was not settled");

    test:assertEquals(obsLinksActive(), obsLinksBeforeStart + 1.0, "the link is not up while the listener runs");

    check obsListener.gracefulStop();
    obsListenerStopped = true;

    test:assertEquals(obsLinksActive(), obsLinksBeforeStart, "the link is still up after the listener stopped");
    test:assertEquals(obsInProgress("inflight"), 0.0);
    test:assertEquals(obsInProgress("buffered"), 0.0);

}

@test:Config {groups: [OBS_GROUP], dependsOn: [testObservedListenerLifecycle]}
function testObservedEventCounts() {
    test:assertTrue(obsListenerStopped);
    // Snapshot rows are read events of the backfill
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "received", "success", "none", "read", "true")), 2);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "settled", "accepted", "onRead", "read", "true")), 2);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "received", "success", "none", "create")), 3);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "settled", "accepted", "onCreate", "create")), 3);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "received", "success", "none", "update")), 1);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "settled", "accepted", "onUpdate", "update")), 1);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "received", "success", "none", "delete")), 1);
    test:assertEquals(obsEventCount(obsEventTags(OBS_ITEMS, "settled", "accepted", "onDelete", "delete")), 1);
}

@test:Config {groups: [OBS_GROUP, OBS_SPAN_GROUP], dependsOn: [testObservedListenerLifecycle]}
function testObservedFailures() {
    // A service without onRead skips the snapshot row, which is still settled
    test:assertEquals(obsEventCount(obsEventTags(OBS_FAILURES, "received", "success", "none", "read", "true")), 1);
    test:assertEquals(obsEventCount(obsEventTags(OBS_FAILURES, "received", "skipped", "none", "read", "true",
            "no_handler_matched")), 1);
    test:assertEquals(obsEventCount(obsEventTags(OBS_FAILURES, "settled", "accepted", "none", "read", "true")), 1);

    // A binding failure is timed with its error type, goes to onError, and the event is settled
    map<string> failedBinding = {
        "destination.template": OBS_FAILURES,
        "handler.name": "onCreate",
        "error.type": "PayloadBindingError"
    };
    test:assertTrue(obsHasMetric("event_databinding_duration_seconds", failedBinding),
            "no databinding sample with the error type");
    test:assertEquals(obsEventCount(obsEventTags(OBS_FAILURES, "settled", "accepted", "onCreate", "create")), 1);
    test:assertEquals(obsSpanCount("onError", "create"), 1, "no onError span for the binding failure");
    // onError runs for the binding failure and for the panic below
    test:assertEquals(obsRequests(OBS_FAILURES, "onError", false), 2);

    // A handler that returns an error does not change how the event is settled
    test:assertEquals(obsEventCount(obsEventTags(OBS_FAILURES, "settled", "accepted", "onUpdate", "update")), 1);
    mockextension:Span[] failed = obsHandlerSpans().filter(span => span.tags["handler.name"] == "onUpdate"
        && span.tags["destination.name"] == OBS_FAILURES);
    test:assertEquals(failed.length(), 1);
    test:assertEquals(failed[0].tags["error"], "true", "the failed handler span is not marked as an error");
    test:assertTrue((failed[0].tags["error.message"] ?: "").startsWith("update rejected"));
    test:assertEquals(obsRequests(OBS_FAILURES, "onUpdate", true), 1);
    test:assertEquals(obsRequests(OBS_FAILURES, "onUpdate", false), 0);

    // A handler that panics: the panic reaches onError on the listener's thread, and the event is settled
    test:assertEquals(obsSpanCount("onError", "delete"), 1, "no onError span for the panic");
    test:assertEquals(obsEventCount(obsEventTags(OBS_FAILURES, "settled", "accepted", "onDelete", "delete")), 1);
    mockextension:Span[] panicked = obsHandlerSpans().filter(span => span.tags["handler.name"] == "onDelete"
        && span.tags["destination.name"] == OBS_FAILURES);
    test:assertEquals(panicked.length(), 1);
    test:assertEquals(panicked[0].tags["error"], "true", "the panicked handler span is not marked as an error");
}

// The requests_total count of a handler of the table, with the listener's tags
function obsRequests(string 'table, string handlerName, boolean failed) returns int {
    map<string> tags = {
        "destination.template": 'table,
        "src.function.name": handlerName,
        "module": "mysql.cdc",
        "protocol": "binlog",
        "type": "listener"
    };
    int total = 0;
    foreach observe:Metric metric in observe:getAllMetrics() {
        if metric.name == "requests_total" && obsHasTags(metric.tags, tags)
                && (metric.tags["error"] == "true") == failed {
            int|float value = metric.value;
            total += value is int ? value : <int>value;
        }
    }
    return total;
}

@test:Config {groups: [OBS_GROUP], dependsOn: [testObservedListenerLifecycle]}
function testObservedBytesAndBinding() {
    test:assertTrue(obsMetricValue("event_bytes_transferred_total", {
        "destination.template": OBS_ITEMS,
        "destination.kind": "table",
        "direction": "inbound"
    }) > 0.0, "no bytes counted for the table");
    foreach string handlerName in ["onRead", "onCreate", "onUpdate", "onDelete"] {
        test:assertTrue(obsHasMetric("event_databinding_duration_seconds", {
            "destination.template": OBS_ITEMS,
            "destination.kind": "table",
            "handler.name": handlerName,
            "error.type": "none"
        }), "no databinding sample of " + handlerName);
    }
}

// Each handler run gets its own observer context, so every span carries the event's tags, not just the first one a
// Debezium thread runs
@test:Config {groups: [OBS_GROUP, OBS_SPAN_GROUP], dependsOn: [testObservedListenerLifecycle]}
function testEveryHandlerSpanCarriesEventTags() {
    test:assertEquals(obsSpanCount("onRead", "read"), 2);
    test:assertEquals(obsSpanCount("onCreate", "create"), 3);
    test:assertEquals(obsSpanCount("onUpdate", "update"), 2);
    test:assertEquals(obsSpanCount("onDelete", "delete"), 2);

    foreach mockextension:Span span in obsHandlerSpans() {
        map<string> tags = span.tags;
        string handlerName = tags["handler.name"] ?: "";
        string expectedTable = handlerName == "onError" || tags["destination.name"] == OBS_FAILURES
            ? OBS_FAILURES : OBS_ITEMS;
        test:assertTrue(obsHasTags(tags, OBS_SERVER_TAGS), "server tags of " + tags.toString());
        test:assertEquals(tags["consumer.group"], OBS_ENGINE);
        test:assertEquals(tags["destination.kind"], "table");
        test:assertEquals(tags["destination.name"], expectedTable);
        test:assertEquals(tags["destination.template"], expectedTable);
        test:assertEquals(tags["event.backfill"], tags["event.type"] == "read" ? "true" : "false");
        test:assertTrue(tags.hasKey("event.size"), "no event.size on " + handlerName);
        test:assertTrue(tags.hasKey("event.position"), "no event.position on " + handlerName);
    }
}

// The runtime's own metrics of the handler runs carry the listener's tags on every run, but no event-scoped tag
@test:Config {groups: [OBS_GROUP], dependsOn: [testObservedListenerLifecycle]}
function testRuntimeMetricsOfEveryHandlerRun() {
    int requests = 0;
    foreach observe:Metric metric in observe:getAllMetrics() {
        if metric.name != "requests_total" || metric.tags["destination.template"] != OBS_ITEMS {
            continue;
        }
        test:assertEquals(metric.tags["module"], "mysql.cdc");
        test:assertEquals(metric.tags["protocol"], "binlog");
        test:assertEquals(metric.tags["type"], "listener");
        test:assertTrue(metric.tags.hasKey("host"));
        foreach string key in [...OBS_EVENT_SCOPED_TAGS, "handler.name", "event.type"] {
            test:assertFalse(metric.tags.hasKey(key), key + " on requests_total");
        }
        int|float value = metric.value;
        requests += value is int ? value : <int>value;
    }
    // Two reads, three creates, an update and a delete
    test:assertEquals(requests, 7, "requests_total does not count every handler run of the table");
    test:assertEquals(obsRequests(OBS_ITEMS, "onRead", false), 2);
    test:assertEquals(obsRequests(OBS_ITEMS, "onCreate", false), 3);
    test:assertEquals(obsRequests(OBS_ITEMS, "onUpdate", false), 1);
    test:assertEquals(obsRequests(OBS_ITEMS, "onDelete", false), 1);
}

@test:Config {groups: [OBS_GROUP], dependsOn: [testObservedListenerLifecycle]}
function testEventMetricsCarryOnlyDesignTags() {
    int checked = 0;
    foreach observe:Metric metric in observe:getAllMetrics() {
        if !metric.name.startsWith("event_") {
            continue;
        }
        string[]? allowed = OBS_ALLOWED_TAG_KEYS[metric.name];
        if allowed is () {
            test:assertFail("unexpected metric " + metric.name);
        }
        test:assertEquals(metric.tags.keys().sort(), allowed.clone().sort(), "tags of " + metric.name);
        foreach string key in OBS_EVENT_SCOPED_TAGS {
            test:assertFalse(metric.tags.hasKey(key), key + " on " + metric.name);
        }
        checked += 1;
    }
    test:assertTrue(checked > 0);
}

function obsHasMetric(string name, map<string> tags) returns boolean {
    foreach observe:Metric metric in observe:getAllMetrics() {
        if metric.name == name && obsHasTags(metric.tags, tags) {
            return true;
        }
    }
    return false;
}

@test:AfterGroups {value: [OBS_GROUP]}
function cleanupObservabilityTest() returns error? {
    check obsDropTables();
}
