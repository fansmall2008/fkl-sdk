package com.fkl.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fkl.sdk.exception.FkTransportException;
import com.fkl.sdk.model.ControlCommand;
import com.fkl.sdk.model.ControlConnected;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * An open {@code GET /control/stream} Server-Sent Events connection (Agent API v1 incremental control channel).
 * <p>
 * A background daemon thread parses the SSE stream ({@code connected} / {@code command} events, ignoring
 * comments and unknown events) and queues the result; the caller consumes it from a single thread via
 * {@link #awaitConnected(Duration)} and {@link #nextCommand(Duration)}. Reconnection, backoff and result
 * reporting are the caller's responsibility ({@link FkClient#openControlStream()} never retries).
 */
public final class ControlStream implements AutoCloseable {

    private static final Object END = new Object();

    private final InputStream input;
    private final ObjectMapper mapper;
    private final LinkedBlockingQueue<Object> events = new LinkedBlockingQueue<>();
    private final Deque<ControlCommand> pendingCommands = new ArrayDeque<>();
    private final Thread reader;
    private volatile boolean closed;
    private volatile Throwable error;

    ControlStream(InputStream input, ObjectMapper mapper) {
        this.input = input;
        this.mapper = mapper;
        this.reader = new Thread(this::readLoop, "fkl-sdk-control-stream");
        this.reader.setDaemon(true);
        this.reader.start();
    }

    /**
     * Blocks until the {@code connected} event arrives.
     *
     * @param timeout maximum wait, or {@code null} to wait indefinitely
     * @return the connected payload, or {@code null} when the timeout elapses first
     * @throws FkTransportException when the stream ends or fails before the connected event
     */
    public ControlConnected awaitConnected(Duration timeout) {
        long deadline = deadlineNanos(timeout);
        while (true) {
            Object item = poll(timeout == null ? null : remainingMillis(deadline));
            if (item == null) {
                return null;
            }
            if (item instanceof ControlConnected connected) {
                return connected;
            }
            if (item == END) {
                throw new FkTransportException("Control stream ended before the connected event", error);
            }
            if (item instanceof ControlCommand command) {
                pendingCommands.addLast(command);
            }
        }
    }

    /**
     * Returns the next {@code command} event.
     *
     * @param timeout maximum wait, or {@code null} to wait indefinitely
     * @return the next command, or {@code null} when the timeout elapses or the stream has ended
     */
    public ControlCommand nextCommand(Duration timeout) {
        if (!pendingCommands.isEmpty()) {
            return pendingCommands.pollFirst();
        }
        long deadline = deadlineNanos(timeout);
        while (true) {
            Object item = poll(timeout == null ? null : remainingMillis(deadline));
            if (item == null) {
                return null;
            }
            if (item instanceof ControlCommand command) {
                return command;
            }
            if (item == END) {
                return null;
            }
            // Connected events are consumed by awaitConnected and skipped here.
        }
    }

    /** Whether the stream has ended (EOF or read error) or was closed by the caller. */
    public boolean isClosed() {
        return closed;
    }

    /** The read error that terminated the stream, or {@code null} for a clean EOF or caller close. */
    public Throwable error() {
        return error;
    }

    /** Closes the underlying connection. Idempotent. */
    @Override
    public void close() {
        closed = true;
        try {
            input.close();
        } catch (IOException ignored) {
            // best effort
        }
        reader.interrupt();
    }

    private void readLoop() {
        String event = null;
        StringBuilder data = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) {
                    dispatch(event, data.length() == 0 ? null : data.toString());
                    event = null;
                    data.setLength(0);
                    continue;
                }
                if (line.charAt(0) == ':') {
                    continue; // comment / keep-alive ping
                }
                int colon = line.indexOf(':');
                String field = colon < 0 ? line : line.substring(0, colon);
                String value = colon < 0 ? "" : line.substring(colon + 1);
                if (!value.isEmpty() && value.charAt(0) == ' ') {
                    value = value.substring(1);
                }
                switch (field) {
                    case "event" -> event = value;
                    case "data" -> {
                        if (data.length() > 0) {
                            data.append('\n');
                        }
                        data.append(value);
                    }
                    default -> {
                        // "id", "retry" and unknown fields are ignored
                    }
                }
            }
        } catch (IOException e) {
            if (!closed) {
                error = e;
            }
        } finally {
            closed = true;
            events.offer(END);
        }
    }

    private void dispatch(String event, String data) {
        if (data == null || data.isBlank()) {
            return;
        }
        String name = event == null || event.isEmpty() ? "message" : event;
        try {
            JsonNode node = mapper.readTree(data);
            if (node == null || !node.isObject()) {
                return;
            }
            if ("connected".equals(name)) {
                Long serverTime = node.hasNonNull("serverTime") ? node.get("serverTime").asLong() : null;
                String protocol = node.hasNonNull("protocol") ? node.get("protocol").asText() : null;
                events.offer(new ControlConnected(protocol, serverTime));
            } else if ("command".equals(name)) {
                ControlCommand command = mapper.treeToValue(node, ControlCommand.class);
                if (command != null && command.id() != null && !command.id().isBlank()) {
                    events.offer(command);
                }
            }
            // Unknown event names are ignored per the contract.
        } catch (IOException | IllegalArgumentException e) {
            // A malformed event payload is dropped without terminating the stream.
        }
    }

    private Object poll(Long waitMillis) {
        try {
            return waitMillis == null ? events.take() : events.poll(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FkTransportException("Interrupted while waiting for control stream events", e);
        }
    }

    private static long deadlineNanos(Duration timeout) {
        long waitMillis = timeout == null ? 0 : Math.max(0, timeout.toMillis());
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
    }

    private static long remainingMillis(long deadlineNanos) {
        long remaining = deadlineNanos - System.nanoTime();
        return remaining <= 0 ? 0 : Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining));
    }
}
