package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ConversationBrowserRefusals implements BrowserRefusalNotices {

    private static final Duration RETENTION = Duration.ofDays(1);

    private final ConversationNotices notices;
    private final Clock clock;
    private final Map<Refusal, Instant> posted = new HashMap<>();


    private record Refusal(Long executionId, Reason reason) {
    }


    @Override
    public void post(Long executionId, Long conversationId, Reason reason) {
        if (conversationId == null) {
            return;
        }
        Refusal refusal = new Refusal(executionId, reason);
        Instant now = clock.instant();
        synchronized (posted) {
            posted.values().removeIf(at -> at.isBefore(now.minus(RETENTION)));
            if (posted.putIfAbsent(refusal, now) != null) {
                return;
            }
        }
        Optional<ChatMessage> saved;
        try {
            saved = notices.save(conversationId, message(reason));
        } catch (RuntimeException ex) {
            synchronized (posted) {
                posted.remove(refusal, now);
            }
            throw ex;
        }
        saved.ifPresent(line -> notices.publish(conversationId, line));
    }


    private static String message(Reason reason) {
        return switch (reason) {
            case USER_OFF -> "비서가 내 브라우저를 쓰지 않게 꺼 두셨어요. [브라우저 설정](/connections#browser)";
            case ADMIN_OFF -> "관리자가 비서의 브라우저 사용을 꺼 두었어요";
            case BROWSER_CAPACITY -> "브라우저를 켤 수 없어요. 잠시 뒤 다시 부탁해 주세요";
        };
    }
}
