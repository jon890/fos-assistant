package com.bifos.assistant.deploy.presentation;

import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.config.DeployIntakeProperties;
import com.bifos.assistant.deploy.presentation.DeployIntakeDtos.PauseRequest;
import com.bifos.assistant.deploy.presentation.DeployIntakeDtos.StatusResponse;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 운영 배포가 부르는 받지 않기 켜기, 조회, 풀기다(무중단 배포 설계 「운영 저장소에 넘길 계약」). 사용자 JWT 가 아니라 서비스 Bearer 토큰 하나로
 * 인증한다. 경로는 보안 설정에서 열려 있고 이 controller 가 직접 인증한다.
 */
@RestController
@RequestMapping(value = "/internal/ops/deploy-intake", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class DeployIntakeOpsController {
    private final DeployIntake intake;
    private final DeployIntakeProperties properties;


    @PostMapping("/pause")
    public StatusResponse pause(HttpServletRequest request, @RequestBody(required = false) PauseRequest body) {
        authenticate(request.getHeader("Authorization"));
        return StatusResponse.from(intake.pause(body != null && Boolean.TRUE.equals(body.force())));
    }


    @GetMapping("/{pauseId}")
    public StatusResponse status(HttpServletRequest request, @PathVariable Long pauseId) {
        authenticate(request.getHeader("Authorization"));
        return StatusResponse.from(intake.status(pauseId));
    }


    @PostMapping("/{pauseId}/release")
    public StatusResponse release(HttpServletRequest request, @PathVariable Long pauseId) {
        authenticate(request.getHeader("Authorization"));
        return StatusResponse.from(intake.release(pauseId));
    }


    /** 서비스 Bearer 토큰 하나를 시간 차이 없이 비교한다. 토큰이 설정되지 않았으면 늘 거절한다. */
    private void authenticate(String authorization) {
        String secret = properties.token();
        if (secret == null || secret.isBlank() || authorization == null || authorization.length() > 4096
            || !MessageDigest.isEqual(
                ("Bearer " + secret).getBytes(StandardCharsets.UTF_8),
                authorization.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "deploy ops authentication rejected");
        }
    }
}
