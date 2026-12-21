package com.fnthero.manhwacloud.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SseEventPublisherTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SseEventPublisher sseEventPublisher;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Test
    void subscribeAndRemoveCleansUpUserAndAdminChannels() {
        RecordingPublisher publisher = new RecordingPublisher();
        SseEmitter adminEmitter = publisher.subscribe(1L, true);
        SseEmitter userEmitter = publisher.subscribe(2L, false);

        assertThat(publisher.getTotalEmitterCount()).isEqualTo(2);
        assertThat(publisher.getAdminEmitterCount()).isEqualTo(1);
        assertThat(publisher.getUserEmitterCount(1L)).isEqualTo(1);
        assertThat(publisher.getUserEmitterCount(2L)).isEqualTo(1);

        // Simulate completion callback cleanup
        publisher.removeEmitter(1L, true, adminEmitter);
        assertThat(publisher.getAdminEmitterCount()).isZero();
        assertThat(publisher.getUserEmitterCount(1L)).isZero();
        assertThat(publisher.getTotalEmitterCount()).isEqualTo(1);

        publisher.removeEmitter(2L, false, userEmitter);
        assertThat(publisher.getTotalEmitterCount()).isZero();
    }

    @Test
    void separatesAdminAndRegularUserChannelsAndAvoidsDuplicatePublishToAll() {
        RecordingPublisher publisher = new RecordingPublisher();
        RecordingSseEmitter admin = (RecordingSseEmitter) publisher.subscribe(10L, true);
        RecordingSseEmitter userA = (RecordingSseEmitter) publisher.subscribe(20L, false);
        RecordingSseEmitter userB = (RecordingSseEmitter) publisher.subscribe(30L, false);

        // Clear initial ping events
        admin.clearEvents();
        userA.clearEvents();
        userB.clearEvents();

        publisher.publishToAdmins("ingest.scan.completed", Map.of("libraryId", 1L));
        assertThat(admin.events).hasSize(1);
        assertThat(admin.events.get(0)).contains("ingest.scan.completed");
        assertThat(userA.events).isEmpty();
        assertThat(userB.events).isEmpty();

        publisher.publishToUser(20L, "notice", "hello");
        assertThat(admin.events).hasSize(1);
        assertThat(userA.events).hasSize(1);
        assertThat(userA.events.get(0)).contains("notice");
        assertThat(userB.events).isEmpty();

        publisher.publishToAll("chapter.download.progress", Map.of("percent", 50));
        assertThat(admin.events).hasSize(2);
        assertThat(userA.events).hasSize(2);
        assertThat(userB.events).hasSize(1);
    }

    @Test
    void defersPublishUntilAfterCommitWhenTransactionSynchronizationIsActive() {
        RecordingPublisher publisher = new RecordingPublisher();
        RecordingSseEmitter admin = (RecordingSseEmitter) publisher.subscribe(1L, true);
        admin.clearEvents();

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publishToAdmins("backup.completed", Map.of("status", "SUCCESS"));
            assertThat(admin.events).isEmpty();

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            assertThat(admin.events).hasSize(1);
            assertThat(admin.events.get(0)).contains("backup.completed");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void doesNotPublishWhenTransactionRollsBack() {
        RecordingPublisher publisher = new RecordingPublisher();
        RecordingSseEmitter admin = (RecordingSseEmitter) publisher.subscribe(1L, true);
        admin.clearEvents();

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publishToAdmins("backup.completed", Map.of("status", "SUCCESS"));
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            assertThat(admin.events).isEmpty();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void heartbeatSendsPingAndRemovesBrokenEmitters() {
        RecordingPublisher publisher = new RecordingPublisher();
        RecordingSseEmitter healthy = (RecordingSseEmitter) publisher.subscribe(1L, true);
        RecordingSseEmitter broken = (RecordingSseEmitter) publisher.subscribe(2L, false);
        healthy.clearEvents();
        broken.clearEvents();

        broken.failNextSend.set(true);
        publisher.sendHeartbeat();

        assertThat(healthy.events).hasSize(1);
        assertThat(healthy.events.get(0)).contains("ping").contains("ok");
        assertThat(publisher.getUserEmitterCount(2L)).isZero();
        assertThat(publisher.getTotalEmitterCount()).isEqualTo(1);
    }

    @Test
    void streamEndpointRequiresAuthenticationAndSetsSseHeaders() throws Exception {
        // Unauthenticated -> 401
        mockMvc.perform(get("/api/events/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized());

        UserEntity admin = createUser("sse_admin", "ADMIN");
        UserEntity user = createUser("sse_user", "USER");
        Cookie adminCookie = new Cookie(JwtTokenService.AUTH_COOKIE_NAME, jwtTokenService.createToken(admin));
        Cookie userCookie = new Cookie(JwtTokenService.AUTH_COOKIE_NAME, jwtTokenService.createToken(user));

        int initialAdmins = sseEventPublisher.getAdminEmitterCount();
        int initialUser = sseEventPublisher.getUserEmitterCount(user.getId());

        MvcResult adminResult = mockMvc.perform(get("/api/events/stream")
                        .cookie(adminCookie)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andReturn();

        assertThat(sseEventPublisher.getAdminEmitterCount()).isEqualTo(initialAdmins + 1);
        assertThat(sseEventPublisher.getUserEmitterCount(admin.getId())).isGreaterThanOrEqualTo(1);

        MvcResult userResult = mockMvc.perform(get("/api/events/stream")
                        .cookie(userCookie)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andReturn();

        // Regular user must NOT be added to admin channel
        assertThat(sseEventPublisher.getAdminEmitterCount()).isEqualTo(initialAdmins + 1);
        assertThat(sseEventPublisher.getUserEmitterCount(user.getId())).isEqualTo(initialUser + 1);

        // Complete async requests so emitters clean up cleanly
        adminResult.getRequest().getAsyncContext().complete();
        userResult.getRequest().getAsyncContext().complete();
    }

    private UserEntity createUser(String username, String role) {
        return userRepository.findByUsername(username).orElseGet(() -> {
            UserEntity entity = new UserEntity();
            entity.setUsername(username);
            entity.setPasswordHash(passwordEncoder.encode("secret1234"));
            entity.setRole(role);
            entity.setMaxAgeRating("ADULT");
            entity.setTokenVersion(1);
            return userRepository.save(entity);
        });
    }

    private static final class RecordingPublisher extends SseEventPublisher {
        @Override
        protected SseEmitter createEmitter(long timeoutMs) {
            return new RecordingSseEmitter(timeoutMs);
        }
    }

    private static final class RecordingSseEmitter extends SseEmitter {
        final List<String> events = new ArrayList<>();
        final AtomicBoolean failNextSend = new AtomicBoolean(false);

        RecordingSseEmitter(long timeout) {
            super(timeout);
        }

        @Override
        public synchronized void send(SseEventBuilder builder) throws IOException {
            if (failNextSend.getAndSet(false)) {
                throw new IOException("broken pipe");
            }
            Set<ResponseBodyEmitter.DataWithMediaType> parts = builder.build();
            StringBuilder sb = new StringBuilder();
            for (ResponseBodyEmitter.DataWithMediaType part : parts) {
                sb.append(part.getData());
            }
            events.add(sb.toString());
        }

        void clearEvents() {
            events.clear();
        }
    }
}
