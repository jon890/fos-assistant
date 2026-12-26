package com.bifos.assistant.quality.store.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 평가 DB 의 접속 값이다(docs/features/admin/admin-eval-service/design.md 의 「평가 DB」). 비서 DB 와 이름과 계정이 다르다.
 *
 * @param url 접속 주소. 비면 평가 DB 없이 뜨고 평가 주소만 503 이다
 * @param username 계정. {@code DROP} 권한이 없다
 * @param password 비밀번호. 로그에 적지 않는다
 * @param retryInterval 접속하지 못했을 때 다시 붙어 보는 간격
 * @param connectTimeout 연결 하나를 기다리는 상한. 넘으면 평가 DB 에 닿지 못한 것으로 본다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.eval-db")
public record EvalDbProperties(
    @NotNull String url,
    @NotNull String username,
    @NotNull String password,
    @NotNull Duration retryInterval,
    @NotNull Duration connectTimeout) {

    public boolean configured() {
        return !url.isBlank();
    }


    /** 접속 값을 로그와 오류에 남기지 않는다. */
    @Override
    public String toString() {
        return "EvalDbProperties[configured=" + configured() + "]";
    }
}
