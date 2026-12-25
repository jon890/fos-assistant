package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.dto.DeniedToolCount;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.infra.ConnectorActionCounts;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 판정이 거절한 플러그인 도구 호출을 센다. 줄을 남기지 않고 막은 호출(서명이 틀리거나 실행을 찾지 못한 것)은 들지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConnectorDenials {

    private final ConnectorActionCounts counts;


    /** 그 시각부터의 거절을 까닭과 도구마다 센 것이다. 모든 그룹을 합치고 평가 전용 사용자의 호출은 뺀다. 차례는 정하지 않는다. */
    public List<DeniedToolCount> since(Instant since) {
        return counts.denialsSince(since).stream()
            .map(row -> new DeniedToolCount((ActionDenyReason)row[0], (String)row[1], (String)row[2], (Long)row[3])).toList();
    }
}
