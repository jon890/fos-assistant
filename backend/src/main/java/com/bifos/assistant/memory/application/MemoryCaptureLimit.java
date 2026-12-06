package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 같은 실행에서 동시에 남기더라도 기억, 지식 문서, 작업 지식의 합계로 상한을 지킨다. */
@Component
@RequiredArgsConstructor
public class MemoryCaptureLimit {
    private final MemoryCaptureRepository captures;
    private final AppUserRepository users;


    /** 저장이 끝날 때까지 주인을 잠근다. 새 개인 문서의 같은 key 도 이 잠금 아래 확인한다. */
    public boolean reached(CurrentUser user, Long executionId) {
        users.findByIdForUpdate(user.id());
        return captures.countByExecutionIdAndKindNotIn(executionId, MemoryForgetting.KINDS) >= MemoryCaptureService.PER_EXECUTION_MAX;
    }
}
