package com.bifos.assistant.context.application;

import com.bifos.assistant.memory.taskknowledge.application.ChangedPlaybooks;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 앞 답에서 읽은 공용 작업 지식이 그 뒤 바뀌었음을 알리는 글이다. turn 마다 달라지므로 지침이 아니라 이번 질문 앞에 둔다. 지침에 두면 대화 기록 전체가 prompt
 * cache 를 벗어난다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChangedPlaybookNotice {
    /** 이 글도 대화 기록에 남아 다음 답이 함께 읽는다. 다시 읽은 뒤에 또 읽지 않게 한다. */
    private static final String ONCE = " 이 알림 뒤에 다시 읽었으면 또 읽지 않는다.";

    private final ChangedPlaybooks changed;


    /** 바뀐 것이 없거나 기록을 읽지 못하면 빈 글이다. 알림 때문에 답이 막히지 않게 한다. */
    public String text(Long conversationId, String sessionId) {
        if (sessionId == null) {
            return "";
        }
        try {
            return render(changed.sitesReadInSession(conversationId, sessionId));
        } catch (RuntimeException ex) {
            log.warn("changed playbook notice skipped conversationId={} reason={}", conversationId, ex.getClass().getSimpleName());
            return "";
        }
    }


    static String render(List<String> changedSites) {
        List<String> sites = changedSites.stream().filter(site -> !PlaybookFormat.common(site)).toList();
        List<String> lines = new ArrayList<>();
        if (!sites.isEmpty()) {
            lines.add("이 대화에서 읽은 " + String.join(", ", sites) + " 작업 지식이 그 뒤 바뀌었다. 그 사이트에서 일하면 앞 답에서 읽은 절도 task_knowledge_read 로 다시 읽는다." + ONCE);
        }
        if (sites.size() < changedSites.size()) {
            lines.add("이 대화에서 읽은 브라우저 공통 요령(browser)이 그 뒤 바뀌었다. 화면 도구를 쓰면 앞 답에서 읽었어도 먼저 task_knowledge_read 로 다시 읽는다." + ONCE);
        }
        return String.join("\n", lines);
    }
}
