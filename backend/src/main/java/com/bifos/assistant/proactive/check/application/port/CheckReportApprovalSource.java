package com.bifos.assistant.proactive.check.application.port;

import java.util.List;
import java.util.UUID;

/** 살펴보기 실행 트리에 아직 남은 커넥터 승인을 읽는다. */
public interface CheckReportApprovalSource {

    List<UUID> pendingPublicIds(Long rootExecutionId);


    /** 그 트리에서 사람의 답을 기다리는 승인 수다. 다른 대화 승인 자리와 같은 기준({@code PENDING} 과 확인하지 않은 {@code UNKNOWN})으로 센다. */
    long waitingCount(Long rootExecutionId);
}
