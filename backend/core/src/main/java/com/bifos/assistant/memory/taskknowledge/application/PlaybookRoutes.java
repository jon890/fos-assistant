package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 합성 문항은 새 대화 하나를 쓴다. 그 대화의 하위 실행도 서버가 고른 공용 파일만 읽는다. */
@Component
@RequiredArgsConstructor
public class PlaybookRoutes {
    /** 마지막 선택 방식의 절 key 끝이다 */
    public static final String CHOICE = "-choice";

    private final ServicePlaybooks playbooks;
    private final Map<Scope, PlaybookSite> evaluations = new ConcurrentHashMap<>();


    private record Scope(Long userId, Long conversationId) {
    }


    public Optional<PlaybookSite> evaluation(Long userId, Long conversationId) {
        return Optional.ofNullable(evaluations.get(new Scope(userId, conversationId)));
    }


    public void withBrowser(Long userId, Long conversationId, String site, Runnable work) {
        withBrowser(userId, conversationId, site, false, work);
    }


    public void withBrowser(Long userId, Long conversationId, String site, boolean lastChoice, Runnable work) {
        PlaybookSite snapshot = evaluationBook(site, lastChoice);
        if (snapshot.playbook().sections().isEmpty() || snapshot.playbook().common()) {
            throw new IllegalStateException("범용 구매 요령을 배정할 수 없습니다.");
        }
        assigned(new Scope(userId, conversationId), snapshot, site, lastChoice, work);
    }


    /** 사이트 요령이 없는 합성 평가에는 공통 브라우저 요령만 배정한다. 어느 사이트의 요령을 청해도 공통 요령을 읽는다. */
    public void withCommon(Long userId, Long conversationId, Runnable work) {
        assigned(new Scope(userId, conversationId), evaluationBook(PlaybookFormat.COMMON, false), PlaybookFormat.COMMON, false, work);
    }


    private void assigned(Scope scope, PlaybookSite snapshot, String site, boolean lastChoice, Runnable work) {
        if (evaluations.putIfAbsent(scope, snapshot) != null) {
            throw new IllegalStateException("이미 요령을 배정한 평가 대화입니다.");
        }
        try {
            work.run();
            if (!versions(snapshot).equals(versions(evaluationBook(site, lastChoice)))) {
                throw new IllegalStateException("평가 중 공용 요령이 바뀌었습니다.");
            }
        } finally {
            evaluations.remove(scope, snapshot);
        }
    }


    private PlaybookSite evaluationBook(String site, boolean lastChoice) {
        return forIntake(browserSections(playbooks.findAvailable(site).orElseThrow()), lastChoice);
    }


    /** 목록에 남은 절이 쓰는 파일만 비교한다. 읽은 날짜는 파일 버전에 속하지 않는다. */
    public static List<String> versions(PlaybookSite selected) {
        return selected.playbook().sections().stream().map(Playbook.Section::file).distinct().sorted()
            .map(path -> path + "@" + selected.files().get(path).version()).toList();
    }


    /**
     * 브라우저 요령을 배포한 사이트에서는 절 목록과 직접 읽기가 같은 요령을 쓴다. 브라우저 요령이 없는 사이트는 연결 화면용 {@code summary} 절만 빼고 그대로
     * 준다. 비서에게 가는 글이 요약 절로 바뀌지 않게 하려는 것이다.
     */
    public static PlaybookSite ordinary(PlaybookSite source) {
        var book = source.playbook();
        if (book.common()) {
            return source;
        }
        if (!hasBrowserSections(book)) {
            return withSections(source, book.sections().stream().filter(section -> !PlaybookFormat.SUMMARY.equals(section.key())).toList());
        }
        return withSections(source, book.sections().stream().filter(section -> section.key().startsWith("browser-")
            || PlaybookFormat.TERMS.equals(section.key()) || PlaybookFormat.CHOICE_TERMS.equals(section.key())).toList());
    }


    /** 보통 실행에 보이는 그 사이트의 공용 원문이다. 읽기와 overlay, 제안의 저장이 같은 절을 본다. */
    public Optional<PlaybookSite> visible(String site, boolean lastChoice) {
        return playbooks.findAvailable(site).map(source -> forIntake(ordinary(source), lastChoice));
    }


    static boolean hasBrowserSections(Playbook book) {
        return book.sections().stream().anyMatch(section -> section.key().startsWith("browser-"));
    }


    /** 합성 평가에서는 범용 브라우저 절만 읽는다. */
    private static PlaybookSite browserSections(PlaybookSite source) {
        Playbook book = source.playbook();
        if (book.common()) {
            return source;
        }
        return withSections(source, book.sections().stream().filter(section -> section.key().startsWith("browser-")).toList());
    }


    /**
     * 마지막 선택 방식의 절을 접수 방식에 맞춘다. key 가 {@code -choice} 로 끝나는 절은 마지막 선택 방식으로 접수한 질문의 실행 트리 전체에 주고, 같은 이름의
     * 이전 절을 대신한다. 이전 방식으로 접수한 실행에는 {@code -choice} 절을 주지 않는다. overlay 는 끝을 뗀 key 로 남아 어느 쪽 절에도 붙는다. 신규 접수 전환 전에 새 안내가 일반 실행에 섞이지 않게 하려는 것이다
     * ({@code docs/features/connectors/purchase-flow/design.md} 의 「구현 크기와 배포 순서」). 공통 요령에도 같은 규칙을 쓴다.
     */
    public static PlaybookSite forIntake(PlaybookSite source, boolean lastChoice) {
        List<Playbook.Section> sections = source.playbook().sections();
        if (!lastChoice) {
            return withSections(source, sections.stream().filter(section -> !choice(section.key())).toList());
        }
        Set<String> replaced = sections.stream().map(Playbook.Section::key).filter(PlaybookRoutes::choice)
            .map(key -> key.substring(0, key.length() - CHOICE.length())).collect(Collectors.toSet());
        return withSections(source, sections.stream().filter(section -> !replaced.contains(section.key())).toList());
    }


    /** 마지막 선택 방식에만 주는 절이다 */
    public static boolean choice(String key) {
        return key.endsWith(CHOICE) && key.length() > CHOICE.length();
    }


    private static PlaybookSite withSections(PlaybookSite source, List<Playbook.Section> sections) {
        return new PlaybookSite(source.playbook().withSections(sections), source.files());
    }
}
