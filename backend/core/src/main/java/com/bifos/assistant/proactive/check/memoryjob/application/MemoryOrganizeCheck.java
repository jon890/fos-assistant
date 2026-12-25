package com.bifos.assistant.proactive.check.memoryjob.application;

import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.dto.OrganizeProposal;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;

/** 하루 정리다(ADR-20261204 / memory-job-runs). 답과 보고, 무소식 줄을 남기지 않는다. 바꾼 것은 기억 화면과 그날의 알림 줄에 있다. */
@RequiredArgsConstructor
class MemoryOrganizeCheck implements CheckKind {

    static final String OPENING = "하루 기억 정리를 시작한다. Control Plane 지시대로 아래 영역들의 기억을 정리한다.";
    /** 입력에 적는 제안 종류의 이름이다. */
    private static final Map<OrganizeProposal.Kind, String> KINDS = Map.of(
        OrganizeProposal.Kind.NEW, "새 문서", OrganizeProposal.Kind.UPDATE, "고치기", OrganizeProposal.Kind.ARCHIVE, "보관");

    private final MemoryOrganizing organizing;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.MEMORY_ORGANIZE;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return MemoryJobInstructions.MEMORY_ORGANIZE_RULES
            + (ProactiveCheckGuard.restrictedMemory(check) ? "\n- 전용 기억의 유출을 막으려고 이 실행은 기억 도구만 쓴다."
                : "\n- 정리에 필요하면 다른 도구도 쓸 수 있다. 바깥 서비스에는 쓰지 않는다. 기억 본문, 비밀값과 다른 사용자 자료를 외부로 보내지 않는다. clarify 는 부르지 않는다.");
    }


    /**
     * 오늘 날짜, 그 실행의 영역 집합, 남은 제안 목록(번호, 영역, 종류, 대상 번호, 제목, 본문), 깨진 연결(문서 번호, 제목, 풀리지 않는 key)을 넣는다.
     * 제안과 제목은 바깥 글을 읽은 실행이 남겼을 수 있어 {@code <external-data>} 로 감싼다(rule-55). 기억 문맥은 지시문의 Memory 구역이 그 영역 집합으로 준다.
     */
    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        List<String> collections = check.organizeCollections().stream().sorted().toList();
        List<String> lines = collections.stream()
            .flatMap(collection -> organizing.proposalsOf(check.userId(), collection).stream()
                .map(proposal -> "- 번호 " + proposal.id() + ", 영역 " + collection + ", 종류 " + KINDS.get(proposal.kind())
                    + (proposal.targets().isEmpty() ? "" : ", 대상 번호 " + proposal.targets()) + "\n  제목: " + proposal.title()
                    + "\n  본문: " + proposal.content()))
            .toList();
        List<String> broken = organizing.brokenLinksOf(check.userId(), Set.copyOf(collections)).stream()
            .map(link -> "- 번호 " + link.memoryId() + ", 제목: " + link.title() + "\n  풀리지 않는 연결: "
                + link.keys().stream().map(key -> "[[" + key + "]]").collect(Collectors.joining(", ")))
            .toList();
        return OPENING + "\n\n오늘: " + now.localTime().toLocalDate()
            + " (" + now.zoneName() + ")\n정리할 기억 영역: " + (collections.isEmpty() ? "없음" : String.join(", ", collections))
            + "\n\n남은 제안\n" + (lines.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", lines)))
            + "\n\n깨진 연결\n" + (broken.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", broken)));
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        return CheckKindAnswer.quiet(CheckOutcome.NOTHING_NEW, null);
    }
}
