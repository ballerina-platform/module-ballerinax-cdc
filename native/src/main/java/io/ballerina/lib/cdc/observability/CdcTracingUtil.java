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

import io.ballerina.runtime.observability.ObservabilityConstants;
import io.ballerina.runtime.observability.ObserveUtils;
import io.ballerina.runtime.observability.ObserverContext;

import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import static io.ballerina.lib.cdc.observability.CdcObservabilityConstants.NONE;

/**
 * Creates the observer context the runtime starts each CDC handler span from.
 */
public final class CdcTracingUtil {

    private static final Logger log = Logger.getLogger(CdcTracingUtil.class.getName());

    private CdcTracingUtil() {
    }

    /**
     * Returns the strand properties of a handler run, or {@code null} when observability is off.
     *
     * @param observer    the listener's observer
     * @param details     the change event, or {@code null}
     * @param handlerName the handler
     * @return the strand properties, or {@code null}
     */
    public static Map<String, Object> handlerProperties(CdcEventObserver observer, CdcEventDetails details,
                                                        String handlerName) {
        ObserverContext context = createHandlerContext(observer, details, handlerName);
        if (context == null) {
            return null;
        }
        Map<String, Object> properties = new HashMap<>();
        properties.put(ObservabilityConstants.KEY_OBSERVER_CONTEXT, context);
        return properties;
    }

    static ObserverContext createHandlerContext(CdcEventObserver observer, CdcEventDetails details,
                                                String handlerName) {
        if (observer == null || !ObserveUtils.isObservabilityEnabled()) {
            return null;
        }
        try {
            ObserverContext context = ObserveUtils.isTracingEnabled()
                    ? new CdcDeliveryObserverContext(observer, details)
                    : new ObserverContext();
            observer.tagRuntimeContext(context, details, handlerName);
            return context;
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to create the observer context of a CDC handler", t);
            return null;
        }
    }

    static Map<String, String> spanTags(CdcEventObserver observer, CdcEventDetails details) {
        Map<String, String> tags = new HashMap<>();
        tags.put(CdcObservabilityConstants.TAG_SERVER_ADDRESS, observer.getServerAddress());
        tags.put(CdcObservabilityConstants.TAG_SERVER_PORT, observer.getServerPort());
        if (!NONE.equals(observer.getConsumerGroup())) {
            tags.put(CdcObservabilityConstants.TAG_CONSUMER_GROUP, observer.getConsumerGroup());
        }
        if (details == null) {
            return tags;
        }
        if (details.isTableEvent()) {
            tags.put(CdcObservabilityConstants.TAG_DESTINATION_KIND, CdcObservabilityConstants.DESTINATION_KIND_TABLE);
            tags.put(CdcObservabilityConstants.TAG_DESTINATION_NAME, details.destination());
        }
        tags.put(CdcObservabilityConstants.TAG_EVENT_TYPE, details.eventType());
        tags.put(CdcObservabilityConstants.TAG_EVENT_BACKFILL, details.backfill());
        tags.put(CdcObservabilityConstants.TAG_EVENT_SIZE, String.valueOf(details.size()));
        putIfPresent(tags, CdcObservabilityConstants.TAG_VENDOR_EVENT_TYPE, details.operation());
        putIfPresent(tags, CdcObservabilityConstants.TAG_EVENT_POSITION, details.position());
        putIfPresent(tags, CdcObservabilityConstants.TAG_TRANSACTION_ID, details.transactionId());
        if (details.createdMillis() > 0) {
            tags.put(CdcObservabilityConstants.TAG_EVENT_CREATED, String.valueOf(details.createdMillis()));
        }
        return tags;
    }

    private static void putIfPresent(Map<String, String> tags, String key, String value) {
        if (value != null && !value.isEmpty()) {
            tags.put(key, value);
        }
    }
}
