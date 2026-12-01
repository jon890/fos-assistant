package com.bifos.assistant.connector.oauth.presentation;

import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import com.bifos.assistant.connector.oauth.application.ConnectorOAuthFlows;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthCompletion;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthCompletion.Outcome;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthDtos.CompleteRequest;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthDtos.CompletionView;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthDtos.StartRequest;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthDtos.StartView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ErrorResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 단추 연결의 시작과 돌아오기다. 연결할 사용자는 로그인에서만 정한다(스펙 REQ11). */
@RestController
@RequestMapping("/api/v1/connections")
@RequiredArgsConstructor
public class ConnectorOAuthController {
    private final ConnectorOAuthFlows flows;
    private final SpecialistAgentCreator specialists;
    private final List<ConnectionLifecycleListener> lifecycle;
    private final CurrentUserProvider currentUser;


    @PostMapping("/{id}/oauth/start")
    public StartView start(@PathVariable String id, @RequestBody StartRequest request) {
        return new StartView(flows.start(currentUser.require(), id, request.redirectUri(), request.values()));
    }


    /**
     * 연결을 만들었으면 등록과 같이 전문 에이전트를 저절로 붙인다(docs/features/connectors/connector/README.md 의 「연결 뒤 전문 에이전트에 붙이기」). 응답 모양은
     * 그대로다. 돌아온 연결 화면이 연결을 다시 읽어 붙은 에이전트를 보이고, 만들지 못한 까닭은 로그에만 남는다.
     */
    @PostMapping("/oauth/complete")
    public CompletionView complete(@RequestBody CompleteRequest request) {
        CurrentUser user = currentUser.require();
        ConnectorOAuthCompletion completion = flows.complete(
            user, request.state(), request.code(), request.error(), request.setupAction());
        if (completion.outcome() == Outcome.CONNECTED && completion.connectorId() != null) {
            specialists.createIfUnbound(user, completion.connectorId());
            // 연결이 준비됐다. 그 플러그인이 선언한 정기 작업을 만들거나 다시 켠다(ADR-20261130 / plugin-routines).
            lifecycle.forEach(listener -> listener.ready(user, completion.connectorId()));
        }
        return CompletionView.from(completion);
    }


    /** 역직렬화 오류에도 코드와 칸 값이 든 예외 본문을 응답과 로그에 남기지 않는다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse(ErrorCode.VALIDATION_FAILED.name(), "invalid connector request"));
    }
}
