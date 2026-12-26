package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.HandoffSite;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.ExpiredLogin;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 아침 브리핑이 멈춘 일을 모을 때 {@code task} 가 부르는 읽기 입구다(docs/features/proactive/resume-yesterday/design.md 의 「책임과 경계」).
 *
 * <p>{@link #place} 와 {@link #resumable} 은 CDP 를 부를 수 있어 트랜잭션 밖에서만 부른다.
 */
@Service
@RequiredArgsConstructor
public class StoppedWorkReads {

    private final DelegatedTaskCards cards;
    private final ConnectorHandoffRepository actions;
    private final HandoffSiteNames siteNames;
    private final ConnectorHandoffs handoffs;
    private final HandoffButtons buttons;
    private final LoginReopens reopens;


    /** 그 대화의 맡긴 일 카드와 일 카드마다 판정 줄과 묶인 실행이다. 화면의 카드와 같은 계산이다. */
    @Transactional(readOnly = true)
    public List<TaskCardBundle> bundles(CurrentUser user, Long conversationId) {
        return cards.bundles(user, conversationId);
    }


    /** 그 사용자의 승인과 넘기기 줄의 지금 상태다. 남의 줄과 없는 번호는 빠진다. */
    @Transactional(readOnly = true)
    public List<StopActionState> states(Long userId, Collection<UUID> publicIds) {
        if (publicIds.isEmpty()) {
            return List.of();
        }
        return actions.findByUserIdAndPublicIdIn(userId, publicIds).stream().map(StopActionState::of).toList();
    }


    /** 그 사용자의 시간이 지나 닫힌 로그인 카드마다 기다리던 일의 지금 상태와 로그인할 곳이다. 남의 줄과 만료되지 않은 줄은 빠진다. */
    @Transactional(readOnly = true)
    public Map<UUID, ExpiredLogin> expiredLogins(Long userId, Collection<UUID> publicIds) {
        return publicIds.isEmpty() ? Map.of() : reopens.waiting(actions.findByUserIdAndPublicIdIn(userId, publicIds));
    }


    /** 그 사용자의 승인과 넘기기 줄이 멈춘 때다. 만든 때와 넘기기를 연 때 가운데 이른 쪽이다. 남의 줄과 없는 번호면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Instant> stoppedAt(Long userId, UUID publicId) {
        return actions.findByUserIdAndPublicIdIn(userId, List.of(publicId)).stream().findFirst().map(action -> {
            Instant opened = action.handoff() == null ? null : action.handoff().at();
            return opened != null && opened.isBefore(action.createdAt()) ? opened : action.createdAt();
        });
    }


    /**
     * 열린 넘기기를 지금 이어 갈 수 있는가. 연결이 살아 있고 탭이 필요한 넘기기면 그 탭이 남아 있어야 한다. 줄이 없거나 넘기기가 아니거나 닫혔으면 거짓이다.
     * 탭 확인이 CDP 를 부르므로 트랜잭션 밖에서만 부른다.
     */
    public boolean resumable(UUID publicId) {
        return actions.findByPublicId(publicId)
            .filter(action -> action.handoff() != null && action.handoff().need() != null && action.handoff().closedAt() == null)
            .filter(action -> buttons.blocked(action).isEmpty())
            .isPresent();
    }


    /**
     * 그 판정 줄의 멈춘 자리 글이다. 브리핑 모델과 이어 하기 기록이 쓴다. 로그인과 연결 넘기기는 이름표와 주소를 함께 붙이고, 이름표가 없으면 등록 도메인만
     * 붙인다. 사이트가 밝힌 이름은 넣지 않는다. 그 밖의 넘기기는 단계 이름, 승인은 플러그인 이름을 붙인다. 넘기기가 닫힌 승인 줄은 승인 자리다. 줄이 없으면
     * 비어 있다.
     */
    public Optional<String> place(UUID publicId) {
        return actions.findByPublicId(publicId).map(action -> place(action, false));
    }


    /**
     * 모델에게 다시 시키는 글의 멈춘 자리다. {@link #place} 가 이름표를 쓸 때와 달리 사이트는 등록 도메인으로만 가리킨다. 줄이 없으면 비어 있다.
     */
    public Optional<String> modelPlace(UUID publicId) {
        return actions.findByPublicId(publicId).map(action -> place(action, true));
    }


    private String place(ConnectorAction action, boolean model) {
        HandoffNeed need = action.handoff() == null ? null : action.handoff().need();
        // 승인 줄이 아닌 넘기기는 닫힌 뒤에도 넘기기 자리다. [이어 하기] 를 다시 누르면 앞에서 닫은 넘기기의 자리를 읽는다
        if (need != null && (action.handoff().closedAt() == null || action.status() == null)) {
            String site = tabMayHaveMoved(action) ? cardSite(action, model) : model ? siteNames.reference(action) : siteNames.addressed(action);
            return need.placeNamesSite() ? site + " " + need.label() : need.label();
        }
        String title = handoffs.titleOf(action);
        return action.status() == ActionStatus.UNKNOWN ? title + " 결과 확인" : title + " 승인";
    }


    /** 시간이 지나 닫혔고 사이트를 탭 주소로 정하는 로그인 카드인가. 닫힌 뒤에는 그 탭이 다른 사이트를 보고 있을 수 있다. */
    private static boolean tabMayHaveMoved(ConnectorAction action) {
        return action.handoff().outcome() == HandoffOutcome.LOGIN_EXPIRED && switch (HandoffSite.of(action)) {
            case HandoffSite.Tab tab -> true;
            case HandoffSite.Unknown unknown -> true;
            case HandoffSite.Plugin plugin -> false;
            case HandoffSite.Named named -> false;
        };
    }


    /** 카드에 남은 사이트의 글이다. 모르면 탭 주소를 짐작하지 않고 카드의 이름을 쓴다. */
    private String cardSite(ConnectorAction action, boolean model) {
        return LoginReopens.siteOf(action).map(site -> model ? site : LoginSites.withAddress(LoginSites.name(site), site))
            .orElseGet(() -> handoffs.titleOf(action));
    }
}
