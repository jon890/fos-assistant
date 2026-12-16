package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.browser.loginguide.application.port.PurchaseHandoffMode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.springframework.stereotype.Component;

/**
 * 연결 화면의 결제 안전 줄에 구매의 신규 접수 전환 여부를 준다. 새 상수를 두지 않고 {@link AgentExecution#LAST_CHOICE_INTAKE} 를 읽는다. 상수가 둘이면
 * 전환 PR 이 하나만 뒤집어 화면이 거짓 글을 보일 수 있다(docs/features/connectors/connection-guide/design.md 의 「결제 줄을 바꾸는 때」).
 */
@Component
public class PurchaseIntakeMode implements PurchaseHandoffMode {

    @Override
    public boolean lastChoice() {
        return AgentExecution.LAST_CHOICE_INTAKE;
    }
}
