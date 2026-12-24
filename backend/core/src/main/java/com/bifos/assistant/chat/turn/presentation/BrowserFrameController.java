package com.bifos.assistant.chat.turn.presentation;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 답 안 브라우저 카드의 탭과 그림이다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」).
 *
 * <p>대화의 주인이고 그 실행이 그 대화의 것일 때만 답한다. 그림은 저장하지 않는 응답이다({@code no-store}).
 */
@RestController
@RequestMapping("/api/v1/chat/conversations/{conversationId}/executions/{executionId}")
@RequiredArgsConstructor
public class BrowserFrameController {

    private final CurrentUserProvider currentUser;
    private final ConversationAccess conversations;
    private final ExecutionAgentQuery executions;
    private final BrowserRunFrames frames;
    private final CardBrowserKeys keys;


    /** 카드가 보일 화면이다. 항목이 없으면 사이트가 비고 {@code live} 와 {@code changed} 가 거짓이다. */
    @GetMapping("/browser-card")
    public ResponseEntity<BrowserCardResponse> card(@PathVariable UUID conversationId, @PathVariable Long executionId) {
        CurrentUser user = currentUser.require();
        Long root = requireRoot(user, conversationId, executionId);
        BrowserCardResponse body = keys.ofExecution(user.id(), root).flatMap(browserKey -> frames.card(browserKey, root))
            .map(card -> new BrowserCardResponse(card.site(), card.live(), card.changed()))
            .orElse(new BrowserCardResponse(null, false, false));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }


    /** 그 탭의 보이는 영역이다. 항목이 없거나 브라우저가 꺼져 있거나 화면이 다른 일에 넘어갔으면 켜지 않고 204 다. */
    @GetMapping("/browser-frame")
    public ResponseEntity<byte[]> frame(@PathVariable UUID conversationId, @PathVariable Long executionId) {
        CurrentUser user = currentUser.require();
        Long root = requireRoot(user, conversationId, executionId);
        return keys.ofExecution(user.id(), root).flatMap(browserKey -> frames.frame(browserKey, root))
            .map(image -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG).body(image))
            .orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
    }


    /** 주인의 대화에 속한 그 실행의 트리 루트 번호다. 남의 실행과 다른 대화의 실행은 대화가 없는 것과 같은 응답이다. */
    private Long requireRoot(CurrentUser user, UUID conversationId, Long executionId) {
        Long conversation = conversations.requireOwnId(user, conversationId);
        return executions.treeRootIn(user.id(), conversation, executionId)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
    }
}
