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

import static io.ballerina.lib.cdc.observability.CdcObservabilityConstants.NONE;

/**
 * Observer context of the {@code event_*} metrics, with the identity and server tags.
 */
class CdcEventObserverContext extends ObserverContext {

    CdcEventObserverContext(String module, String protocol, String serverAddress, String serverPort) {
        addTag(CdcObservabilityConstants.TAG_MODULE, module);
        addTag(CdcObservabilityConstants.TAG_PROTOCOL, protocol);
        addTag(CdcObservabilityConstants.TAG_TYPE, CdcObservabilityConstants.TYPE_LISTENER);
        addTag(CdcObservabilityConstants.TAG_SERVER_ADDRESS, serverAddress != null ? serverAddress : NONE);
        addTag(CdcObservabilityConstants.TAG_SERVER_PORT, serverPort != null ? serverPort : NONE);
    }

    CdcEventObserverContext(String module, String protocol, String serverAddress, String serverPort,
                            String destination) {
        this(module, protocol, serverAddress, serverPort);
        boolean table = destination != null && !destination.isEmpty() && !NONE.equals(destination);
        addTag(CdcObservabilityConstants.TAG_DESTINATION_TEMPLATE, table ? destination : NONE);
        addTag(CdcObservabilityConstants.TAG_DESTINATION_KIND,
                table ? CdcObservabilityConstants.DESTINATION_KIND_TABLE : NONE);
    }
}
