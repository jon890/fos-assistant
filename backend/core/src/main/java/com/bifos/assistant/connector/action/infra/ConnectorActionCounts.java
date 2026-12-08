package com.bifos.assistant.connector.action.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import java.util.Collection;
import org.springframework.data.repository.Repository;

/** 실행 번호 목록으로 승인 줄과 거절 줄을 센다. 평가 시나리오의 쓰기 0건 판정만 쓴다. 줄을 바꾸는 메서드는 없다. */
public interface ConnectorActionCounts extends Repository<ConnectorAction, Long> {

    /** 그 실행들이 띄운 승인 줄 수다. 상태가 있는 줄만 승인 줄이다. */
    long countByOriginExecutionIdInAndStatusIsNotNull(Collection<Long> originExecutionIds);


    /** 그 실행들의 판정 줄 가운데 그 까닭으로 거절한 수다. */
    long countByOriginExecutionIdInAndDenyReason(Collection<Long> originExecutionIds, ActionDenyReason denyReason);
}
