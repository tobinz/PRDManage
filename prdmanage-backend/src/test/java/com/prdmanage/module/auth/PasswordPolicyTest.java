package com.prdmanage.module.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prdmanage.common.ApiException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    @Test
    void initialPasswordCanBeHashedAndMatched() {
        String hash = policy.hash(PasswordPolicy.DEFAULT_INITIAL_PASSWORD, "initialPassword");
        assertThat(policy.matches("123456", hash)).isTrue();
    }

    @Test
    void countsTheMaximumInUtf8Bytes() {
        String password = "研".repeat(24);
        String hash = policy.hash(password, "newPassword");
        assertThat(policy.matches(password, hash)).isTrue();
        assertRejected(password + "a", "newPassword");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"12345", "      "})
    void rejectsShortOrBlankPasswords(String password) {
        assertRejected(password, "initialPassword");
    }

    private void assertRejected(String password, String field) {
        assertThatThrownBy(() -> policy.hash(password, field)).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(error.errorCode()).isEqualTo("VALIDATION_FAILED");
            assertThat(error.details().get("fieldErrors")).isEqualTo(Map.of(field,
                    "密码至少需要 6 个字符，且不能超过 72 个 UTF-8 字节"));
        });
    }
}
