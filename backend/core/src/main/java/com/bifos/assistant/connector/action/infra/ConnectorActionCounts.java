package com.bifos.assistant.connector.action.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 승인 줄과 거절 줄을 센다. 실행 번호로 세는 것은 평가 시나리오의 쓰기 0건 판정이, 기간으로 세는 것은 관리자 품질 화면이 쓴다. 줄을 바꾸는 메서드는 없다. */
public interface ConnectorActionCounts extends Repository<ConnectorAction, Long> {

    /** 그 실행들이 띄운 승인 줄 수다. 상태가 있는 줄만 승인 줄이다. */
    long countByOriginExecutionIdInAndStatusIsNotNull(Collection<Long> originExecutionIds);


    /** 그 실행들의 판정 줄 가운데 그 까닭으로 거절한 수다. */
    long countByOriginExecutionIdInAndDenyReason(Collection<Long> originExecutionIds, ActionDenyReason denyReason);


    /**
     * 그 시각부터 거절한 호출 수를 까닭, 플러그인, 도구마다 센다. 원래 이름을 확인하지 못한 줄은 등록 이름으로 센다. 모든 그룹을 합치고 평가 전용
     * 사용자의 줄은 뺀다.
     */
    @Query("""
            select new com.bifos.assistant.connector.action.infra.ToolDenialRow(
                a.denyReason, a.connectorId, coalesce(a.toolName, a.hermesTool), count(a))
              from ConnectorAction a, AppUser u
             where a.userId = u.id and u.evaluation = false and a.denyReason is not null and a.createdAt >= :since
             group by a.denyReason, a.connectorId, coalesce(a.toolName, a.hermesTool)
            """)
    List<ToolDenialRow> denialsSince(@Param("since") Instant since);
}
