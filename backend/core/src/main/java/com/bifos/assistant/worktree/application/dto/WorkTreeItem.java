package com.bifos.assistant.worktree.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.chat.artifact.application.dto.MessageFile;
import com.bifos.assistant.finishedwork.application.dto.ChatPlace;
import com.bifos.assistant.worktree.domain.type.WorkTreeColumn;
import com.bifos.assistant.worktree.domain.type.WorkTreeKind;
import java.time.Instant;
import java.util.List;

/**
 * 대기나 진행 중인 작업 하나다. 열쇠는 완료한 일 줄과 같은 규칙이라 대기에서 완료로 옮겨 가도 같다(docs/features/agent/work-tree/design.md 의 「작업 하나의 모양」).
 *
 * @param key {@code task:<번호>}, {@code work:<번호>}, {@code follow-up:<공개 번호>}, {@code approval:<공개 번호>},
 * {@code approvals:<첫 줄 공개 번호>}, {@code handoff:<공개 번호>}, {@code ask:<메시지 번호>}
 * @param title 제목. 맡긴 일 카드는 카드 응답의 {@code title} 이나 {@code workTitle} 이고 없으면 null 이라 화면이 카드 머리 함수로 만든다
 * @param agent 맡은 에이전트. {@code TASK} 만 찬다
 * @param changedAt 최근에 바뀐 시각. 열 안 순서에 쓴다
 * @param chat 「대화에서 보기」 갈 곳. 기본 대화 밖이거나 지운 대화면 null
 * @param elsewhere 기본 대화가 아닌 살아 있는 대화(점검 대화, 보관함 대화)의 작업이다. 화면은 단추 대신 다른 대화 줄 안내를 보인다
 * @param ended 맡긴 일 카드가 끝났다(끝남, 실패). 확인하지 않은 실행하지 못한 승인이 남아 대기에 있다. 다시 시도 글이 끝난 일을 새로 맡기는 글이 된다
 * @param files 결과물 파일. 대기와 진행 중에는 늘 비어 있다
 */
public record WorkTreeItem(
    String key,
    WorkTreeKind kind,
    WorkTreeColumn column,
    String title,
    AgentLabel agent,
    Instant changedAt,
    WorkTreeNow now,
    List<WorkTreeStep> steps,
    ChatPlace chat,
    boolean elsewhere,
    boolean ended,
    List<MessageFile> files) {

    public WorkTreeItem {
        steps = List.copyOf(steps);
        files = files == null ? List.of() : List.copyOf(files);
    }
}
