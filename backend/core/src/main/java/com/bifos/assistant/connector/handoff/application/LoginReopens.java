package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.SavedLogins;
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
import com.bifos.assistant.connector.offer.application.dto.PreparationHandoff;
import com.bifos.assistant.connector.offer.application.port.LoginCardReopenable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 시간이 지나 닫힌 로그인 카드를 다시 열 수 있는지와, 다시 열면 이어 갈 하위 작업을 읽는다(docs/features/browser/login-card-reopen/design.md 의 "이어 가기").
 * 카드 응답과 다시 열기 요청이 같은 판정을 쓴다. 상태를 바꾸지 않는다.
 */
@Component
@RequiredArgsConstructor
public class LoginReopens implements LoginCardReopenable {

    private static final String PRESSED = "로그인 카드가 시간이 지나 닫혔고, 사용자가 방금 그 카드에서 \"다시 열기\" 를 눌렀다. 로그인을 마친 것은 아니다. ";

    /** 비서와 하위 작업의 이어 가는 실행에 함께 주는 글이다. 사용자가 넣은 값과 카드의 화면 글은 담지 않는다. */
    public static final String INSTRUCTION = PRESSED
        + "멈춘 일을 이어서 한다. 앞에서 읽은 화면과 요소 번호는 오래됐으니 쓰지 않고, 화면을 새로 열어 지금 로그인됐는지부터 본다. "
        + "이미 끝낸 단계는 되풀이하지 않는다. 그사이 대화에서 이 부탁을 이미 끝냈으면 다시 하지 않고 끝났다고 알린다. "
        + "로그인이 필요하면 browser_login_needed 를 로그인 주소(url)와 이 일의 계정 화면 주소(account)로 부른다. "
        + "구매와 결제는 앞의 승인을 쓰지 않고 상품과 금액을 다시 확인받는다.";

    private final ConnectorHandoffRepository handoffs;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskExecutionRepository executions;
    private final SavedLogins savedLogins;


    /** 사이트가 막은 카드 하나의 번호와 사이트다. */
    private record Block(Long cardId, String site) {
    }


    /**
     * 이어 가는 실행에 줄 글이다. 구매 준비가 낸 카드면 같은 상품 카드로 준비를 다시 하게 하고, 상품을 고른 지 30분이 지났으면 다시 고르게 한다.
     *
     * @param preparation 그 카드를 기억한 주문서 준비. 구매 준비가 낸 카드가 아니면 비어 있다
     */
    public static String instruction(Optional<PreparationHandoff> preparation) {
        return preparation.map(LoginReopens::instruction).orElse(INSTRUCTION);
    }


    private static String instruction(PreparationHandoff found) {
        String next = found.live()
            ? "approval_resume 의 offer 에 그 카드 번호를 넣어 부른다. 서버가 상품 탭부터 다시 열고, 로그인이 필요하면 새 로그인 카드를 띄운다. 로그인 화면을 직접 열지 않는다. "
                + "결제는 주문서를 읽은 뒤 뜨는 승인 카드에서 사용자가 정한다."
            : "상품을 고른 지 30분이 지나 그 카드로는 이어 갈 수 없다. 사용자에게 그 까닭을 알리고, 같은 상품의 지금 판매처와 가격을 다시 읽어 prepare_offer 를 다시 부른다. "
                + "대신 고르거나 주문하지 않는다.";
        String own = PRESSED + "상품 카드 " + found.offerId() + " 의 주문서 준비가 로그인에서 멈춰 있었다. "
            + "그사이 대화에서 이 부탁을 이미 끝냈으면 다시 하지 않고 끝났다고 알린다. " + next;
        return found.cardAgent() == null ? own
            : found.cardAgent() + " 에게 agent_delegate 로 맡긴다. task 에 카드 번호와 이 지시를 넣는다: " + own;
    }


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


    /**
     * 닫힌 로그인 카드의 다시 열기 상태다. 시간이 지나 닫힌 카드가 아니거나, 이어 갈 일이 없거나, 사이트를 모르면 null 이다. 다시 열 수 있는
     * 카드라도 뒤에 뜬 같은 사이트의 카드가 막혔으면 막힘이다({@link #siteBlocked}).
     */
    public LoginReopen of(ConnectorAction card) {
        LoginReopen state = own(card);
        return state == LoginReopen.AVAILABLE && siteBlocked(card) ? LoginReopen.BLOCKED : state;
    }


    @Override
    public boolean reopenable(ConnectorAction card) {
        return of(card) == LoginReopen.AVAILABLE;
    }


    /** 카드의 사이트를 끝내 알아내지 못했는가. 뒤에 같은 사이트가 막혔는지 알 수 없어 다시 열지 않는다. */
    public boolean siteUnknown(ConnectorAction card) {
        return siteOf(card).isEmpty();
    }


    /** 뒤에 뜬 같은 사용자, 같은 사이트의 로그인 카드를 사이트가 막았고 그 뒤로 서버가 로그인 성공을 확인한 적이 없는가. */
    public boolean siteBlocked(ConnectorAction card) {
        return !blockedByNewer(List.of(card)).isEmpty();
    }


    /** 한 사용자의 카드 가운데 {@link #siteBlocked} 인 것의 번호다. 뒤에 막힌 카드가 없으면 카드의 사이트를 풀지 않고 끝낸다. */
    private Set<Long> blockedByNewer(Collection<ConnectorAction> cards) {
        if (cards.isEmpty()) {
            return Set.of();
        }
        Long userId = cards.iterator().next().userId();
        var blocked = handoffs.findBlockedLoginsAfter(userId, cards.stream().map(ConnectorAction::id).min(Long::compare).orElseThrow());
        if (blocked.isEmpty()) {
            return Set.of();
        }
        var finished = handoffs.findConfirmedLoginsSince(userId, blocked.stream().map(card -> card.handoff().at()).min(Instant::compareTo).orElseThrow());
        var blocks = blocked.stream().filter(card -> siteOf(card).isPresent() && !loggedInAfter(card, finished))
            .map(card -> new Block(card.id(), siteOf(card).orElseThrow())).toList();
        return cards.stream()
            .filter(card -> blocks.stream().anyMatch(block -> block.cardId() > card.id() && siteOf(card).filter(block.site()::equals).isPresent()))
            .map(ConnectorAction::id).collect(Collectors.toSet());
    }


    /** 막힌 카드가 뜬 뒤 같은 사이트에 로그인했는가. 서버가 성공을 확인한 카드와, 저장한 로그인으로 마친 기록만 센다. 사용자의 말만으로 닫은 카드는 세지 않는다. */
    private boolean loggedInAfter(ConnectorAction blocked, List<ConnectorAction> finished) {
        Instant since = blocked.handoff().at();
        String site = siteOf(blocked).orElseThrow();
        return finished.stream().filter(card -> card.handoff().closedAt() == null || card.handoff().closedAt().isAfter(since))
            .anyMatch(card -> siteOf(card).filter(site::equals).isPresent())
            || savedLogins.usedSince(blocked.userId(), site, since);
    }


    /** 카드의 사이트다. 비서가 낸 카드는 봉인한 인자에, 플러그인과 구매 준비가 낸 카드는 줄의 칸에 있다. */
    static Optional<String> siteOf(ConnectorAction card) {
        return ServiceConnectArgs.loginSiteOf(card).or(() -> Optional.ofNullable(card.loginSite())).map(LoginSites::key);
    }


    /**
     * 확인한 로그인이 그 카드의 사이트인가. 카드에 성공을 적는 곳은 모두 이 비교를 거친다. 그 표시가 같은 사이트의 막힘을 풀기 때문이다. 카드의 사이트를 모르면
     * 거짓이다.
     *
     * @param loggedIn 로그인을 확인한 사이트. 모르면 null
     */
    public static boolean loggedInTo(ConnectorAction card, String loggedIn) {
        return siteOf(card).flatMap(site -> LoginSites.serviceSite(site, loggedIn)).isPresent();
    }


    /** 그 카드 한 장만 보고 정한 상태다. */
    private LoginReopen own(ConnectorAction card) {
        if (!expired(card) || card.loginDispatch() == null) {
            return null;
        }
        return switch (card.loginDispatch()) {
            case LoginCardDispatch.BLOCKED -> LoginReopen.BLOCKED;
            case LoginCardDispatch.REOPENING -> LoginReopen.OPENING;
            case LoginCardDispatch.REOPENED -> LoginReopen.REOPENED;
            case LoginCardDispatch.REOPENABLE -> siteUnknown(card) || ofSubtask(card) && rows(card).isEmpty() ? null : LoginReopen.AVAILABLE;
            default -> null;
        };
    }


    /**
     * 카드 여럿의 다시 열기 상태를 줄 번호로 찾게 돌려준다. 값은 {@link #of(ConnectorAction)} 와 같고, 상태가 없는 카드는 넣지 않는다. 지난 카드가 많아도 질의 수가 늘지
     * 않게 다시 열 수 있는지를 한꺼번에 읽는다. 하위 작업이 다시 맡긴 실행의 만료된 카드만 하나씩 본다.
     */
    Map<Long, LoginReopen> of(List<ConnectorAction> cards) {
        var pending = cards.stream().filter(card -> expired(card) && LoginCardDispatch.REOPENABLE.equals(card.loginDispatch()) && !siteUnknown(card))
            .map(ConnectorAction::id).toList();
        Set<Long> open = pending.isEmpty() ? Set.of() : handoffs.findReopenable(pending);
        var rest = pending.stream().filter(id -> !open.contains(id)).toList();
        Set<Long> nested = rest.isEmpty() ? Set.of() : handoffs.nestedLoginExpired(rest);
        var states = new HashMap<Long, LoginReopen>();
        for (ConnectorAction card : cards) {
            LoginReopen state = open.contains(card.id()) ? LoginReopen.AVAILABLE
                : rest.contains(card.id()) && !nested.contains(card.id()) ? null : own(card);
            if (state != null) {
                states.put(card.id(), state);
            }
        }
        blockedByNewer(cards.stream().filter(card -> states.get(card.id()) == LoginReopen.AVAILABLE).toList())
            .forEach(id -> states.put(id, LoginReopen.BLOCKED));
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
            .map(card -> new ExpiredLoginView(card.publicId(), siteOf(card).map(LoginSites::name).orElse(null), of(card)));
    }
}
