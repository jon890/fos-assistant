package com.bifos.assistant.chat.search.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.search.application.dto.PastLineText;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.domain.PastExcerpt;
import com.bifos.assistant.chat.search.domain.PastLine;
import com.bifos.assistant.chat.search.infra.PastLines;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 요청자의 지난 대화에서 고른 줄과 그 앞뒤를 읽는다(docs/features/chat/conversation-search/design.md 의 「읽기 도구」). */
@Service
@RequiredArgsConstructor
public class PastConversationReader {
    static final int AROUND = 3;
    static final int LINE_LIMIT = 2_000;
    static final int TOTAL_LIMIT = 6_000;
    /** 앞뒤 줄 사이에 낀 알림 줄을 건너뛰고도 {@link #AROUND} 개를 채우려고 넉넉히 읽는다. */
    private static final int WINDOW = 20;

    private final PastLines lines;
    private final PastLineViews views;


    /**
     * 찾은 뒤 대화가 지워졌을 수 있어 찾기와 같은 조건으로 새로 읽는다.
     *
     * @return 시간 순서의 줄. 없는 번호, 남의 번호, 지운 대화의 번호, 찾는 줄이 아닌 번호는 모두 비어 있다
     */
    @Transactional(readOnly = true)
    public Optional<List<PastLineView>> read(Long owner, AgentExecution execution, long messageId) {
        long current = views.currentQuestion(execution);
        Optional<PastLine> chosen = lines.lines(owner, List.of(messageId)).stream()
            .filter(message -> message.id() < current)
            .findFirst()
            .flatMap(PastLine::of)
            .filter(PastLine::readable);
        return chosen.map(line -> {
            List<PastLine> earlier = near(lines.before(line.message(), WINDOW), current);
            List<PastLine> later = near(lines.after(line.message(), WINDOW), current);
            Map<Long, PastLine> picked = new TreeMap<>();
            Map<Long, PastLineText> shown = new TreeMap<>();
            int left = TOTAL_LIMIT;
            for (PastLine one : nearestFirst(line, earlier, later)) {
                if (left == 0) {
                    break;
                }
                String text = PastExcerpt.head(one.text(), Math.min(LINE_LIMIT, left));
                left -= text.length();
                picked.put(one.message().id(), one);
                shown.put(one.message().id(), new PastLineText(text, text.length() < one.text().length()));
            }
            return views.of(picked.values(), one -> shown.get(one.message().id()));
        });
    }


    private static List<PastLine> near(List<ChatMessage> messages, long current) {
        return messages.stream()
            .filter(message -> message.id() < current)
            .flatMap(message -> PastLine.of(message).stream())
            .filter(PastLine::readable)
            .limit(AROUND)
            .toList();
    }


    /** 고른 줄을 먼저 채우고 가까운 줄부터 더한다. 같은 거리면 뒤 줄이 먼저다. 물음을 골랐을 때 그 답이 먼저 들어간다. */
    private static List<PastLine> nearestFirst(PastLine chosen, List<PastLine> earlier, List<PastLine> later) {
        List<PastLine> ordered = new ArrayList<>(List.of(chosen));
        for (int i = 0; i < AROUND; i++) {
            if (i < later.size()) {
                ordered.add(later.get(i));
            }
            if (i < earlier.size()) {
                ordered.add(earlier.get(i));
            }
        }
        return ordered;
    }
}
