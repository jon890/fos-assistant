package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 아침 브리핑이 멈춘 일을 모을 때 {@code task} 가 부르는 읽기 입구다(docs/features/proactive/resume-yesterday/design.md 의 「책임과 경계」).
 *
 * <p>{@link #place} 는 넘기기 사이트 이름을 읽으려고 CDP 를 부를 수 있어 트랜잭션 밖에서만 부른다.
 */
@Service
@RequiredArgsConstructor
public class StoppedWorkReads {

    private final DelegatedTaskCards cards;
    private final ConnectorHandoffRepository actions;
    private final HandoffSiteNames siteNames;
    private final ConnectorHandoffs handoffs;


    /** 그 대화의 맡긴 일 카드와 일 카드마다 판정 줄과 묶인 실행이다. 화면의 카드와 같은 계산이다. */
    @Transactional(readOnly = true)
    public List<TaskCardBundle> bundles(CurrentUser user, Long conversationId) {
        return cards.bundles(user, conversationId);
    }


    /**
     * 그 판정 줄의 멈춘 자리 글이다. 로그인과 연결 넘기기는 사이트나 서비스 이름을 붙이고, 그 밖의 넘기기는 단계 이름, 승인은 플러그인 이름을 붙인다. 줄이 없으면
     * 비어 있다.
     */
    public Optional<String> place(UUID publicId) {
        return actions.findByPublicId(publicId).map(this::place);
    }


    private String place(ConnectorAction action) {
        HandoffNeed need = action.handoff() == null ? null : action.handoff().need();
        if (need != null && action.handoff().closedAt() == null) {
            return switch (need) {
                case LOGIN -> siteNames.of(action) + " 로그인";
                case CONNECTION -> siteNames.of(action) + " 연결";
                case CAPTCHA -> "보안 확인";
                case DEVICE_CHECK -> "기기 인증";
                case BOT_CHECK -> "자동 접속 확인";
                case UNEXPECTED_PAGE -> "화면 확인";
                case HUMAN_BROWSER -> "직접 쓰는 중";
                case PAYMENT -> "결제";
                case TAB_CHECK -> "탭 확인";
                case HUMAN_STEP -> "마지막 단계";
            };
        }
        String title = handoffs.titleOf(action);
        return action.status() == ActionStatus.UNKNOWN ? title + " 결과 확인" : title + " 승인";
    }
}
