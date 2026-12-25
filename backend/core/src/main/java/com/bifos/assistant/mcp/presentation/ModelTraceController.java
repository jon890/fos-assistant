package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.dto.ModelTraceBatch;
import com.bifos.assistant.mcp.presentation.McpDtos.RunTraceResponse;
import com.bifos.assistant.orchestration.trace.application.RunTraceIntake;
import com.bifos.assistant.orchestration.trace.application.dto.ModelTraceRecord;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * profile 플러그인이 {@code post_api_request}, {@code on_session_end} hook 에서 보낸 모델 왕복을 받는 경로다
 * (docs/features/admin/response-time-trends/design.md 「PR2에서 모델 왕복을 보낸다」).
 *
 * <p>계약은 {@code hermes/plugins/fos-ctx/README.md} 의 「모델 왕복을 보낸다」 가 갖는다. 인증은 {@code /mcp} 와 같은 profile 토큰이다.
 * 도구 기록({@link RunTraceController})과 경로를 나눠, 이 경로가 없는 서버의 거절이 도구 기록에 번지지 않게 한다. 기록은 관측용이라 모양이
 * 틀리거나 붙일 실행이 없는 기록은 버리고 202 로 답한다. plugin 은 답을 기다리지 않고 다시 보내지도 않는다.
 */
@RestController
@Slf4j
@RequiredArgsConstructor
public class ModelTraceController {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RunTraceIntake intake;


    @PostMapping("/internal/hermes/model-trace")
    public ResponseEntity<RunTraceResponse> receive(
        @AuthenticationPrincipal Object principal, @RequestBody(required = false) String body) {
        if (!(principal instanceof McpPrincipal mcp)) {
            log.warn("모델 왕복 묶음을 거절했다 reason=MCP 토큰으로 인증한 요청이 아니다");
            throw new ApiException(ErrorCode.SESSION_BINDING_REJECTED, "session binding is rejected");
        }
        List<ModelTraceRecord> records = ModelTraceBatch.verified(read(body), mcp.tokenHash());
        int accepted = records.isEmpty() ? 0 : intake.receiveModelTrace(mcp.profileName(), records);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new RunTraceResponse(accepted));
    }


    private static JsonNode read(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(body);
        } catch (JacksonException ex) {
            log.warn("모델 왕복 묶음을 거절했다 reason=본문이 JSON 이 아니다");
            return null;
        }
    }
}
