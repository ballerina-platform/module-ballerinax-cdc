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

import io.ballerina.runtime.observability.ObserveUtils;
import io.ballerina.runtime.observability.metrics.DefaultMetricRegistry;
import io.ballerina.runtime.observability.metrics.Gauge;
import io.ballerina.runtime.observability.metrics.MetricId;
import io.ballerina.runtime.observability.metrics.StatisticConfig;

import java.net.InetAddress;
import java.time.Duration;
import java.util.logging.Level;
import java.util.logging.Logger;

import static io.ballerina.lib.cdc.observability.CdcObservabilityConstants.NONE;

/**
 * Publishes the {@code event_*} metrics.
 */
final class CdcMetricsUtil {

    private static final Logger log = Logger.getLogger(CdcMetricsUtil.class.getName());

    private static final StatisticConfig DURATION_STATISTIC_CONFIG = StatisticConfig.builder()
            .percentiles(0.5, 0.75, 0.9, 0.95, 0.99)
            .expiry(Duration.ofMinutes(5))
            .buckets(10)
            .build();
    // A gauge built with no statistic config is emitted as one series; the default config emits twelve
    private static final StatisticConfig[] NO_STATISTICS = new StatisticConfig[0];

    private static volatile String instanceUrl;
    private static volatile boolean instanceUrlResolved;

    private CdcMetricsUtil() {
    }

    static String getInstanceUrl() {
        if (!instanceUrlResolved) {
            try {
                instanceUrl = InetAddress.getLocalHost().getHostName();
            } catch (Exception e) {
                instanceUrl = null;
            }
            instanceUrlResolved = true;
        }
        return instanceUrl;
    }

    static void reportEventStage(CdcEventObserverContext observerContext, String stage, String outcome,
                                 String reason, String handlerName, String eventType, String backfill) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(CdcObservabilityConstants.TAG_EVENT_STAGE, stage);
            observerContext.addTag(CdcObservabilityConstants.TAG_EVENT_OUTCOME, outcome);
            observerContext.addTag(CdcObservabilityConstants.TAG_EVENT_OUTCOME_REASON, reason != null ? reason : NONE);
            observerContext.addTag(CdcObservabilityConstants.TAG_HANDLER_NAME,
                    handlerName != null ? handlerName : NONE);
            observerContext.addTag(CdcObservabilityConstants.TAG_EVENT_TYPE, eventType != null ? eventType : NONE);
            observerContext.addTag(CdcObservabilityConstants.TAG_EVENT_BACKFILL, backfill != null ? backfill : NONE);
            DefaultMetricRegistry.getInstance().counter(new MetricId(CdcObservabilityConstants.METRIC_EVENTS[0],
                    CdcObservabilityConstants.METRIC_EVENTS[1], observerContext.getAllTags())).increment();
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to report the event stage metric", t);
        }
    }

    static void reportBytesTransferred(CdcEventObserverContext observerContext, long bytes) {
        if (!ObserveUtils.isMetricsEnabled() || bytes <= 0) {
            return;
        }
        try {
            observerContext.addTag(CdcObservabilityConstants.TAG_DIRECTION,
                    CdcObservabilityConstants.DIRECTION_INBOUND);
            DefaultMetricRegistry.getInstance().counter(new MetricId(
                    CdcObservabilityConstants.METRIC_EVENT_BYTES_TRANSFERRED[0],
                    CdcObservabilityConstants.METRIC_EVENT_BYTES_TRANSFERRED[1],
                    observerContext.getAllTags())).increment(bytes);
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to report the bytes transferred metric", t);
        }
    }

    static void reportDatabindingDuration(CdcEventObserverContext observerContext, String handlerName,
                                          String errorType, double durationSecs) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(CdcObservabilityConstants.TAG_HANDLER_NAME, handlerName);
            observerContext.addTag(CdcObservabilityConstants.TAG_ERROR_TYPE, errorType);
            DefaultMetricRegistry.getInstance().gauge(new MetricId(
                    CdcObservabilityConstants.METRIC_DATABINDING_DURATION[0],
                    CdcObservabilityConstants.METRIC_DATABINDING_DURATION[1],
                    observerContext.getAllTags()), DURATION_STATISTIC_CONFIG).setValue(durationSecs);
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to report the databinding duration metric", t);
        }
    }

    static void reportInProgress(CdcEventObserverContext observerContext, String inprogressKind, long value) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(CdcObservabilityConstants.TAG_INPROGRESS_KIND, inprogressKind);
            DefaultMetricRegistry.getInstance().gauge(new MetricId(CdcObservabilityConstants.METRIC_INPROGRESS[0],
                    CdcObservabilityConstants.METRIC_INPROGRESS[1], observerContext.getAllTags()), NO_STATISTICS)
                    .setValue(value);
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to report the in-progress metric", t);
        }
    }

    static void reportLinksActive(CdcEventObserverContext observerContext, int delta) {
        if (!ObserveUtils.isMetricsEnabled()) {
            return;
        }
        try {
            observerContext.addTag(CdcObservabilityConstants.TAG_LINK_KIND, CdcObservabilityConstants.LINK_CONNECTION);
            observerContext.addTag(CdcObservabilityConstants.TAG_DESTINATION_TEMPLATE, NONE);
            Gauge gauge = DefaultMetricRegistry.getInstance().gauge(new MetricId(
                    CdcObservabilityConstants.METRIC_LINKS_ACTIVE[0], CdcObservabilityConstants.METRIC_LINKS_ACTIVE[1],
                    observerContext.getAllTags()), NO_STATISTICS);
            if (delta > 0) {
                gauge.increment();
            } else if (delta < 0) {
                gauge.decrement();
            }
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to report the links active metric", t);
        }
    }
}
