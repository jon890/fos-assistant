package com.bifos.assistant.taskcatalog.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.presentation.BriefingResumeDtos.ResumeView;
import com.bifos.assistant.taskcatalog.application.ResumeCards;
import com.bifos.assistant.taskcatalog.presentation.TaskCatalogDtos.StopRequest;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 할 일 보드 대기 카드의 "이어 하기" 다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」, 「보드 대기 카드의 이어 하기(PR7)」). 모든 경로가 웹 JWT 의
 * 사용자 것만 읽고 쓴다. 관리자와 그룹 경로가 없다.
 */
@RestController
@RequestMapping("/api/v1/task-catalog")
@RequiredArgsConstructor
public class TaskCatalogController {

    private final CurrentUserProvider currentUser;
    private final ResumeCards cards;
    private final ConversationPublicIdLookup publicIds;


    /** 브리핑 답의 [이어 하기] 와 같은 답이다. 살아 있는 카드면 그 자리를, 다시 시켰으면 기본 대화의 대기 줄을 돌려준다. */
    @PostMapping("/resume")
    public ResumeView resume(@Valid @RequestBody StopRequest request) {
        CurrentUser user = currentUser.require();
        ResumeAnswer answer = cards.resume(user, request.id());
        Long conversationId = answer.target() == null ? null : answer.target().conversationId();
        return ResumeView.of(answer, conversationId == null ? null : publicIds.publicIdsOf(List.of(conversationId)).get(conversationId));
    }
}
