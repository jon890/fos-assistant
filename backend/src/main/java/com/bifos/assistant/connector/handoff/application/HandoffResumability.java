package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 열린 넘기기를 지금 이어 갈 수 있는지 정한다. 넘기기 카드의 「다 했어요」({@link HandoffButtons})와 어제 멈춘 일의 [이어 하기]({@link StoppedWorkReads})가
 * 같은 판정을 쓴다.
 *
 * <p>탭 확인은 CDP 를 부르므로 트랜잭션 밖에서만 부른다.
 */
@Component
@RequiredArgsConstructor
class HandoffResumability {

    static final String TAB_GONE = "화면이 닫혀 이어 갈 수 없어요. 다시 맡겨 주세요.";
    static final String CONNECTION_GONE = "연결이 끊겨 이어 갈 수 없어요. 「외부 서비스 연결」을 확인한 뒤 다시 맡겨 주세요.";

    private final ConnectorConnectionRepository connections;
    private final BrowserLeftTabs tabs;


    /** 이어 갈 수 없는 까닭의 알림 줄이다. 이어 갈 수 있으면 비어 있다. */
    Optional<String> blocked(ConnectorAction action) {
        // 에이전트의 화면 조작은 연결 없이 Control Plane 이 한다
        boolean connected = ControlPlaneActions.owns(action) || connections.findByUserIdAndConnectorId(action.userId(), action.connectorId())
            .filter(connection -> connection.status() != ConnectionStatus.DISCONNECTED)
            .isPresent();
        if (!connected) {
            return Optional.of(CONNECTION_GONE);
        }
        return keepsTab(action) && tabs.gone(action.userId(), action.handoff().tab(), action.handoff().at())
            ? Optional.of(TAB_GONE) : Optional.empty();
    }


    /**
     * 이어 가려면 남긴 탭이 있어야 하는 넘기기인가. 결제는 사람이 결제한 뒤 탭을 닫아도 주문 확인을 이어 간다. 사람이 마지막 단계를 마친 화면
     * 조작도 탭을 닫아도 이어 간다.
     */
    private static boolean keepsTab(ConnectorAction action) {
        HandoffNeed need = action.handoff().need();
        return action.handoff().tab() != null && need != HandoffNeed.PAYMENT && need != HandoffNeed.TAB_CHECK && need != HandoffNeed.HUMAN_STEP;
    }
}
