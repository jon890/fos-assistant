package com.bifos.assistant.worktree.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 보드 대기 항목의 이어 하기 대표 멈춤 열쇠를 묻는 자리다. 이어 하기의 판정과 「다시 시킴」 표시는 작업 트리보다 위인 맡길 일 목록({@code taskcatalog})이 갖고
 * 구현한다(docs/features/agent/task-catalog/design.md 의 「맡길 일 탭 없애기(PR7, PR8, PR9)」, 설계 DECISION20).
 */
public interface ResumableStops {

    /**
     * 항목마다 이어 하기 대표 멈춤 열쇠다. 항목의 열쇠가 든 열린 멈춘 일이 없으면 그 항목은 없다.
     *
     * @param since 이때부터 멈춘 일을 모은다. 항목들 가운데 가장 이른 멈춤 시각에서 하루 앞이다
     * @param stopKeysByItem 보드 항목 열쇠마다 그 항목이 담는 멈춤 열쇠(action:, ask:, question:)
     */
    Map<String, String> leads(CurrentUser user, Instant since, Map<String, Set<String>> stopKeysByItem);
}
