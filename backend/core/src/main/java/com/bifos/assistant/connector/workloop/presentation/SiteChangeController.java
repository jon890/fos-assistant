package com.bifos.assistant.connector.workloop.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.workloop.application.SiteChanges;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeRequest;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class SiteChangeController {
    private final CurrentUserProvider currentUser;
    private final ConversationAccess conversations;
    private final SiteChanges changes;


    @GetMapping("/api/v1/chat/conversations/{conversationId}/login/site-changes")
    public List<SiteChangeView> siteChanges(@PathVariable UUID conversationId) {
        var user = currentUser.require();
        return changes.list(user, conversations.requireOwnId(user, conversationId));
    }


    @PostMapping("/api/v1/chat/conversations/{conversationId}/login/site-changes/{cardId}")
    public SiteChangeView answerSiteChange(@PathVariable UUID conversationId, @PathVariable UUID cardId,
        @Valid @RequestBody SiteChangeRequest request) {
        var user = currentUser.require();
        return changes.answer(user, conversations.requireOwnId(user, conversationId), cardId, request.choice());
    }
}
