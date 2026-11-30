package com.nextora.workspace.common;

import com.nextora.workspace.workspace.CandidateRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

@Configuration
public class LocalUserConfiguration {

    @Bean
    @ConditionalOnMissingBean(CurrentUser.class)
    CurrentUser localCurrentUser(
            @Value("${nextora.local-user-id}") UUID localUserId,
            CandidateRepository candidates) {
        if (!candidates.exists(localUserId)) {
            throw new IllegalStateException("Configured local user is not present in the database");
        }
        return () -> localUserId;
    }
}
