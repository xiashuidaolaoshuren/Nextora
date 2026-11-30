package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.workspace.CandidateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
@Import(SwappedCurrentUserTest.SecondCandidateTestConfig.class)
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class SwappedCurrentUserTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @Autowired
    CurrentUser currentUser;

    @Autowired
    CandidateRepository candidateRepository;

    @Test
    void swappedCurrentUserResolvesSecondCandidate() {
        UUID second = UUID.fromString("00000000-0000-4000-8000-000000000002");
        assertThat(currentUser.userId()).isEqualTo(second);
        assertThat(candidateRepository.findEpoch(second)).contains(42L);
    }

    @TestConfiguration
    static class SecondCandidateTestConfig {

        private static final UUID SECOND = UUID.fromString("00000000-0000-4000-8000-000000000002");

        @Bean
        SecondCandidateFixture secondCandidateFixture(JdbcClient jdbc) {
            jdbc.sql("INSERT INTO candidate (id) VALUES (:id) ON CONFLICT DO NOTHING")
                    .param("id", SECOND)
                    .update();
            jdbc.sql(
                            """
                                    INSERT INTO workspace_state (user_id, epoch) VALUES (:id, 42)
                                    ON CONFLICT (user_id) DO UPDATE SET epoch = EXCLUDED.epoch
                                    """)
                    .param("id", SECOND)
                    .update();
            return new SecondCandidateFixture();
        }

        @Bean
        @Primary
        CurrentUser secondCandidate(SecondCandidateFixture ignored) {
            return () -> SECOND;
        }

        record SecondCandidateFixture() {}
    }
}
