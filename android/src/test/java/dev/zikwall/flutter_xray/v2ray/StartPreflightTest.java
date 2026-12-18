package dev.zikwall.flutter_xray.v2ray;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

public class StartPreflightTest {
    private final ArrayDeque<Runnable> worker = new ArrayDeque<>();
    private final ArrayDeque<Runnable> platform = new ArrayDeque<>();
    private final List<String> events = new ArrayList<>();
    private final StartPreflight<String> gate = new StartPreflight<>(worker::add, platform::add);

    private StartPreflight.Reply<String> reply() {
        return new StartPreflight.Reply<String>() {
            public void ready(String value) { events.add(value); }
            public void failed(RuntimeException e) { events.add("error"); }
            public void cancelled() { events.add("cancel"); }
        };
    }

    @Test public void startIsAsynchronousAndRejectsDuplicate() {
        gate.submit(() -> "started", reply());
        assertTrue(gate.busy());
        assertThrows(IllegalStateException.class, () -> gate.submit(() -> "duplicate", reply()));
        worker.remove().run();
        assertTrue(events.isEmpty());
        platform.remove().run();
        gate.cancel();
        assertEquals(Arrays.asList("started"), events);
        assertFalse(gate.busy());
    }

    @Test public void stopBeforeLookupDoesNotStartLater() {
        gate.submit(() -> { throw new AssertionError("cancelled lookup"); }, reply());
        gate.cancel();
        gate.cancel();
        worker.remove().run();
        assertTrue(platform.isEmpty());
        assertEquals(Arrays.asList("cancel"), events);
    }

    @Test public void reconnectIgnoresQueuedCompletionOfOldStart() {
        gate.submit(() -> "old", reply());
        worker.remove().run();
        gate.cancel();
        gate.submit(() -> "new", reply());
        worker.remove().run();
        platform.remove().run();
        assertTrue(gate.busy());
        platform.remove().run();
        assertEquals(Arrays.asList("cancel","new"), events);
    }

    @Test public void cancelDuringLookupSuppressesSuccess() {
        gate.submit(() -> { gate.cancel(); return "late"; }, reply());
        worker.remove().run();
        Thread.interrupted();
        while (!platform.isEmpty()) platform.remove().run();
        assertEquals(Arrays.asList("cancel"), events);
    }

    @Test public void errorsAndExecutorRejectionReleaseSlot() {
        gate.submit(() -> { throw new SecurityException(); }, reply());
        worker.remove().run();
        platform.remove().run();
        assertFalse(gate.busy());
        StartPreflight<String> rejected = new StartPreflight<>(
                r -> {throw new RejectedExecutionException();}, platform::add);
        rejected.submit(() -> "ignored", reply());
        assertFalse(rejected.busy());
        assertEquals(Arrays.asList("error","error"), events);
    }
}
