package com.bifos.assistant.connector.approval.application.port;

import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;

/**
 * 정책 판정이 받은 상품 고르기 카드 도구 호출을 카드로 바꾼다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 *
 * <p>카드는 위 하위 기능 {@code connector.offer} 가 만들고 저장한다. 판정은 이 포트로만 그쪽을 부른다.
 */
public interface ProductOfferIntake {

    /**
     * 이 호출이 그 플러그인이 선언한 카드 도구면 카드를 만들고 모델에게 줄 답을 돌려준다. 아니면 빈 값이라 판정이 이어서 판정한다.
     *
     * <p>준비 HTTP 를 부르므로 트랜잭션 밖에서 부른다.
     *
     * @param confirmedTool 등록 이름과 맞는 것을 확인한 원래 도구 이름. 확인하지 못했으면 null
     */
    Optional<ConnectorPolicyAnswer> intercept(Optional<ConnectorManifest> manifest, String confirmedTool, ConnectorBinding binding,
        AgentExecution origin, OfferCall call);


    /** Hermes 가 준 호출의 맥락이다. 같은 호출의 다시 오기를 한 카드로 묶는 데 쓴다. */
    record OfferCall(String profileName, String rootSessionId, String sessionId, String toolCallId, String hermesTool, String argsJson) {
    }
}
