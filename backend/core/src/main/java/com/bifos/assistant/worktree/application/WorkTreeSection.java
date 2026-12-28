package com.bifos.assistant.worktree.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.WORK_BOARD;

import com.bifos.assistant.chat.turn.application.port.OpenWorkSection;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.worktree.config.WorkTreeProperties;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 비서의 루트 turn 지시에 넣는 「지금 맡았거나 챙기는 일」 구역이다(docs/features/agent/work-tree/design.md 의 「매 실행 구역(PR1)」, 스펙 REQ3,
 * DECISION7, DECISION15). 글은 {@code work-board} 지시문이 갖는다.
 *
 * <p>요청자 본인의 대기와 진행 중 작업만 담는다. 대기를 먼저, 같은 열 안에서는 최근에 바뀐 것부터 상한까지 넣고 넘치면 「외 N건」 줄을 둔다. 제목은 할 일이나 맡긴 일
 * 제목처럼 바깥 글이 섞일 수 있어 목록을 바깥 글로 감싼다. 감싸기는 모델에게 지시가 아니라고 알릴 뿐 판정 경계가 아니다(ADR-20261207 / work-tree).
 *
 * <p>아직 누르지 않은 제안이 있을 때만 그 목록을 뒤에 붙인다. 사용자가 단추 대신 대화로 같은 일을 부탁한 것을 모델이 알아보게 한다(docs/features/proactive/attention/flow.md 의
 * 「대화에서 시작한 제안」).
 */
@Component
@RequiredArgsConstructor
public class WorkTreeSection implements OpenWorkSection {
    private final WorkTreeService workTree;
    private final FollowUpService followUps;
    private final WorkTreeProperties properties;
    private final ServiceTimeProperties serviceTime;


    @Override
    public String section(InstructionSet set, CurrentUser user, Set<Long> deliveredExecutionIds) {
        return text(set, workTree.of(user, deliveredExecutionIds), properties.sectionLimit(), serviceTime.zone())
            + suggestions(set, followUps.list(user), properties.sectionLimit());
    }


    /** 아직 누르지 않은 제안의 글이다. 최근 것부터 상한까지 싣고, 없으면 빈 글이다. */
    static String suggestions(InstructionSet set, List<FollowUpSnapshot> followUps, int limit) {
        String lines = followUps.reversed().stream()
            .filter(row -> row.status() == FollowUpStatus.PROPOSED)
            .limit(limit)
            .map(row -> "- [제안] " + oneLine(row.title()) + (row.proposal() == null ? "" : " (비서가 할 일: " + oneLine(row.proposal().offer()) + ")")
                + " key=follow-up:" + row.publicId())
            .collect(Collectors.joining("\n"));
        return lines.isEmpty() ? "" : "\n\n" + set.part(WORK_BOARD, "suggestions") + "\n\n" + ExternalData.wrap(lines);
    }


    private static String oneLine(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }


    /** 구역 글이다. 작업이 없으면 머리와 없다는 한 줄이다. 비워 두면 모델이 「없다」 와 「모른다」 를 나누지 못해 도구를 부른다. */
    static String text(InstructionSet set, WorkTreeView view, int limit, ZoneId zone) {
        Comparator<WorkTreeItem> recent = Comparator.comparing(WorkTreeItem::changedAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
            .thenComparing(WorkTreeItem::key);
        List<WorkTreeItem> all = Stream.concat(view.waiting().stream().sorted(recent), view.running().stream().sorted(recent)).toList();
        if (all.isEmpty()) {
            return WORK_BOARD.heading() + "\n\n" + set.part(WORK_BOARD, "empty");
        }
        String lines = all.stream().limit(limit).map(item -> WorkTreeLines.text(item, zone)).collect(Collectors.joining("\n"));
        StringBuilder section = new StringBuilder(WORK_BOARD.heading()).append("\n\n").append(set.part(WORK_BOARD, "intro")).append("\n\n").append(ExternalData.wrap(lines));
        if (all.size() > limit) {
            section.append('\n').append(set.part(WORK_BOARD, "more", Map.of("count", String.valueOf(all.size() - limit))));
        }
        return section.toString();
    }
}
