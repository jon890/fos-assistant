package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.ExpiredLoginView;
import com.bifos.assistant.connector.handoff.application.dto.LoginReopen;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 시간이 지나 닫힌 로그인 카드를 다시 열 수 있는지와, 다시 열면 이어 갈 하위 작업을 읽는다(docs/features/browser/login-card-reopen/design.md 의 "이어 가기").
 * 카드 응답과 다시 열기 요청이 같은 판정을 쓴다. 상태를 바꾸지 않는다.
 */
@Component
@RequiredArgsConstructor
public class LoginReopens {

    /** 비서와 하위 작업의 이어 가는 실행에 함께 주는 글이다. 사용자가 넣은 값과 카드의 화면 글은 담지 않는다. */
    public static final String INSTRUCTION = "로그인 카드가 시간이 지나 닫혔고, 사용자가 방금 그 카드에서 \"다시 열기\" 를 눌렀다. 로그인을 마친 것은 아니다. "
        + "멈춘 일을 이어서 한다. 앞에서 읽은 화면과 요소 번호는 오래됐으니 쓰지 않고, 화면을 새로 열어 지금 로그인됐는지부터 본다. "
        + "이미 끝낸 단계는 되풀이하지 않는다. 그사이 대화에서 이 부탁을 이미 끝냈으면 다시 하지 않고 끝났다고 알린다. "
        + "로그인이 필요하면 browser_login_needed 를 로그인 주소(url)와 이 일의 계정 화면 주소(account)로 부른다. "
        + "구매와 결제는 앞의 승인을 쓰지 않고 상품과 금액을 다시 확인받는다.";

    private final ConnectorHandoffRepository handoffs;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskExecutionRepository executions;


    /** 하위 작업의 실행이 띄운 카드인가. 거짓이면 비서가 띄운 카드다. */
    public boolean ofSubtask(ConnectorAction card) {
        return executions.findSubtaskId(card.originExecutionId()) != null;
    }


    /**
     * 그 카드가 만료돼 끝났고 다시 이어 갈 수 있는 줄이다. 만료({@code WorkLoopExpirations})와 같은 판정으로 찾는다. 카드를 띄운 실행이 지금 시도에 든 줄과, 다른
     * 실행이 띄운 그 카드를 기다리던 줄이다. 일을 그만뒀거나 다른 길로 다시 진행한 줄은 뺀다.
     */
    public List<DelegatedSubtask> rows(ConnectorAction card) {
        var rows = new ArrayList<>(subtasks.loginExpiredFollowers(card.userId(), card.publicId(), card.originExecutionId()));
        Long id = executions.findSubtaskId(card.originExecutionId());
        if (id != null && rows.stream().noneMatch(row -> id.equals(row.id()))) {
            subtasks.findById(id).filter(row -> row.userId().equals(card.userId()) && row.status() == SubtaskStatus.LOGIN_EXPIRED
                && handoffs.inCurrentAttempt(row.id(), card.originExecutionId())).ifPresent(rows::add);
        }
        return rows.stream().filter(row -> row.workStoppedAt() == null).toList();
    }


    /** 닫힌 로그인 카드의 다시 열기 상태다. 시간이 지나 닫힌 카드가 아니거나 이어 갈 일이 없으면 null 이다. */
    public LoginReopen of(ConnectorAction card) {
        if (!expired(card) || card.loginDispatch() == null) {
            return null;
        }
        return switch (card.loginDispatch()) {
            case LoginCardDispatch.BLOCKED -> LoginReopen.BLOCKED;
            case LoginCardDispatch.REOPENING -> LoginReopen.OPENING;
            case LoginCardDispatch.REOPENED -> LoginReopen.REOPENED;
            case LoginCardDispatch.REOPENABLE -> ofSubtask(card) && rows(card).isEmpty() ? null : LoginReopen.AVAILABLE;
            default -> null;
        };
    }


    /**
     * 카드 여럿의 다시 열기 상태를 줄 번호로 찾게 돌려준다. 값은 {@link #of(ConnectorAction)} 와 같고, 상태가 없는 카드는 넣지 않는다. 지난 카드가 많아도 질의 수가 늘지
     * 않게 다시 열 수 있는지를 한꺼번에 읽는다. 하위 작업이 다시 맡긴 실행의 만료된 카드만 하나씩 본다.
     */
    Map<Long, LoginReopen> of(List<ConnectorAction> cards) {
        var pending = cards.stream().filter(card -> expired(card) && LoginCardDispatch.REOPENABLE.equals(card.loginDispatch())).map(ConnectorAction::id).toList();
        Set<Long> open = pending.isEmpty() ? Set.of() : handoffs.findReopenable(pending);
        var rest = pending.stream().filter(id -> !open.contains(id)).toList();
        Set<Long> nested = rest.isEmpty() ? Set.of() : handoffs.nestedLoginExpired(rest);
        var states = new HashMap<Long, LoginReopen>();
        for (ConnectorAction card : cards) {
            LoginReopen state = open.contains(card.id()) ? LoginReopen.AVAILABLE
                : rest.contains(card.id()) && !nested.contains(card.id()) ? null : of(card);
            if (state != null) {
                states.put(card.id(), state);
            }
        }
        return states;
    }


    private static boolean expired(ConnectorAction card) {
        return card.handoff() != null && card.handoff().outcome() == HandoffOutcome.LOGIN_EXPIRED;
    }


    /** 로그인 만료로 끝난 줄의 카드다. 여럿이면 가장 새 카드다. 카드를 찾지 못하면 비어 있다. */
    Optional<ExpiredLoginView> expiredOf(Long subtaskId) {
        return handoffs.findExpiredLogins(subtaskId).stream()
            .filter(card -> Objects.equals(handoffs.waitingLogin(subtaskId), card.publicId()) || handoffs.inCurrentAttempt(subtaskId, card.originExecutionId()))
            .findFirst()
            .map(card -> new ExpiredLoginView(card.publicId(), ServiceConnectArgs.loginSiteOf(card).map(LoginSites::name).orElse(null), of(card)));
    }
}
