package com.bifos.assistant.connector.handoff.presentation;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.connector.handoff.application.ElsewhereWaits;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffConnections;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.application.HandoffViewSites;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionCardView;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionStartView;
import com.bifos.assistant.connector.handoff.application.dto.ConnectorHandoffRequest;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseRequest;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.handoff.application.dto.HandoffRecordView;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import com.bifos.assistant.connector.handoff.application.dto.LoginActionRequest;
import com.bifos.assistant.connector.handoff.application.dto.LoginMethodRequest;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopResult;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopView;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 화면 넘기기의 경로다. profile 의 hook 이 알리는 내부 경로와, 화면이 대화의 카드를 읽고 카드의 단추로 닫는 경로다.
 *
 * <p>닫기의 답은 {@code docs/features/chat/mobile-default-chat/design.md} 의 「단추 닫기 API」 가 갖는다.
 *
 * <p>계약은 {@code browser-image/docs/adr/ADR-20261111-connector-handoff.md} 의 「정한 것」 이 갖는다. 내부 경로의 인증은
 * {@code /internal/hermes/connector-policy} 와 같은 profile 토큰이다.
 */
@RestController
@RequiredArgsConstructor
public class ConnectorHandoffController {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 로그인 카드 본문의 바이트 상한이다. 웹 서버 라우트의 상한과 같다. */
    static final int MAX_LOGIN_BODY = 4096;
    /** 승인 카드 단추 본문의 바이트 상한이다. 웹 서버 라우트의 상한과 같다. */
    static final int MAX_ACTION_BODY = 1024;

    private final ConnectorHandoffs handoffs;
    private final HandoffViewSites viewSites;
    private final HandoffButtons buttons;
    private final HandoffLogins logins;
    private final HandoffConnections connections;
    private final HandoffRelogins relogins;
    private final DelegatedTaskCards tasks;
    private final DelegatedTaskStop stops;
    private final SubtaskScheduler subtasks;
    private final ElsewhereWaits elsewhere;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;
    private final Clock clock;
    private final HandoffLoginDisplays loginDisplays;
    private final HandoffLoginTurns loginTurns;


    @PostMapping("/internal/hermes/connector-handoff")
    public HandoffRecordView record(
        @AuthenticationPrincipal Object principal, @RequestBody(required = false) String body) {
        if (!(principal instanceof McpPrincipal mcp)) {
            throw ConnectorHandoffRequest.reject("MCP 토큰으로 인증한 요청이 아니다");
        }
        Instant received = clock.instant();
        JsonNode node = read(body);
        // relogin 칸은 서명하지 않는다. 바꿔 보내도 기다리는 시간만 달라진다(in-chat-login 설계 「PR3 같은 실행 안에서 이어 가기」)
        boolean wait = node.path("relogin").asBoolean(false);
        Optional<ConnectorAction> login = handoffs.record(mcp.profileName(), ConnectorHandoffRequest.verify(node, mcp.tokenHash()));
        if (login.isEmpty()) {
            return HandoffRecordView.nothing();
        }
        // 저장한 로그인을 해 보다 막혀도 어느 사이트인지 남도록 먼저 적는다
        loginTurns.noteSite(login.get(), login.get().handoff().tab());
        if (relogins.run(login.get(), wait, received)) {
            return HandoffRecordView.reloggedIn();
        }
        // 대화에 로그인 카드가 떴으면 fos-ctx 가 결과를 그 카드를 가리키는 글로 바꾼다. 옛 fos-ctx 는 모르는 칸을 무시한다(rule-66)
        return relogins.cardShown(login.get()) ? HandoffRecordView.cardShown() : HandoffRecordView.nothing();
    }


    /** 주소의 번호는 대화의 공개 식별자다. 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/handoffs")
    public List<HandoffView> open(@PathVariable UUID conversationId, @RequestParam(defaultValue = "false") boolean includeClosedLogins,
        @RequestParam(defaultValue = "false") boolean includeLoginResults) {
        var result = open(conversationId);
        if (!includeClosedLogins && !includeLoginResults) {
            return result;
        }
        var user = currentUser.require();
        var closed = handoffs.closedLogins(user, conversations.requireOwnId(user, conversationId), includeLoginResults);
        return Stream.concat(result.stream(), closed.stream()).toList();
    }


    public List<HandoffView> open(UUID conversationId) {
        CurrentUser user = currentUser.require();
        // 다시 로그인 결과를 기다리는 동안은 카드를 띄우지 않는다(스펙 REQ4 의 카드 없이)
        List<HandoffView> open = handoffs.open(user, conversations.requireOwnId(user, conversationId)).stream()
            .filter(view -> !relogins.hidden(view.handoffId()))
            .toList();
        // 탭 주소가 필요한 사이트 이름은 읽기 트랜잭션이 끝난 뒤 채운다(handoff-screen 설계 「서버의 비서 글(3번)」 4)
        return viewSites.fill(user.id(), open);
    }


    /** 대화의 맡긴 일 카드다. 기본 대화면 다른 대화의 기다리는 것을 붙인다. 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/tasks")
    public TaskCardsView tasks(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        Conversation conversation = conversations.requireOwn(user, conversationId);
        return tasks.cards(user, conversation.id()).withElsewhere(elsewhere.of(user, conversation));
    }


    /**
     * 맡긴 일 카드 하나를 그만둔다. 주소의 둘째 번호는 카드의 기준 실행 번호다. 주인의 대화가 아니거나 그 대화의 카드가 아니면 없는 대화와 같은 응답이다. 답은
     * {@code docs/features/chat/single-chat-ui/design.md} 의 「그만두기(PR4)」 가 갖는다.
     */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/tasks/{taskId}/stop")
    public TaskStopView stop(@PathVariable UUID conversationId, @PathVariable Long taskId) {
        CurrentUser user = currentUser.require();
        return stops.stop(user, conversations.requireOwnId(user, conversationId), taskId);
    }


    /**
     * 일의 하위 작업 줄 하나와 그 뒤에 이어지는 줄을 그만둔다. 주인의 대화가 아니거나 그 대화의 일과 줄이 아니면 없는 대화와 같은 응답이다. 답은
     * {@code docs/features/agent/multi-task-card/design.md} 의 「그만두기」 가 갖는다. 답의 카드는 그만둔 뒤의 그 일 카드이고, 아직 카드가 아니면 비어 있다.
     */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/works/{workId}/subtasks/{subtaskId}/stop")
    public TaskStopView stopSubtask(@PathVariable UUID conversationId, @PathVariable Long workId, @PathVariable Long subtaskId) {
        CurrentUser user = currentUser.require();
        Long id = conversations.requireOwnId(user, conversationId);
        SubtaskStopResult result = subtasks.stopSubtask(user.id(), id, workId, subtaskId);
        return new TaskStopView(TaskStopResult.valueOf(result.name()), tasks.work(user, id, workId).orElse(null));
    }


    /** 일 전체를 그만둔다. 결과 답 없이 일이 그만둠으로 접힌다. 응답 규칙은 줄 그만두기와 같다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/works/{workId}/stop")
    public TaskStopView stopWork(@PathVariable UUID conversationId, @PathVariable Long workId) {
        CurrentUser user = currentUser.require();
        Long id = conversations.requireOwnId(user, conversationId);
        SubtaskStopResult result = subtasks.stopWork(user.id(), id, workId);
        return new TaskStopView(TaskStopResult.valueOf(result.name()), tasks.work(user, id, workId).orElse(null));
    }


    /** 카드 하나를 닫는다. 주소의 번호는 대화와 넘기기의 공개 식별자다. 주인의 대화가 아니거나 그 대화의 넘기기가 아니면 없는 대화와 같은 응답이다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/close")
    public HandoffCloseView close(
        @PathVariable UUID conversationId, @PathVariable UUID handoffId, @RequestBody(required = false) HandoffCloseRequest request) {
        if (request == null || request.outcome() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "outcome is required");
        }
        CurrentUser user = currentUser.require();
        return buttons.view(user, conversations.requireOwnId(user, conversationId), handoffId, request.outcome());
    }


    /**
     * 연결 카드가 그릴 플러그인 선언과 연결 상태다. 연결 값은 없다. 주인의 대화가 아니거나 열린 연결 넘기기가 아니면 없는 대화와 같은 응답이다. 저장은 지금
     * 연결 등록 API 와 단추 연결이 한다(in-chat-login 설계 「PR5 연결 칸을 대화에서 받기」).
     */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/connection")
    public ConnectionCardView connection(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return connections.view(user, conversations.requireOwnId(user, conversationId), handoffId);
    }


    /** 칸이 없는 플러그인의 연결 카드에서 "연결하기" 를 누른다. 확인이 통과하면 저장하고, 로그인 화면에서 멈추면 카드를 로그인 카드로 바꾼다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/connection/start")
    public ConnectionStartView startConnection(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return connections.start(user, conversations.requireOwnId(user, conversationId), handoffId);
    }


    /** 로그인 카드의 상태다. 값과 화면 글은 없다. 주인의 대화가 아니거나 열린 로그인 넘기기가 아니면 없는 대화와 같은 응답이다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login")
    public LoginCardState login(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return loginDisplays.decorate(user.id(), handoffId, logins.view(user, conversations.requireOwnId(user, conversationId), handoffId)).withoutTab();
    }


    /**
     * 로그인 카드의 값을 사이트 칸에 넣고 제출한다. 본문은 바이트로 받아 칸만 꺼내고 글로 만들지 않는다. 최대 15초 기다린 뒤 다음 상태를 돌려준다.
     */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login")
    public LoginCardState submitLogin(@PathVariable UUID conversationId, @PathVariable UUID handoffId, @RequestBody(required = false) byte[] body) {
        if (body == null || body.length == 0 || body.length > MAX_LOGIN_BODY) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login card body is invalid");
        }
        LoginValues values = LoginValues.readCard(body);
        Arrays.fill(body, (byte)0);
        CurrentUser user;
        Long conversation;
        try {
            user = currentUser.require();
            conversation = conversations.requireOwnId(user, conversationId);
        } catch (RuntimeException ex) {
            values.wipe();
            throw ex;
        }
        return loginDisplays.decorate(user.id(), handoffId, logins.submit(user, conversation, handoffId, values)).withoutTab();
    }


    /** 간편인증 카드의 상태다. 값은 없다. 주인의 대화가 아니거나 열린 간편인증 넘기기가 아니면 없는 대화와 같은 응답이다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/simple-auth")
    public SimpleAuthCardState simpleAuth(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return logins.simpleAuthView(user, conversations.requireOwnId(user, conversationId), handoffId).withoutTab();
    }


    /**
     * 간편인증 카드의 값을 인증 탭에 넣고 요청한다. 본문은 바이트로 받아 칸만 꺼내고 글로 만들지 않는다. 빈 객체면 저장한 본인 정보로만 요청한다.
     */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/simple-auth")
    public SimpleAuthCardState submitSimpleAuth(@PathVariable UUID conversationId, @PathVariable UUID handoffId,
        @RequestBody(required = false) byte[] body) {
        if (body == null || body.length == 0 || body.length > MAX_LOGIN_BODY) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "simple auth card body is invalid");
        }
        SimpleAuthValues values = SimpleAuthValues.read(body);
        Arrays.fill(body, (byte)0);
        CurrentUser user;
        Long conversation;
        try {
            user = currentUser.require();
            conversation = conversations.requireOwnId(user, conversationId);
        } catch (RuntimeException ex) {
            values.wipe();
            throw ex;
        }
        return logins.simpleAuthSubmit(user, conversation, handoffId, values).withoutTab();
    }


    /** 로그인 카드 자리에 원격 화면을 연다. 로그인 탭에서 사람이 제출한 아이디와 비밀번호를 저장 후보로 받는다. 응답의 {@code tab} 은 비운다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/screen")
    public LoginCardState loginScreen(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return loginDisplays.decorate(user.id(), handoffId, logins.screen(user, conversations.requireOwnId(user, conversationId), handoffId)).withoutTab();
    }


    /** 원격 화면에서 로그인을 마쳤다. 끝이면 카드를 닫고, 값을 받지 못했으면 {@code reenter} 로 다시 넣을 칸을 돌려준다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/done")
    public LoginCardState loginDone(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return loginDisplays.decorate(user.id(), handoffId, logins.done(user, conversations.requireOwnId(user, conversationId), handoffId)).withoutTab();
    }


    /**
     * 승인 카드의 단추를 누른다. 본문 {@code action} 은 카드 응답이 준 번호이고, 서버가 같은 문서의 같은 단추인지 다시 본 뒤 누른다. 본문은 1KB 까지만
     * 받는다(in-chat-login 설계 「PR6 카드 단추와 누르기」).
     */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/action")
    public LoginCardState loginAction(@PathVariable UUID conversationId, @PathVariable UUID handoffId, @RequestBody(required = false) byte[] body) {
        LoginActionRequest request = null;
        if (body != null && body.length <= MAX_ACTION_BODY) {
            try {
                request = JSON.readValue(body, LoginActionRequest.class);
            } catch (JacksonException ex) {
                // 모양이 틀린 본문은 아래에서 거절한다
                request = null;
            }
        }
        if (request == null || !request.valid()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login action is invalid");
        }
        CurrentUser user = currentUser.require();
        return loginDisplays.decorate(user.id(), handoffId, logins.action(user, conversations.requireOwnId(user, conversationId), handoffId, request.action())).withoutTab();
    }


    /**
     * 카드에서 고른 간편 로그인 단추를 누른다. 본문 {@code {id}} 는 카드 응답이 준 선택지 번호이고, 서버가 로그인 탭에서 그 번호의 단추를 다시 찾아 누른다.
     * 본문은 1KB 까지만 받는다(in-chat-login 설계 「PR7 고른 단추와 새 탭, 팝업」, 「PR8 단계와 카드」).
     */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/method")
    public LoginCardState loginMethod(@PathVariable UUID conversationId, @PathVariable UUID handoffId, @RequestBody(required = false) byte[] body) {
        LoginMethodRequest request = null;
        if (body != null && body.length <= MAX_ACTION_BODY) {
            try {
                request = JSON.readValue(body, LoginMethodRequest.class);
            } catch (JacksonException ex) {
                // 모양이 틀린 본문은 아래에서 거절한다
                request = null;
            }
        }
        if (request == null || !request.valid()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login method is invalid");
        }
        CurrentUser user = currentUser.require();
        return loginDisplays.decorate(user.id(), handoffId, logins.method(user, conversations.requireOwnId(user, conversationId), handoffId, request.id())).withoutTab();
    }


    /** 시간이 지난 휴대폰 승인을 다시 요청한다. 다시 보내는 단추가 있으면 누르고, 없으면 로그인 화면으로 다시 간다. */
    @PostMapping("/api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login/retry")
    public LoginCardState loginRetry(@PathVariable UUID conversationId, @PathVariable UUID handoffId) {
        CurrentUser user = currentUser.require();
        return loginDisplays.decorate(user.id(), handoffId, logins.retry(user, conversations.requireOwnId(user, conversationId), handoffId)).withoutTab();
    }


    private static JsonNode read(String body) {
        if (body == null || body.isBlank()) {
            throw ConnectorHandoffRequest.reject("본문이 비었다");
        }
        try {
            return JSON.readTree(body);
        } catch (JacksonException ex) {
            throw ConnectorHandoffRequest.reject("본문이 JSON 이 아니다");
        }
    }
}
