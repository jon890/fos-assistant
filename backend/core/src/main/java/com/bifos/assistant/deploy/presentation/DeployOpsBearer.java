package com.bifos.assistant.deploy.presentation;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 운영 배포가 {@code /internal/ops/} 아래 배포 경로에 보내는 서비스 Bearer 토큰 하나를 확인한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DeployOpsBearer {

    private static final int MAX_HEADER = 4096;


    /**
     * 토큰을 시간 차이 없이 비교한다. 토큰이 설정되지 않았으면 늘 거절한다.
     *
     * @throws ApiException {@code UNAUTHENTICATED}
     */
    static void authenticate(String secret, String authorization) {
        if (secret == null || secret.isBlank() || authorization == null || authorization.length() > MAX_HEADER
            || !MessageDigest.isEqual(
                ("Bearer " + secret).getBytes(StandardCharsets.UTF_8),
                authorization.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "deploy ops authentication rejected");
        }
    }
}
