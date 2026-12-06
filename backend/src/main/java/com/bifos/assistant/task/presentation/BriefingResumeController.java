package com.bifos.assistant.task.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.BriefingResume;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.presentation.BriefingResumeDtos.ResumeRequest;
import com.bifos.assistant.task.presentation.BriefingResumeDtos.ResumeView;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 브리핑 답이 짚은 멈춘 일을 이어 한다(docs/features/proactive/resume-yesterday/design.md 의 「이어 하기 API(PR2)」). */
@RestController
@RequestMapping("/api/v1/briefing")
@RequiredArgsConstructor
public class BriefingResumeController {

    private final CurrentUserProvider currentUser;
    private final BriefingResume resumes;
    private final ConversationPublicIdLookup publicIds;


    /** 살아 있는 카드면 그 자리를, 다시 시켰으면 기본 대화의 대기 줄을 돌려준다. */
    @PostMapping("/resume")
    public ResumeView resume(@Valid @RequestBody ResumeRequest request) {
        CurrentUser user = currentUser.require();
        ResumeAnswer answer = resumes.resume(user, request.messageId(), request.itemId());
        Long conversationId = answer.target() == null ? null : answer.target().conversationId();
        return ResumeView.of(answer, conversationId == null ? null : publicIds.publicIdsOf(List.of(conversationId)).get(conversationId));
    }
}
