package com.bifos.assistant.deploy.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 배포 중 받지 않기의 설정이다(docs/features/platform/zero-downtime-deploy/design.md).
 *
 * @param token 운영 배포가 {@code /internal/ops/deploy-intake/**} 에 보내는 서비스 Bearer 토큰. 비어 있으면 늘 거절한다. 값과 자리는 운영 저장소가 갖는다
 * @param abortAfter 켠 뒤 끊길 일이 없어지기를 기다리는 상한. 넘으면 접는다
 * @param autoReleaseAfter 끊길 일이 없다고 답한 뒤 배포가 풀기를 기다리는 상한. 넘으면 서버가 풀고 관리자에게 알린다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.deploy-intake")
public record DeployIntakeProperties(String token, @NotNull Duration abortAfter, @NotNull Duration autoReleaseAfter) {

    /** 토큰 원문이 설정 출력과 로그에 남지 않게 가린다. */
    @Override
    public String toString() {
        return "DeployIntakeProperties[token=" + (token == null || token.isBlank() ? "<empty>" : "<set>")
            + ", abortAfter=" + abortAfter + ", autoReleaseAfter=" + autoReleaseAfter + "]";
    }
}
