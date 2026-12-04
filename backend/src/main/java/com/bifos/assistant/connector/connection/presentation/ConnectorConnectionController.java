package com.bifos.assistant.connector.connection.presentation;

import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorIcons;
import com.bifos.assistant.connector.connection.application.dto.ConnectorIconView;
import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.port.ScheduledTaskStates;
import com.bifos.assistant.connector.connection.presentation.ConnectionDtos.ConnectionView;
import com.bifos.assistant.connector.connection.presentation.ConnectionDtos.ConnectorView;
import com.bifos.assistant.connector.connection.presentation.ConnectionDtos.OptionView;
import com.bifos.assistant.connector.connection.presentation.ConnectionDtos.ValuesRequest;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ErrorResponse;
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
    private final SpecialistAgentCreator specialists;
    private final List<ConnectionLifecycleListener> lifecycle;
    private final ScheduledTaskStates scheduledTasks;
    private final CurrentUserProvider currentUser;


    @GetMapping("/connectors")
    public List<ConnectorView> catalog() {
        return connections.catalog(currentUser.require()).stream()
            .map(ConnectorView::from)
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
        return withTasks(user, id, ConnectionView.from(connections.read(user, id)));
    }


    @PostMapping("/connections/{id}/options/{fieldKey}")
    public List<OptionView> options(
        @PathVariable String id, @PathVariable String fieldKey, @RequestBody ValuesRequest request) {
        CurrentUser user = currentUser.require();
        return connections.options(user, id, fieldKey, request.values()).stream()
            .map(OptionView::from)
            .toList();
    }


    @PostMapping("/connections/{id}")
    public ConnectionView register(@PathVariable String id, @RequestBody ValuesRequest request) {
        CurrentUser user = currentUser.require();
        return withAutoSpecialist(user, id, connections.register(user, id, request.values()));
    }


    @PostMapping("/connections/{id}/check")
    public ConnectionView check(@PathVariable String id) {
        CurrentUser user = currentUser.require();
        return withAutoSpecialist(user, id, connections.check(user, id));
    }


    @DeleteMapping("/connections/{id}")
    public ConnectionView disconnect(@PathVariable String id) {
        CurrentUser user = currentUser.require();
        ConnectionSnapshot disconnected = connections.disconnect(user, id);
        if (disconnected.status() == ConnectionStatus.DISCONNECTED) {
            // 해제가 커밋된 뒤다. 연결이 만든 예약 작업을 멈춘다(ADR-20261130 / plugin-routines).
            lifecycle.forEach(listener -> listener.disconnected(user, id));
        }
        return withTasks(user, id, ConnectionView.from(disconnected));
    }


    /**
     * 연결이 준비됐고 붙은 에이전트가 없으면 전문 에이전트를 만들어 붙인다(docs/features/connectors/connector/README.md 의 「연결 뒤 전문 에이전트에 붙이기」).
     * 붙였으면 바인딩이 생겼으므로 연결을 다시 읽어 응답에 넣는다. 이미 붙어 있어 건너뛴 때도 다시 읽는다. 같은 연결로 겹친 다른 요청이
     * 잠금 안에서 먼저 붙였으면 {@code connected} 는 붙기 전 모습이라, 그대로 주면 화면이 전문 에이전트를 다시 만들라고 권한다.
     */
    private ConnectionView withAutoSpecialist(CurrentUser user, String id, ConnectionSnapshot connected) {
        AutoSpecialistResult auto = specialists.createIfUnbound(user, id);
        boolean bindingsMayHaveChanged = auto.status() == AutoSpecialistResult.Status.ATTACHED
            || AutoSpecialistResult.ALREADY_BOUND.equals(auto.reason());
        ConnectionSnapshot snapshot = bindingsMayHaveChanged ? connections.read(user, id) : connected;
        if (snapshot.status() == ConnectionStatus.READY) {
            // 전문 에이전트를 붙인 다음에 알린다. 그 플러그인이 선언한 정기 작업을 만들거나 다시 켠다(ADR-20261130 / plugin-routines).
            lifecycle.forEach(listener -> listener.ready(user, id));
        }
        return withTasks(user, id, ConnectionView.from(snapshot, auto));
    }


    /** 그 플러그인이 선언한 정기 작업의 상태를 읽을 때 계산해 더한다. 단추 연결로 돌아온 화면이 연결을 다시 읽어도 같은 안내를 본다. */
    private ConnectionView withTasks(CurrentUser user, String id, ConnectionView view) {
        return view.withScheduledTasks(scheduledTasks.of(user, id));
    }


    /** 역직렬화 오류에도 비밀값이 포함된 예외 본문을 응답과 로그에 남기지 않는다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse(ErrorCode.VALIDATION_FAILED.name(), "invalid connector request"));
    }
}
