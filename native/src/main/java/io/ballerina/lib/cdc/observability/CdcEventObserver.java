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

import io.ballerina.runtime.api.utils.TypeUtils;
import io.ballerina.runtime.api.values.BError;
import io.ballerina.runtime.observability.ObserveUtils;
import io.ballerina.runtime.observability.ObserverContext;

import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

import static io.ballerina.lib.cdc.observability.CdcObservabilityConstants.NONE;

/**
 * The state the {@code event_*} metrics of one CDC listener are derived from. One instance is created each time the
 * listener starts its Debezium engine.
 */
public final class CdcEventObserver {

    private static final Logger log = Logger.getLogger(CdcEventObserver.class.getName());

    public static final CdcEventObserver DISABLED = new CdcEventObserver(false, new Properties());

    enum LinkState { NEW, UP, DOWN, CLOSED }

    private final boolean enabled;
    private final String module;
    private final String protocol;
    private final String serverAddress;
    private final String serverPort;
    private final String consumerGroup;
    private final String topicPrefix;
    private final long maxBatchSize;
    private final CdcBackfillTracker backfill = new CdcBackfillTracker();
    private final AtomicLong inflight = new AtomicLong();

    private LinkState linkState = LinkState.NEW;
    private boolean streamingConnectionSeen;
    private volatile boolean snapshotLagReported;
    private volatile boolean bufferedReported;
    private ScheduledExecutorService sampler;

    CdcEventObserver(boolean enabled, Properties properties) {
        this.enabled = enabled;
        String[] identity = identityOf(properties.getProperty(CdcObservabilityConstants.PROPERTY_CONNECTOR_CLASS),
                properties.getProperty(CdcObservabilityConstants.PROPERTY_ORACLE_ADAPTER));
        this.module = identity[0];
        this.protocol = identity[1];
        this.serverAddress = canonicalHost(properties.getProperty(CdcObservabilityConstants.PROPERTY_HOSTNAME));
        this.serverPort = portOf(properties.getProperty(CdcObservabilityConstants.PROPERTY_PORT));
        String name = properties.getProperty(CdcObservabilityConstants.PROPERTY_ENGINE_NAME);
        this.consumerGroup = name == null || name.isBlank() ? NONE : name.trim();
        this.topicPrefix = properties.getProperty(CdcObservabilityConstants.PROPERTY_TOPIC_PREFIX);
        this.maxBatchSize = positiveLong(properties.getProperty(CdcObservabilityConstants.PROPERTY_MAX_BATCH_SIZE),
                CdcObservabilityConstants.DEFAULT_MAX_BATCH_SIZE);
    }

    /**
     * Creates the observer of a listener from the Debezium engine properties.
     *
     * @param properties Debezium engine properties
     * @return the observer
     */
    public static CdcEventObserver create(Properties properties) {
        try {
            return new CdcEventObserver(ObserveUtils.isMetricsEnabled(), properties);
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to create the CDC observer", t);
            return DISABLED;
        }
    }

    String getModule() {
        return module;
    }

    String getProtocol() {
        return protocol;
    }

    String getServerAddress() {
        return serverAddress;
    }

    String getServerPort() {
        return serverPort;
    }

    String getConsumerGroup() {
        return consumerGroup;
    }

    public void started() {
        if (!enabled) {
            return;
        }
        try {
            // Registers the gauge at 0, so a listener that never connects reads as down rather than absent
            CdcMetricsUtil.reportLinksActive(context(), 0);
            reportInflight();
            CdcMetricsUtil.reportInProgress(streamContext(), CdcObservabilityConstants.INPROGRESS_INFLIGHT,
                    maxBatchSize, true);
            startSampling();
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to record the CDC listener start", t);
        }
    }

    // The connector has connected to the database once the engine polls it
    public void pollingStarted() {
        linkUp();
    }

    public void closed() {
        stopped(false, null);
    }

    public void failed(Throwable error) {
        stopped(true, error);
    }

    private void stopped(boolean failed, Throwable error) {
        if (!enabled) {
            return;
        }
        try {
            stopSampling();
            // A stopped engine's threads can still call in, and a restarted listener reports to the same series, so
            // only the first stop resets them and nothing is published after it
            synchronized (this) {
                if (linkState == LinkState.CLOSED) {
                    return;
                }
                String transition = linkClosed(failed);
                if (transition != null) {
                    CdcMetricsUtil.reportLinkTransition(context(), transition, !failed ? NONE
                            : error == null ? CdcObservabilityConstants.OTHER_ERROR : errorType(error));
                }
                reportBackfill(backfill.abort());
                inflight.set(0);
                CdcMetricsUtil.reportInProgress(streamContext(), CdcObservabilityConstants.INPROGRESS_INFLIGHT, 0,
                        false);
                if (bufferedReported) {
                    CdcMetricsUtil.reportInProgress(streamContext(), CdcObservabilityConstants.INPROGRESS_BUFFERED,
                            0, false);
                }
            }
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to record the CDC listener stop", t);
        }
    }

    public void received(CdcEventDetails details) {
        if (!enabled || details == null) {
            return;
        }
        try {
            CdcMetricsUtil.reportEventStage(eventContext(details), CdcObservabilityConstants.STAGE_RECEIVED,
                    CdcObservabilityConstants.OUTCOME_SUCCESS, NONE, NONE, details.eventType(), details.backfill());
            CdcMetricsUtil.reportBytesTransferred(destinationContext(details.destination()), details.size());
            if (details.createdMillis() > 0) {
                CdcMetricsUtil.reportBacklogSeconds(streamContext(), details.backfill(),
                        lagSeconds(details.createdMillis(), System.currentTimeMillis()));
                if (details.snapshot() != null) {
                    snapshotLagReported = true;
                }
            }
            if (snapshotLagReported && endsSnapshot(details.snapshot())) {
                // The snapshot is over, so nothing is behind in it any more
                snapshotLagReported = false;
                CdcMetricsUtil.reportBacklogSeconds(streamContext(), CdcEventDetails.SNAPSHOT_TRUE, 0);
            }
            synchronized (this) {
                if (linkState != LinkState.CLOSED) {
                    reportBackfill(backfill.onEvent(details));
                }
            }
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to record a received CDC event", t);
        }
    }

    public void skipped(CdcEventDetails details) {
        if (!enabled || details == null) {
            return;
        }
        CdcMetricsUtil.reportEventStage(eventContext(details), CdcObservabilityConstants.STAGE_RECEIVED,
                CdcObservabilityConstants.OUTCOME_SKIPPED, CdcObservabilityConstants.REASON_NO_HANDLER_MATCHED, NONE,
                details.eventType(), details.backfill());
    }

    // The engine has the event's offset, but flushes it later, so a stop before the flush delivers the event again
    public void settled(CdcEventDetails details, String handlerName) {
        if (!enabled) {
            return;
        }
        if (details != null) {
            CdcMetricsUtil.reportEventStage(eventContext(details), CdcObservabilityConstants.STAGE_SETTLED,
                    CdcObservabilityConstants.OUTCOME_ACCEPTED, NONE, handlerName, details.eventType(),
                    details.backfill());
        }
        if (inflight.getAndUpdate(count -> count > 0 ? count - 1 : 0) > 0) {
            reportInflight();
        }
    }

    public void bound(CdcEventDetails details, String handlerName, long startNanos, Throwable error) {
        if (!enabled || details == null) {
            return;
        }
        CdcMetricsUtil.reportDatabindingDuration(destinationContext(details.destination()), handlerName,
                errorType(error), (System.nanoTime() - startNanos) / 1_000_000_000.0);
    }

    public void batchStarted(int size) {
        if (!enabled) {
            return;
        }
        inflight.set(Math.max(0, size));
        reportInflight();
    }

    public void batchFinished() {
        if (!enabled) {
            return;
        }
        if (inflight.getAndSet(0) != 0) {
            reportInflight();
        }
    }

    long inflight() {
        return inflight.get();
    }

    private synchronized void reportInflight() {
        if (linkState != LinkState.CLOSED) {
            CdcMetricsUtil.reportInProgress(streamContext(), CdcObservabilityConstants.INPROGRESS_INFLIGHT,
                    inflight.get(), false);
        }
    }

    private synchronized void startSampling() {
        if (sampler != null || topicPrefix == null || topicPrefix.isBlank()) {
            return;
        }
        CdcEngineMetricsReader reader = new CdcEngineMetricsReader(topicPrefix.trim());
        sampler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "cdc-observability-" + consumerGroup);
            thread.setDaemon(true);
            return thread;
        });
        sampler.scheduleWithFixedDelay(() -> sample(reader.read()), CdcObservabilityConstants.SAMPLING_INTERVAL_SECONDS,
                CdcObservabilityConstants.SAMPLING_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private synchronized void stopSampling() {
        if (sampler != null) {
            sampler.shutdownNow();
            sampler = null;
        }
    }

    void sample(CdcEngineMetricsReader.Sample sample) {
        if (!enabled || sample == null) {
            return;
        }
        try {
            if (Boolean.TRUE.equals(sample.connected())) {
                synchronized (this) {
                    streamingConnectionSeen = true;
                }
                linkUp();
            } else if (Boolean.FALSE.equals(sample.connected()) && hasStreamed()) {
                linkDown();
            }
            long queued = sample.queued();
            synchronized (this) {
                if (linkState == LinkState.CLOSED) {
                    return;
                }
                if (queued >= 0) {
                    bufferedReported = true;
                    CdcMetricsUtil.reportInProgress(streamContext(), CdcObservabilityConstants.INPROGRESS_BUFFERED,
                            queued, false);
                    CdcMetricsUtil.reportInProgress(streamContext(), CdcObservabilityConstants.INPROGRESS_BUFFERED,
                            sample.queueCapacity(), true);
                }
                if (Boolean.TRUE.equals(sample.snapshotAborted())) {
                    reportBackfill(backfill.abort());
                }
            }
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to record the Debezium connector metrics", t);
        }
    }

    private synchronized boolean hasStreamed() {
        return streamingConnectionSeen;
    }

    private void linkUp() {
        if (!enabled) {
            return;
        }
        String transition = linkTransition(true);
        if (transition != null) {
            CdcMetricsUtil.reportLinksActive(context(), 1);
            CdcMetricsUtil.reportLinkTransition(context(), transition, NONE);
        }
    }

    private void linkDown() {
        String transition = linkTransition(false);
        if (transition != null) {
            CdcMetricsUtil.reportLinksActive(context(), -1);
            CdcMetricsUtil.reportLinkTransition(context(), transition, NONE);
        }
    }

    // Returns the transition, or null when nothing changed
    synchronized String linkTransition(boolean up) {
        if (up) {
            if (linkState == LinkState.NEW || linkState == LinkState.DOWN) {
                String transition = linkState == LinkState.NEW ? CdcObservabilityConstants.TRANSITION_OPENED
                        : CdcObservabilityConstants.TRANSITION_RECONNECTED;
                linkState = LinkState.UP;
                return transition;
            }
            return null;
        }
        if (linkState == LinkState.UP) {
            linkState = LinkState.DOWN;
            return CdcObservabilityConstants.TRANSITION_FAILED;
        }
        return null;
    }

    // Returns the transition, or null when nothing is to be counted
    synchronized String linkClosed(boolean failed) {
        LinkState previous = linkState;
        if (previous == LinkState.CLOSED) {
            return null;
        }
        linkState = LinkState.CLOSED;
        if (previous == LinkState.UP) {
            CdcMetricsUtil.reportLinksActive(context(), -1);
            return failed ? CdcObservabilityConstants.TRANSITION_FAILED : CdcObservabilityConstants.TRANSITION_CLOSED;
        }
        if (previous == LinkState.NEW) {
            // A failure before connecting is a failed connect; a stop before then had no link
            return failed ? CdcObservabilityConstants.TRANSITION_FAILED : null;
        }
        // The link was already counted as failed when it went down
        return failed ? null : CdcObservabilityConstants.TRANSITION_CLOSED;
    }

    synchronized LinkState linkState() {
        return linkState;
    }

    private void reportBackfill(Map<String, String> changes) {
        for (Map.Entry<String, String> change : changes.entrySet()) {
            CdcMetricsUtil.reportBackfillState(module, protocol, serverAddress, serverPort, consumerGroup,
                    change.getKey(), change.getValue());
        }
    }

    CdcBackfillTracker backfillTracker() {
        return backfill;
    }

    private CdcEventObserverContext context() {
        return new CdcEventObserverContext(module, protocol, serverAddress, serverPort);
    }

    private CdcEventObserverContext destinationContext(String destination) {
        return new CdcEventObserverContext(module, protocol, serverAddress, serverPort, destination);
    }

    // The change stream and its queue are shared by every table
    private CdcEventObserverContext streamContext() {
        CdcEventObserverContext observerContext = destinationContext(NONE);
        observerContext.addTag(CdcObservabilityConstants.TAG_CONSUMER_GROUP, consumerGroup);
        observerContext.addTag(CdcObservabilityConstants.TAG_DESTINATION_PARTITION, NONE);
        return observerContext;
    }

    private CdcEventObserverContext eventContext(CdcEventDetails details) {
        CdcEventObserverContext observerContext = destinationContext(details.destination());
        observerContext.addTag(CdcObservabilityConstants.TAG_CONSUMER_GROUP, consumerGroup);
        observerContext.addTag(CdcObservabilityConstants.TAG_DESTINATION_PARTITION, NONE);
        return observerContext;
    }

    // The runtime times handler runs itself and reads these tags when the run ends
    void tagRuntimeContext(ObserverContext context, CdcEventDetails details, String handlerName) {
        if (context == null) {
            return;
        }
        context.addTag(CdcObservabilityConstants.TAG_MODULE, module);
        context.addTag(CdcObservabilityConstants.TAG_PROTOCOL, protocol);
        context.addTag(CdcObservabilityConstants.TAG_TYPE, CdcObservabilityConstants.TYPE_LISTENER);
        context.addTag(CdcObservabilityConstants.TAG_DESTINATION_TEMPLATE,
                details == null ? NONE : details.destination());
        context.addTag(CdcObservabilityConstants.TAG_HANDLER_NAME, handlerName);
        String instanceUrl = CdcMetricsUtil.getInstanceUrl();
        if (instanceUrl != null) {
            context.addTag(CdcObservabilityConstants.TAG_INSTANCE_URL, instanceUrl);
        }
    }

    static String[] identityOf(String connectorClass, String oracleAdapter) {
        String connector = connectorClass == null ? "" : connectorClass.toLowerCase(Locale.ROOT);
        if (connector.contains(".mysql.") || connector.contains(".mariadb.")) {
            return new String[]{CdcObservabilityConstants.MODULE_MYSQL, CdcObservabilityConstants.PROTOCOL_BINLOG};
        }
        if (connector.contains(".postgresql.")) {
            return new String[]{CdcObservabilityConstants.MODULE_POSTGRESQL,
                    CdcObservabilityConstants.PROTOCOL_LOGICAL_REPLICATION};
        }
        if (connector.contains(".sqlserver.")) {
            return new String[]{CdcObservabilityConstants.MODULE_MSSQL,
                    CdcObservabilityConstants.PROTOCOL_CHANGE_TABLES};
        }
        if (connector.contains(".oracle.")) {
            String adapter = oracleAdapter == null ? "" : oracleAdapter.trim().toLowerCase(Locale.ROOT);
            String protocol = switch (adapter) {
                case "xstream" -> CdcObservabilityConstants.PROTOCOL_XSTREAM;
                case "olr" -> CdcObservabilityConstants.PROTOCOL_OPENLOGREPLICATOR;
                default -> CdcObservabilityConstants.PROTOCOL_LOGMINER;
            };
            return new String[]{CdcObservabilityConstants.MODULE_ORACLE, protocol};
        }
        return new String[]{CdcObservabilityConstants.MODULE_CDC, NONE};
    }

    // One server is always one series
    static String canonicalHost(String host) {
        if (host == null || host.isBlank()) {
            return NONE;
        }
        String canonical = host.trim().toLowerCase(Locale.ROOT);
        if (canonical.startsWith("[") && canonical.endsWith("]")) {
            canonical = canonical.substring(1, canonical.length() - 1);
        }
        return canonical.isEmpty() ? NONE : canonical;
    }

    static String portOf(String port) {
        if (port == null || port.isBlank()) {
            return NONE;
        }
        try {
            return String.valueOf(Integer.parseInt(port.trim()));
        } catch (NumberFormatException e) {
            return NONE;
        }
    }

    static double lagSeconds(long createdMillis, long nowMillis) {
        return Math.max(0, nowMillis - createdMillis) / 1000.0;
    }

    // A streaming event, or the last event of the initial snapshot
    static boolean endsSnapshot(String snapshot) {
        return snapshot == null || CdcEventDetails.SNAPSHOT_LAST.equals(snapshot);
    }

    private static long positiveLong(String value, long defaultValue) {
        try {
            long parsed = value == null ? defaultValue : Long.parseLong(value.trim());
            return parsed > 0 ? parsed : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    static String errorType(Throwable error) {
        if (error == null) {
            return NONE;
        }
        if (error instanceof BError bError) {
            String name = TypeUtils.getType(bError).getName();
            return name == null || name.isEmpty() ? CdcObservabilityConstants.OTHER_ERROR : name;
        }
        String name = error.getClass().getSimpleName();
        return name.isEmpty() ? CdcObservabilityConstants.OTHER_ERROR : name;
    }
}
