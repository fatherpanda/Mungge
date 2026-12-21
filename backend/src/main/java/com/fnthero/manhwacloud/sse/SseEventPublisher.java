package com.fnthero.manhwacloud.sse;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Manages Server-Sent Events (SSE) subscriptions per user and for administrators.
 * Events published while a Spring transaction is active are deferred until afterCommit()
 * so SQLite connections and locks are never held during network I/O.
 */
@Component
public class SseEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(SseEventPublisher.class);

    public static final long DEFAULT_TIMEOUT_MS = 300_000L; // 5 minutes
    public static final String EVENT_PING = "ping";
    public static final String DATA_PING = "ok";

    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> userEmitters = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<SseEmitter> adminEmitters = new CopyOnWriteArrayList<>();

    public SseEmitter subscribe(long userId, boolean isAdmin) {
        SseEmitter emitter = createEmitter(DEFAULT_TIMEOUT_MS);
        userEmitters.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        if (isAdmin) {
            adminEmitters.add(emitter);
        }

        Runnable cleanup = () -> removeEmitter(userId, isAdmin, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());

        // Send an initial ping to flush SSE headers immediately through reverse proxies
        try {
            emitter.send(SseEmitter.event().name(EVENT_PING).data(DATA_PING));
        } catch (IOException | IllegalStateException e) {
            cleanup.run();
        }
        return emitter;
    }

    protected SseEmitter createEmitter(long timeoutMs) {
        return new SseEmitter(timeoutMs);
    }

    public void publishToAdmins(String eventName, Object payload) {
        dispatchAfterCommitOrNow(() -> sendToEmitters(adminEmitters, eventName, payload));
    }

    public void publishToUser(long userId, String eventName, Object payload) {
        dispatchAfterCommitOrNow(() -> {
            CopyOnWriteArrayList<SseEmitter> emitters = userEmitters.get(userId);
            if (emitters != null && !emitters.isEmpty()) {
                sendToEmitters(emitters, eventName, payload);
            }
        });
    }

    public void publishToAll(String eventName, Object payload) {
        dispatchAfterCommitOrNow(() -> {
            for (Map.Entry<Long, CopyOnWriteArrayList<SseEmitter>> entry : userEmitters.entrySet()) {
                sendToEmitters(entry.getValue(), eventName, payload);
            }
        });
    }

    @Scheduled(fixedDelay = 30_000)
    public void sendHeartbeat() {
        for (Map.Entry<Long, CopyOnWriteArrayList<SseEmitter>> entry : userEmitters.entrySet()) {
            sendToEmitters(entry.getValue(), EVENT_PING, DATA_PING);
        }
    }

    public int getUserEmitterCount(long userId) {
        List<SseEmitter> list = userEmitters.get(userId);
        return list == null ? 0 : list.size();
    }

    public int getAdminEmitterCount() {
        return adminEmitters.size();
    }

    public int getTotalEmitterCount() {
        return userEmitters.values().stream().mapToInt(List::size).sum();
    }

    void removeEmitter(long userId, boolean isAdmin, SseEmitter emitter) {
        userEmitters.computeIfPresent(userId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
        if (isAdmin) {
            adminEmitters.remove(emitter);
        }
    }

    private void removeEmitterFromAll(SseEmitter emitter) {
        adminEmitters.remove(emitter);
        for (Long userId : userEmitters.keySet()) {
            userEmitters.computeIfPresent(userId, (id, list) -> {
                list.remove(emitter);
                return list.isEmpty() ? null : list;
            });
        }
    }

    private void sendToEmitters(CopyOnWriteArrayList<SseEmitter> emitters, String eventName, Object payload) {
        if (emitters.isEmpty()) {
            return;
        }
        Object safePayload = payload != null ? payload : "";
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(safePayload));
            } catch (IOException | IllegalStateException e) {
                log.debug("Removing inactive SSE emitter after send failure for event '{}': {}",
                        eventName, e.getMessage());
                removeEmitterFromAll(emitter);
            }
        }
    }

    private static void dispatchAfterCommitOrNow(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }
}
