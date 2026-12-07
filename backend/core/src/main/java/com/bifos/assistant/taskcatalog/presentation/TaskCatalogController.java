package com.bifos.assistant.taskcatalog.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.presentation.BriefingResumeDtos.ResumeView;
import com.bifos.assistant.taskcatalog.application.ResumeCards;
import com.bifos.assistant.taskcatalog.presentation.TaskCatalogDtos.HideRequest;
import com.bifos.assistant.taskcatalog.presentation.TaskCatalogDtos.ResumeCardsView;
import com.bifos.assistant.taskcatalog.presentation.TaskCatalogDtos.StopRequest;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 맡길 일 탭의 "이어서 하기" 다(docs/features/agent/task-catalog/design.md 의 「이어서 하기 원본(PR3)」, 「이어 하기(PR3)」). 모든 경로가 웹 JWT 의
 * 사용자 것만 읽고 쓴다. 관리자와 그룹 경로가 없다.
 */
@RestController
@RequestMapping("/api/v1/task-catalog")
@RequiredArgsConstructor
public class TaskCatalogController {

    private final CurrentUserProvider currentUser;
    private final ResumeCards cards;
    private final ConversationPublicIdLookup publicIds;


    /** 지금 하다 만 일의 카드다. 탭을 열 때 한 번 읽는다. 멈춘 자리를 읽느라 브라우저를 부를 수 있어 되풀이해 읽지 않는다. */
    @GetMapping("/resume")
    public ResumeCardsView resumeCards() {
        return ResumeCardsView.of(cards.list(currentUser.require()));
    }


    /** 브리핑 답의 [이어 하기] 와 같은 답이다. 살아 있는 카드면 그 자리를, 다시 시켰으면 기본 대화의 대기 줄을 돌려준다. */
    @PostMapping("/resume")
    public ResumeView resume(@Valid @RequestBody StopRequest request) {
        CurrentUser user = currentUser.require();
        ResumeAnswer answer = cards.resume(user, request.id());
        Long conversationId = answer.target() == null ? null : answer.target().conversationId();
        return ResumeView.of(answer, conversationId == null ? null : publicIds.publicIdsOf(List.of(conversationId)).get(conversationId));
    }


    @PostMapping("/resume/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(@Valid @RequestBody HideRequest request) {
        cards.hide(currentUser.require(), request.id(), request.requestKey());
    }


    @PostMapping("/resume/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@Valid @RequestBody StopRequest request) {
        cards.restore(currentUser.require(), request.id());
    }
}
