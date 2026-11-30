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

import java.lang.management.ManagementFactory;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.management.MBeanServer;
import javax.management.ObjectName;

/**
 * Reads the Debezium connector's JMX metrics. Nothing is read when the MBeans are not registered.
 */
final class CdcEngineMetricsReader {

    private static final Logger log = Logger.getLogger(CdcEngineMetricsReader.class.getName());

    private static final String CONTEXT_STREAMING = "streaming";
    private static final String CONTEXT_SNAPSHOT = "snapshot";

    private final String serverName;

    // A field that could not be read is null, or -1 for a count
    record Sample(Boolean connected, long queueCapacity, long queueRemaining, Boolean snapshotAborted) {

        static final Sample EMPTY = new Sample(null, -1, -1, null);

        long queued() {
            return queueCapacity < 0 || queueRemaining < 0 ? -1 : Math.max(0, queueCapacity - queueRemaining);
        }
    }

    CdcEngineMetricsReader(String serverName) {
        this.serverName = serverName;
    }

    Sample read() {
        if (serverName == null || serverName.isEmpty()) {
            return Sample.EMPTY;
        }
        try {
            MBeanServer server = ManagementFactory.getPlatformMBeanServer();
            Set<ObjectName> names = server.queryNames(new ObjectName("debezium.*:type=connector-metrics,*"), null);
            Boolean connected = null;
            long capacity = -1;
            long remaining = -1;
            Boolean aborted = null;
            for (ObjectName name : names) {
                if (!serverName.equals(unquote(name.getKeyProperty("server")))) {
                    continue;
                }
                String context = unquote(name.getKeyProperty("context"));
                if (CONTEXT_STREAMING.equals(context)) {
                    Object value = attribute(server, name, "Connected");
                    if (value instanceof Boolean up) {
                        connected = connected == null ? up : connected && up;
                    }
                    long[] queue = queue(server, name);
                    if (queue[0] >= 0 && queue[1] >= 0) {
                        capacity = Math.max(0, capacity) + queue[0];
                        remaining = Math.max(0, remaining) + queue[1];
                    }
                } else if (CONTEXT_SNAPSHOT.equals(context)) {
                    Object value = attribute(server, name, "SnapshotAborted");
                    if (value instanceof Boolean snapshotAborted) {
                        aborted = aborted == null ? snapshotAborted : aborted || snapshotAborted;
                    }
                }
            }
            return new Sample(connected, capacity, remaining, aborted);
        } catch (Throwable t) {
            log.log(Level.FINE, "Failed to read the Debezium connector metrics", t);
            return Sample.EMPTY;
        }
    }

    private static long[] queue(MBeanServer server, ObjectName name) {
        Object capacity = attribute(server, name, "QueueTotalCapacity");
        Object remaining = attribute(server, name, "QueueRemainingCapacity");
        return new long[]{capacity instanceof Number number ? number.longValue() : -1,
                remaining instanceof Number number ? number.longValue() : -1};
    }

    private static Object attribute(MBeanServer server, ObjectName name, String attribute) {
        try {
            return server.getAttribute(name, attribute);
        } catch (Throwable t) {
            return null;
        }
    }

    // Debezium quotes a value that has characters JMX does not allow in a name
    static String unquote(String value) {
        if (value != null && value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            try {
                return ObjectName.unquote(value);
            } catch (IllegalArgumentException e) {
                return value;
            }
        }
        return value;
    }
}
