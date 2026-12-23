package com.benjsicam.blog.gateway.testing;

import io.grpc.Status;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Failures and side effects that a test sets up on the methods of a fake microservice. */
public final class CallHooks {

    private final Map<String, Deque<Runnable>> once = new ConcurrentHashMap<>();
    private final Map<String, Status> always = new ConcurrentHashMap<>();

    public void reset() {
        once.clear();
        always.clear();
    }

    /** Makes every call of a method fail with a status, until the next test. */
    public void fail(String method, Status status) {
        always.put(method, status);
    }

    /** Makes the next call of a method fail with a status. */
    public void failOnce(String method, Status status) {
        runOnce(
                method,
                () -> {
                    throw status.asRuntimeException();
                });
    }

    /** Runs something (a change made meanwhile, a failure) before the next call of a method. */
    public void runOnce(String method, Runnable action) {
        once.computeIfAbsent(method, name -> new ArrayDeque<>()).add(action);
    }

    void before(String method) {
        Deque<Runnable> actions = once.get(method);
        Runnable action = actions == null ? null : actions.poll();
        if (action != null) {
            action.run();
        }
        Status status = always.get(method);
        if (status != null) {
            throw status.asRuntimeException();
        }
    }
}
