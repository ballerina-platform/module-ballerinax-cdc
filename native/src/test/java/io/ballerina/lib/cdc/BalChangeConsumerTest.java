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

package io.ballerina.lib.cdc;

import io.ballerina.runtime.api.Module;
import io.ballerina.runtime.api.Runtime;
import io.ballerina.runtime.api.concurrent.StrandMetadata;
import io.ballerina.runtime.api.values.BFunctionPointer;
import io.ballerina.runtime.api.values.BObject;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Tests how the change consumer runs service methods.
 */
public class BalChangeConsumerTest {

    // A runtime whose callMethod runs the given function
    private static Runtime runtime(Function<Object[], Object> method) {
        return new Runtime() {
            @Override
            public Object init() {
                return null;
            }

            @Override
            public Object start() {
                return null;
            }

            @Override
            public void stop() {
            }

            @Override
            public Object callFunction(Module module, String functionName, StrandMetadata metadata,
                                       Object... args) {
                return null;
            }

            @Override
            public Object callMethod(BObject object, String methodName, StrandMetadata metadata, Object... args) {
                return method.apply(args);
            }

            @Override
            public void registerListener(BObject listener) {
            }

            @Override
            public void deregisterListener(BObject listener) {
            }

            @Override
            public void registerStopHandler(BFunctionPointer stopHandler) {
            }
        };
    }

    private static BalChangeConsumer consumer(Function<Object[], Object> method) {
        return new BalChangeConsumer(new HashMap<>(), runtime(method));
    }

    @Test
    public void testEachCallRunsOnANewThread() {
        Map<Integer, Thread> threads = new HashMap<>();
        BalChangeConsumer consumer = consumer(args -> {
            threads.put((Integer) args[0], Thread.currentThread());
            return "result-" + args[0];
        });
        StrandMetadata metadata = new StrandMetadata(true, null);
        Assert.assertEquals(consumer.callMethod(null, "onCreate", metadata, 1), "result-1");
        Assert.assertEquals(consumer.callMethod(null, "onCreate", metadata, 2), "result-2");
        Assert.assertNotSame(threads.get(1), Thread.currentThread());
        Assert.assertNotSame(threads.get(1), threads.get(2));
        Assert.assertTrue(threads.get(1).isVirtual());
        Assert.assertFalse(threads.get(1).isAlive(), "the call returned before its thread finished");
    }

    @Test
    public void testExceptionIsRethrownUnchanged() {
        IllegalStateException failure = new IllegalStateException("panic");
        BalChangeConsumer consumer = consumer(args -> {
            throw failure;
        });
        try {
            consumer.callMethod(null, "onCreate", new StrandMetadata(false, null));
            Assert.fail("the exception was not rethrown");
        } catch (IllegalStateException e) {
            Assert.assertSame(e, failure);
        }
    }

    @Test
    public void testCheckedExceptionIsRethrownUnchanged() {
        java.io.IOException failure = new java.io.IOException("thrown without being declared");
        BalChangeConsumer consumer = consumer(args -> {
            throw BalChangeConsumerTest.<RuntimeException>sneaky(failure);
        });
        try {
            consumer.callMethod(null, "onCreate", new StrandMetadata(false, null));
            Assert.fail("the checked exception was not rethrown");
        } catch (Throwable e) {
            Assert.assertSame(e, failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T sneaky(Throwable throwable) throws T {
        throw (T) throwable;
    }

    @Test
    public void testErrorIsRethrownUnchanged() {
        StackOverflowError failure = new StackOverflowError();
        BalChangeConsumer consumer = consumer(args -> {
            throw failure;
        });
        try {
            consumer.callMethod(null, "onError", new StrandMetadata(false, null));
            Assert.fail("the error was not rethrown");
        } catch (StackOverflowError e) {
            Assert.assertSame(e, failure);
        }
    }

    @Test
    public void testInterruptIsNotPassedOnAndStaysSet() throws InterruptedException {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean methodInterrupted = new AtomicBoolean();
        BalChangeConsumer consumer = consumer(args -> {
            running.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                methodInterrupted.set(true);
            }
            return "finished";
        });
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicBoolean callerInterrupted = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            result.set(consumer.callMethod(null, "onCreate", new StrandMetadata(true, null)));
            callerInterrupted.set(Thread.currentThread().isInterrupted());
        });
        caller.start();
        Assert.assertTrue(running.await(10, TimeUnit.SECONDS));
        caller.interrupt();
        caller.join(TimeUnit.MILLISECONDS.toMillis(500));
        Assert.assertTrue(caller.isAlive(), "the caller did not wait for the method");
        release.countDown();
        caller.join(TimeUnit.SECONDS.toMillis(10));
        Assert.assertFalse(caller.isAlive());
        Assert.assertFalse(methodInterrupted.get(), "the interrupt was passed on to the method");
        Assert.assertEquals(result.get(), "finished", "the caller did not wait for the method");
        Assert.assertTrue(callerInterrupted.get(), "the caller's interrupt was not kept");
    }
}
