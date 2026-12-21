package com.bifos.assistant.chat.contentdraft.application.port;

import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSaveRequestView;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.UUID;

/** 고정한 snapshot의 임시저장을 승인 카드 없이 시작한다. 구현은 커넥터가 갖고 chat은 커넥터를 import하지 않는다. */
public interface ContentDraftSaveRequests {
    /**
     * 저장 줄과 job을 만들고 바로 시작을 한 번 보낸다. 같은 snapshot의 줄이 있으면 새로 만들지 않고, 시작한 적이 있으면 다시 시작하지 않는다.
     *
     * @param originExecutionId 호출자가 검증한 현재 실행 번호
     */
    ContentDraftSaveRequestView save(CurrentUser user, Long originExecutionId, UUID snapshotId);
}
