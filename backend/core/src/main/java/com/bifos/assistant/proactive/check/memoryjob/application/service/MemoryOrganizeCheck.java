package com.bifos.assistant.proactive.check.memoryjob.application.service;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.dto.OrganizeDocument;
import com.bifos.assistant.memory.application.dto.OrganizeProposal;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.memoryjob.application.dto.OrganizeRemainder;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;

/** 하루 정리다(ADR-20261204 / memory-job-runs). 답과 보고, 무소식 줄을 남기지 않는다. 바꾼 것은 기억 화면과 그날의 알림 줄에 있다. */
@RequiredArgsConstructor
class MemoryOrganizeCheck implements CheckKind {

    /** 입력에 적는 제안 종류의 이름이다. */
    private static final Map<OrganizeProposal.Kind, String> KINDS = Map.of(
        OrganizeProposal.Kind.NEW, "새 문서", OrganizeProposal.Kind.UPDATE, "고치기", OrganizeProposal.Kind.ARCHIVE, "보관");

    /** 문서 목록 하나에 싣는 수다. 도구 호출 상한 40번으로 다 볼 수 있는 양이고, 제목이 길어도 입력이 끝없이 늘지 않게 막는다. */
    static final int MAX_LISTED = 200;

    private final InstructionSet set;
    private final MemoryOrganizing organizing;
    private final MemoryOrganizeProgress progress;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.MEMORY_ORGANIZE;
    }


    @Override
    public InstructionSet instructionSet() {
        return set;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return set.part(InstructionCatalog.MEMORY_ORGANIZE, "rules");
    }


    /**
     * 오늘 날짜, 그 실행의 영역 집합, 아직 보지 않은 문서와 끝내지 못한 앞 실행이 본 문서(번호, 영역, 제목, 요약), 남은 제안 목록(번호, 영역, 종류, 대상 번호, 제목, 본문), 깨진
     * 연결(문서 번호, 제목, 풀리지 않는 key)을 넣는다.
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
        OrganizeRemainder documents = progress.before(check);
        return set.part(InstructionCatalog.MEMORY_ORGANIZE, "opening") + "\n\n오늘: " + now.localTime().toLocalDate()
            + " (" + now.zoneName() + ")\n정리할 기억 영역: " + (collections.isEmpty() ? "없음" : String.join(", ", collections))
            + "\n\n아직 보지 않은 문서 " + listed(documents.unread())
            + "\n\n앞 실행이 본 문서 " + listed(documents.read())
            + "\n\n남은 제안\n" + (lines.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", lines)))
            + "\n\n깨진 연결\n" + (broken.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", broken)));
    }


    /** 문맥의 기억 색인은 글자 수 상한에 걸려 제목이 빠질 수 있어 번호와 제목, 요약을 {@link #MAX_LISTED} 개까지 준다. 넘는 수는 따로 알린다. */
    private static String listed(List<OrganizeDocument> documents) {
        return documents.size() + "개\n" + (documents.isEmpty() ? "없음" : ExternalData.wrap(documents.stream()
            .limit(MAX_LISTED)
            .map(document -> "- 번호 " + document.memoryId() + ", 영역 " + document.collection() + ", 제목: " + document.title() + summaryOf(document))
            .collect(Collectors.joining("\n"))))
            + (documents.size() > MAX_LISTED
                ? "\n목록에 싣지 못한 문서가 " + (documents.size() - MAX_LISTED) + "개 더 있다. memory_search 로 찾는다"
                : "");
    }


    /** 모델이 본문을 읽을 문서를 요약으로 고르게 한다. 한 줄에 문서 하나만 있게 줄바꿈을 없앤다. */
    private static String summaryOf(OrganizeDocument document) {
        return document.summary().isBlank() ? "" : ", 요약: " + document.summary().replaceAll("\\s+", " ").strip();
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        return CheckKindAnswer.quiet(CheckOutcome.NOTHING_NEW, null);
    }
}
