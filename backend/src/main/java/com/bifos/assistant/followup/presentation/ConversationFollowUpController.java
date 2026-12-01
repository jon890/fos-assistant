package com.bifos.assistant.followup.presentation;

import com.bifos.assistant.followup.application.RoomFollowUps;
import com.bifos.assistant.followup.presentation.FollowUpDtos.FollowUpView;
import com.bifos.assistant.followup.presentation.FollowUpDtos.RoomFollowUpView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 기본 대화가 할 일 카드와 옆 패널 「할 일」 절을 그릴 때 읽는 경로다. 상태를 바꾸는 경로는 {@link FollowUpController} 다. 자리는
 * {@code docs/features/chat/single-chat-ui/design.md} 의 「할 일과 알림의 새 자리(PR1)」 가 갖는다.
 */
@RestController
@RequiredArgsConstructor
public class ConversationFollowUpController {
    private final RoomFollowUps followUps;
    private final CurrentUserProvider currentUser;


    /** 주소의 번호는 대화의 공개 식별자다. 기본 대화가 아니면 빈 목록이다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/follow-ups")
    public List<RoomFollowUpView> list(@PathVariable UUID conversationId) {
        return followUps.list(currentUser.require(), conversationId).stream()
            .map(row -> new RoomFollowUpView(FollowUpView.from(row.followUp()), row.answerExecutionId()))
            .toList();
    }
}
