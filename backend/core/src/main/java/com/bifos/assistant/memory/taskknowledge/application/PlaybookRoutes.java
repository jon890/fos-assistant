package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 합성 문항은 새 대화 하나를 쓴다. 그 대화의 하위 실행도 서버가 고른 공용 파일만 읽는다. */
@Component
@RequiredArgsConstructor
public class PlaybookRoutes {
    private final ServicePlaybooks playbooks;
    private final Map<Scope, PlaybookSite> evaluations = new ConcurrentHashMap<>();


    private record Scope(Long userId, Long conversationId) {
    }


    public Optional<PlaybookSite> evaluation(Long userId, Long conversationId) {
        return Optional.ofNullable(evaluations.get(new Scope(userId, conversationId)));
    }


    public void withBrowser(Long userId, Long conversationId, String site, Runnable work) {
        Scope scope = new Scope(userId, conversationId);
        PlaybookSite snapshot = select(playbooks.find(site).orElseThrow(), true);
        if (snapshot.playbook().sections().isEmpty() || snapshot.playbook().common()
            || evaluations.putIfAbsent(scope, snapshot) != null) {
            throw new IllegalStateException("범용 구매 요령을 배정할 수 없습니다.");
        }
        try {
            work.run();
            if (!versions(snapshot).equals(versions(select(playbooks.find(site).orElseThrow(), true)))) {
                throw new IllegalStateException("평가 중 공용 요령이 바뀌었습니다.");
            }
        } finally {
            evaluations.remove(scope, snapshot);
        }
    }


    /** 목록에 남은 절이 쓰는 파일만 비교한다. 읽은 날짜는 파일 버전에 속하지 않는다. */
    public static List<String> versions(PlaybookSite selected) {
        return selected.playbook().sections().stream().map(Playbook.Section::file).distinct().sorted()
            .map(path -> path + "@" + selected.files().get(path).version()).toList();
    }


    /** 브라우저 요령을 배포한 사이트에서는 절 목록과 직접 읽기가 같은 요령을 쓴다. */
    public static PlaybookSite ordinary(PlaybookSite source) {
        var book = source.playbook();
        if (book.common() || book.sections().stream().noneMatch(section -> section.key().startsWith("browser-"))) {
            return source;
        }
        var sections = book.sections().stream().filter(section -> section.key().startsWith("browser-")
            || PlaybookFormat.TERMS.equals(section.key())).toList();
        return new PlaybookSite(new Playbook(book.site(), book.title(), book.domains(), book.connector(), sections), source.files());
    }


    public static PlaybookSite select(PlaybookSite source, boolean browser) {
        Playbook book = source.playbook();
        if (book.common()) {
            return source;
        }
        var sections = book.sections().stream().filter(section -> section.key().startsWith("browser-") == browser).toList();
        return new PlaybookSite(new Playbook(book.site(), book.title(), book.domains(), book.connector(), sections), source.files());
    }
}
