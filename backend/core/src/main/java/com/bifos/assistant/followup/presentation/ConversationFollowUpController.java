package com.bifos.assistant.followup.presentation;

import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.RoomFollowUps;
import com.bifos.assistant.followup.application.dto.RoomFollowUp;
import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.chat.RoomFollowUpView;
import com.bifos.assistant.shared.contract.common.FollowUpChatStartView;
import com.bifos.assistant.shared.contract.common.FollowUpConfirmView;
import java.util.List;
import java.util.Map;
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
    private final FollowUpConfirmCards confirmCards;
    private final FollowUpChatStarts chatStarts;
    private final FollowUpProgress progress;
    private final CurrentUserProvider currentUser;


    /** 주소의 번호는 대화의 공개 식별자다. 기본 대화가 아니면 빈 목록이다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/follow-ups")
    public List<RoomFollowUpView> list(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        List<RoomFollowUp> rows = followUps.list(user, conversationId);
        Map<UUID, UUID> running = progress.of(user, rows.stream().map(row -> row.followUp().publicId()).toList());
        return rows.stream().map(row -> new RoomFollowUpView(FollowUpDtos.from(row.followUp(), running), row.answerExecutionId())).toList();
    }


    /** 그 대화의 할 일 끝내기 확인 카드다. 대화의 목적은 가리지 않는다. 설계는 {@code docs/features/proactive/follow-up-confirm-card/design.md} 의 「API」 다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/follow-up-confirms")
    public List<FollowUpConfirmView> confirms(@PathVariable UUID conversationId) {
        return confirmCards.list(currentUser.require(), conversationId).stream().map(FollowUpDtos::from).toList();
    }


    /** 그 대화의 답이 대화에서 시작한 것으로 내린 제안이다. 대화의 목적은 가리지 않는다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/follow-up-chat-starts")
    public List<FollowUpChatStartView> chatStarts(@PathVariable UUID conversationId) {
        return chatStarts.list(currentUser.require(), conversationId).stream().map(FollowUpDtos::from).toList();
    }
}
