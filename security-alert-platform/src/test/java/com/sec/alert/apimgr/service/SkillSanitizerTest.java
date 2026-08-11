package com.sec.alert.apimgr.service;

import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SkillSanitizerTest {
    @Test
    void isRegisteredAsASpringComponentForSkillGeneration() {
        assertThat(SkillSanitizer.class.isAnnotationPresent(Component.class)).isTrue();
    }

    @Test
    void replacesSensitiveFieldsAndCollectsStableEnvironmentVariables() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("Authorization", "Bearer debug-token");
        payload.put("Set-Cookie", "session=cookie-secret");
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("password", "two words");
        profile.put("token", "nested-token");
        payload.put("profile", profile);
        payload.put("url", "https://api.example.test/items?api_key=query-secret&state=ready");
        payload.put("name", "ordinary value");

        SkillSanitizer.SanitizedPayload result = new SkillSanitizer().sanitize(payload);

        assertThat(result.value()).isInstanceOfSatisfying(Map.class, sanitized -> {
            assertThat(sanitized).containsEntry("Authorization", "${AUTHORIZATION}")
                    .containsEntry("Set-Cookie", "${SET_COOKIE}")
                    .containsEntry("url", "https://api.example.test/items?api_key=${API_KEY}&state=ready")
                    .containsEntry("name", "ordinary value");
            assertThat((Map<?, ?>) sanitized.get("profile"))
                    .containsEntry("password", "${PASSWORD}")
                    .containsEntry("token", "${TOKEN}");
        });
        Map<String, String> expectedVariables = new LinkedHashMap<>();
        expectedVariables.put("AUTHORIZATION", "Authorization");
        expectedVariables.put("SET_COOKIE", "Set-Cookie");
        expectedVariables.put("PASSWORD", "password");
        expectedVariables.put("TOKEN", "token");
        expectedVariables.put("API_KEY", "api_key");
        assertThat(result.environmentVariables()).containsExactlyEntriesOf(expectedVariables);
    }

    @Test
    void sanitizesSensitiveValuesInsideListsWithoutChangingOrdinaryValues() {
        SkillSanitizer.SanitizedPayload result = new SkillSanitizer().sanitize(List.of(
                Map.of("accessToken", "list-token", "id", 42),
                "secret=inline-secret",
                "safe value"
        ));

        assertThat(result.value()).isEqualTo(List.of(
                Map.of("accessToken", "${ACCESS_TOKEN}", "id", 42),
                "secret=${SECRET}",
                "safe value"
        ));
        assertThat(result.environmentVariables()).containsExactly(
                Map.entry("ACCESS_TOKEN", "accessToken"),
                Map.entry("SECRET", "secret")
        );
    }
}
