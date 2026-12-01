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

/**
 * Metric names, tag keys and tag values of the event-integration observability standard.
 */
public final class CdcObservabilityConstants {

    static final String[] METRIC_EVENTS = {"event_total", "Events finishing each stage of their lifecycle"};
    static final String[] METRIC_EVENT_BYTES_TRANSFERRED = {
            "event_bytes_transferred_total", "Total payload bytes moved"};
    static final String[] METRIC_DATABINDING_DURATION = {
            "event_databinding_duration_seconds", "Time taken to bind received payloads to the handler's type"};
    static final String[] METRIC_INPROGRESS = {
            "event_inprogress", "Events taken from the source but not yet finished"};
    static final String[] METRIC_INPROGRESS_SECONDS = {
            "event_inprogress_seconds", "Age of the newest change event received, behind the source commit time"};
    static final String[] METRIC_INPROGRESS_LIMIT = {
            "event_inprogress_limit", "Configured ceiling of the events taken from the source but not yet finished"};
    static final String[] METRIC_LINKS_ACTIVE = {
            "event_links_active", "Links to the source database that are currently up"};
    static final String[] METRIC_LINK_TRANSITIONS = {
            "event_link_transitions_total", "Changes to the links to the source database"};
    static final String[] METRIC_BACKFILL_STATE = {
            "event_backfill_state", "State of the initial snapshot of each table: 1 for the current state, else 0"};

    static final String TAG_ERROR_TYPE = "error.type";
    static final String TAG_SERVER_ADDRESS = "server.address";
    static final String TAG_SERVER_PORT = "server.port";
    static final String TAG_MODULE = "module";
    static final String TAG_PROTOCOL = "protocol";
    static final String TAG_TYPE = "type";
    static final String TAG_DIRECTION = "direction";
    // Only on the runtime's own metrics, not on the event_* metrics
    static final String TAG_INSTANCE_URL = "host";
    static final String TAG_DESTINATION_TEMPLATE = "destination.template";
    static final String TAG_DESTINATION_KIND = "destination.kind";
    static final String TAG_DESTINATION_NAME = "destination.name";
    static final String TAG_CONSUMER_GROUP = "consumer.group";
    static final String TAG_DESTINATION_PARTITION = "destination.partition";
    static final String TAG_EVENT_STAGE = "event.stage";
    static final String TAG_EVENT_OUTCOME = "event.outcome";
    static final String TAG_EVENT_OUTCOME_REASON = "event.outcome_reason";
    static final String TAG_HANDLER_NAME = "handler.name";
    static final String TAG_EVENT_TYPE = "event.type";
    static final String TAG_EVENT_BACKFILL = "event.backfill";
    static final String TAG_INPROGRESS_KIND = "inprogress.kind";
    static final String TAG_LINK_KIND = "link.kind";
    static final String TAG_LINK_TRANSITION = "link.transition";
    static final String TAG_BACKFILL_STATE = "backfill.state";

    // Span-only tags: their values are unbounded
    static final String TAG_EVENT_SIZE = "event.size";
    static final String TAG_EVENT_POSITION = "event.position";
    static final String TAG_EVENT_CREATED = "event.created";
    static final String TAG_TRANSACTION_ID = "transaction.id";
    static final String TAG_VENDOR_EVENT_TYPE = "vendor.event_type";

    public static final String NONE = "none";
    static final String OTHER_ERROR = "_OTHER";

    static final String MODULE_CDC = "cdc";
    static final String MODULE_MYSQL = "mysql.cdc";
    static final String MODULE_POSTGRESQL = "postgresql.cdc";
    static final String MODULE_MSSQL = "mssql.cdc";
    static final String MODULE_ORACLE = "oracledb.cdc";

    static final String PROTOCOL_BINLOG = "binlog";
    static final String PROTOCOL_LOGICAL_REPLICATION = "logical_replication";
    static final String PROTOCOL_CHANGE_TABLES = "change_tables";
    static final String PROTOCOL_LOGMINER = "logminer";
    static final String PROTOCOL_XSTREAM = "xstream";
    static final String PROTOCOL_OPENLOGREPLICATOR = "openlogreplicator";

    static final String TYPE_LISTENER = "listener";
    static final String DESTINATION_KIND_TABLE = "table";
    static final String DIRECTION_INBOUND = "inbound";

    static final String EVENT_TYPE_CREATE = "create";
    static final String EVENT_TYPE_UPDATE = "update";
    static final String EVENT_TYPE_DELETE = "delete";
    static final String EVENT_TYPE_READ = "read";
    static final String EVENT_TYPE_TRUNCATE = "truncate";
    static final String EVENT_TYPE_MESSAGE = "message";
    static final String EVENT_TYPE_SCHEMA_CHANGE = "schema_change";
    static final String EVENT_TYPE_TRANSACTION = "transaction";

    static final String STAGE_RECEIVED = "received";
    static final String STAGE_SETTLED = "settled";

    static final String OUTCOME_SUCCESS = "success";
    static final String OUTCOME_SKIPPED = "skipped";
    static final String OUTCOME_ACCEPTED = "accepted";

    static final String REASON_NO_HANDLER_MATCHED = "no_handler_matched";

    static final String INPROGRESS_BACKLOG = "backlog";
    static final String INPROGRESS_BUFFERED = "buffered";
    static final String INPROGRESS_INFLIGHT = "inflight";

    static final String LINK_CONNECTION = "connection";
    static final String TRANSITION_OPENED = "opened";
    static final String TRANSITION_CLOSED = "closed";
    static final String TRANSITION_FAILED = "failed";
    static final String TRANSITION_RECONNECTED = "reconnected";

    static final String BACKFILL_RUNNING = "running";
    static final String BACKFILL_COMPLETED = "completed";
    static final String BACKFILL_ABORTED = "aborted";

    // Debezium engine properties read for the tags; credentials are never read
    static final String PROPERTY_CONNECTOR_CLASS = "connector.class";
    static final String PROPERTY_HOSTNAME = "database.hostname";
    static final String PROPERTY_PORT = "database.port";
    static final String PROPERTY_ENGINE_NAME = "name";
    static final String PROPERTY_TOPIC_PREFIX = "topic.prefix";
    static final String PROPERTY_MAX_BATCH_SIZE = "max.batch.size";
    static final String PROPERTY_ORACLE_ADAPTER = "database.connection.adapter";

    // Debezium's default max.batch.size
    static final long DEFAULT_MAX_BATCH_SIZE = 2048;
    static final long SAMPLING_INTERVAL_SECONDS = 10;

    private CdcObservabilityConstants() {
    }
}
