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

import io.ballerina.runtime.observability.ObserverContext;
import io.ballerina.runtime.observability.tracer.BSpan;

import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Observer context of a CDC handler run, which tags the handler span with the change event.
 */
class CdcDeliveryObserverContext extends ObserverContext {

    private static final Logger log = Logger.getLogger(CdcDeliveryObserverContext.class.getName());

    private final Map<String, String> spanTags;

    CdcDeliveryObserverContext(CdcEventObserver observer, CdcEventDetails details) {
        this.spanTags = CdcTracingUtil.spanTags(observer, details);
    }

    Map<String, String> getSpanTags() {
        return spanTags;
    }

    @Override
    public void setSpan(BSpan span) {
        super.setSpan(span);
        if (span == null) {
            return;
        }
        try {
            span.addTags(spanTags);
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to tag a CDC handler span", t);
        }
    }
}
