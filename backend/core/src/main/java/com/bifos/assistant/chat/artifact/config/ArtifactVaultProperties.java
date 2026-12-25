package com.bifos.assistant.chat.artifact.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 사용자가 보관한 결과물의 한도다.
 *
 * @param userQuotaBytes 사용자당 보관 사본 평문 바이트 수의 합 상한. 넘으면 새 보관만 거절한다
 * @param maxFileBytes 파일 하나의 상한. 넣기 도구, 자동 보관, 「보관」 단추가 같은 값을 쓴다. 결과물 쓰기 도구의 한 파일 상한(5MiB)과는 별개다
 * @param maxBundleBytes 묶음 하나(뿌리와 부르는 파일 모두)의 평문 바이트 수 상한
 * @param maxBundleFiles 묶음 하나의 파일 수 상한. 뿌리를 센다
 * @param autoRetryDelay 자동 보관을 기다리는 결과물을 다시 훑는 간격. {@code ArtifactAutoVault} 의 일정이 같은 키를 읽는다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.artifact-vault")
public record ArtifactVaultProperties(
    @Positive long userQuotaBytes,
    @Positive long maxFileBytes,
    @Positive long maxBundleBytes,
    @Positive int maxBundleFiles,
    @NotNull @DurationMin(nanos = 1) Duration autoRetryDelay) {
}
