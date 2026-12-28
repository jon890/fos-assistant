package com.bifos.assistant.connector.connection.presentation;

import com.bifos.assistant.connector.connection.application.ConnectionAttachments;
import com.bifos.assistant.connector.connection.application.ConnectionSecretCopies;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorIcons;
import com.bifos.assistant.shared.contract.connectors.ConnectorIconView;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.RemainingBrowserLogin;
import com.bifos.assistant.connector.connection.application.port.RemainingBrowserLogins;
import com.bifos.assistant.connector.connection.application.port.ScheduledTaskStates;
import com.bifos.assistant.shared.contract.connectors.ConnectionView;
import com.bifos.assistant.shared.contract.connectors.ConnectorView;
import com.bifos.assistant.shared.contract.connectors.OptionView;
import com.bifos.assistant.connector.connection.presentation.ConnectionDtos.ValuesRequest;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.contract.common.ErrorResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 연결할 사용자는 로그인에서만 정한다. 요청 본문은 칸 값만 준다. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ConnectorConnectionController {
    private final ConnectorConnectionService connections;
    private final ConnectorIcons icons;
    private final ConnectionAttachments attachments;
    private final ConnectionSecretCopies secretCopies;
    private final List<ConnectionLifecycleListener> lifecycle;
    private final ScheduledTaskStates scheduledTasks;
    private final RemainingBrowserLogins browserLogins;
    private final CurrentUserProvider currentUser;


    @GetMapping("/connectors")
    public List<ConnectorView> catalog() {
        return connections.catalog(currentUser.require()).stream()
            .map(ConnectionDtos::connectorView)
            .toList();
    }


    /** 결과 메시지의 출처 아이콘을 그릴 플러그인 이름과 아이콘이다. 카탈로그 캐시만 읽는다. */
    @GetMapping("/connectors/icons")
    public List<ConnectorIconView> icons() {
        currentUser.require();
        return icons.all();
    }


    @GetMapping("/connections/{id}")
    public ConnectionView read(@PathVariable String id) {
        CurrentUser user = currentUser.require();
        ConnectionSnapshot snapshot = connections.read(user, id);
        ConnectionAttachment stopped = snapshot.status() == ConnectionStatus.READY ? attachments.stopped(user, id).orElse(null) : null;
        return ConnectionDtos.connectionView(snapshot, stopped, scheduledTasks.of(user, id), secretCopies.copied(user, id));
    }


    @PostMapping("/connections/{id}/options/{fieldKey}")
    public List<OptionView> options(
        @PathVariable String id, @PathVariable String fieldKey, @RequestBody ValuesRequest request) {
        CurrentUser user = currentUser.require();
        return connections.options(user, id, fieldKey, request.values()).stream()
            .map(ConnectionDtos::optionView)
            .toList();
    }


    @PostMapping("/connections/{id}")
    public ConnectionView register(@PathVariable String id, @RequestBody ValuesRequest request) {
        CurrentUser user = currentUser.require();
        return withAttachment(user, id, connections.register(user, id, request.values()));
    }


    @PostMapping("/connections/{id}/check")
    public ConnectionView check(@PathVariable String id) {
        CurrentUser user = currentUser.require();
        // 확인이 실패해 예외로 끝나도 다시 붙이기는 처음부터 세야 하므로 확인보다 먼저 지운다.
        attachments.forgetFailures(user, id);
        ConnectionSnapshot checked;
        try {
            checked = connections.check(user, id);
        } catch (ApiException failure) {
            attachments.reconcileCompanions(user);
            throw failure;
        }
        return withAttachment(user, id, checked);
    }


    @DeleteMapping("/connections/{id}")
    public ConnectionView disconnect(@PathVariable String id) {
        CurrentUser user = currentUser.require();
        ConnectionSnapshot disconnected;
        try {
            disconnected = connections.disconnect(user, id);
        } finally {
            attachments.reconcileCompanions(user);
        }
        RemainingBrowserLogin remaining = null;
        if (disconnected.status() == ConnectionStatus.DISCONNECTED) {
            // 해제가 커밋된 뒤다. 연결이 만든 예약 작업을 멈춘다(ADR-20261130 / plugin-routines).
            lifecycle.forEach(listener -> listener.disconnected(user, id));
            remaining = browserLogins.of(user, id);
        }
        return ConnectionDtos.disconnectedView(disconnected, remaining, scheduledTasks.of(user, id), secretCopies.copied(user, id));
    }


    /**
     * 연결이 준비됐으면 그 서비스를 쓸 에이전트에 붙인다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
     * 붙였거나 설치 호출이 실패했으면 바인딩이 생겼을 수 있으므로 연결을 다시 읽어 응답에 넣는다. 화면은 실패한 줄을 서버가 다시 할 예정인지
     * 이 바인딩으로 안다. 이미 붙어 있어 건너뛴 때도 다시 읽는다. 같은 연결로 겹친 다른 요청이
     * 잠금 안에서 먼저 붙였으면 {@code connected} 는 붙기 전 모습이라, 그대로 주면 화면이 아직 쓸 수 없다고 보인다.
     */
    private ConnectionView withAttachment(CurrentUser user, String id, ConnectionSnapshot connected) {
        ConnectionAttachment attachment = attachments.attachReady(user, id);
        boolean bindingsMayHaveChanged = attachment.status() != ConnectionAttachment.Status.SKIPPED
            || ConnectionAttachment.ALREADY_BOUND.equals(attachment.reason());
        ConnectionSnapshot snapshot = bindingsMayHaveChanged ? connections.read(user, id) : connected;
        if (snapshot.status() == ConnectionStatus.READY) {
            // 붙인 다음에 알린다. 그 플러그인이 선언한 정기 작업을 만들거나 다시 켠다(ADR-20261130 / plugin-routines).
            lifecycle.forEach(listener -> listener.ready(user, id));
        }
        return ConnectionDtos.connectionView(snapshot, attachment, scheduledTasks.of(user, id), secretCopies.copied(user, id));
    }


    /** 역직렬화 오류에도 비밀값이 포함된 예외 본문을 응답과 로그에 남기지 않는다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return ResponseEntity.badRequest()
            .body(ErrorCode.VALIDATION_FAILED.response("invalid connector request"));
    }
}
