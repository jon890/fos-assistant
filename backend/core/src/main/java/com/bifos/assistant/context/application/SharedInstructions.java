package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.ComposedInstructions;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.context.application.dto.InstructionUse;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.user.domain.GroupSetting;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 모든 실행에 넣는 공통 지침을 그룹마다 정한다({@code docs/features/admin/shared-instructions/design.md}).
 *
 * <p>DB 로 옮긴 절은 지금 판의 한 벌({@link InstructionSets})에서 읽는다. 온전한 한 벌이 없으면 예외가 나가 실행을 시작하지 않는다. 지금은 모든 절이 그렇다. 아래는 그룹마다 고치는 절의 규칙이고 해당하는 절이 없다.
 *
 * <p>절마다 그룹이 고친 글이 있으면 그 글을, 없으면 코드의 기본값을 쓴다. 고친 절은 {@code group_setting} 의 {@code INSTRUCTION.<열쇠>} 줄이다.
 * 실행을 조립할 때마다 DB 에서 읽고 캐시를 두지 않는다(설계 DECISION3). 줄이 없는 그룹의 글은 기본값 상수를 이어 붙인 글과 글자까지 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SharedInstructions {

    /** 범위로 정하지 않고 사람이 시작한 일의 답에만 넣는 절이다. */
    private static final Set<InstructionSectionKey> PERSON_STARTED = Set.of(InstructionSectionKey.LINKED_RECORDS, InstructionSectionKey.NEXT_STEP_HABIT);

    private final GroupSettingStore settings;
    private final ServicePlaybooks playbooks;
    private final InstructionSets instructionSets;


    /**
     * 그 그룹의 실행에 넣을 공통 지침 글이다. 범위에 드는 절을 절 목록의 순서대로 빈 줄 하나를 사이에 두고 이어 붙인다.
     *
     * <p>읽지 못한 줄은 그 절만 기본값으로 조립하고 경고를 남긴다. 실행을 멈추면 그 그룹의 모든 대화가 멈추고, 보호 문장은 기본값에 있다(설계 DECISION4).
     *
     * <p>「딸린 기록 맞추기」 와 「이어서 할 일」 절은 범위만으로 정할 수 없어 부르는 쪽이 정한다. 사람이 맡긴 일이 질문을 올리면 그 결과 답은 {@code PROACTIVE} 범위로 돌고, 예약 작업에서
     * 이어진 로그인 뒤 답은 {@code CONVERSATION} 범위로 돈다({@code docs/features/proactive/next-step-habit/design.md} 의 「맡긴 일의 결과 답」).
     *
     * @param groupId 요청자의 그룹. null 이면 줄을 읽지 않고 모든 절이 기본값이다
     * @param personStartedAnswer 사람이 시작한 일의 대화 답이나 결과 답인가
     */
    public ComposedInstructions compose(Long groupId, InstructionScope scope, boolean personStartedAnswer) {
        return compose(groupId, scope, personStartedAnswer, personStartedAnswer, null);
    }


    /**
     * 실행의 다른 글과 같은 한 벌로 만든 공통 지침 글이다.
     *
     * @param accountGuide 기억 절에 계좌를 저장하고 찾는 문장을 넣는가. 사용자의 글 없이 맡긴 일의 결과를 전하는 답이면 거짓이다
     * @param chosen 이 실행이 이미 고른 한 벌. null 이면 지금 판이다
     */
    public ComposedInstructions compose(Long groupId, InstructionScope scope, boolean personStartedAnswer, boolean accountGuide, InstructionSet chosen) {
        return compose(groupId, scope, personStartedAnswer, accountGuide, chosen, true);
    }


    /**
     * 공용 playbook 의 사이트 목록을 넣을지 고르는 조립이다.
     *
     * @param listPlaybooks 「작업 지식」 절 끝에 사이트 목록을 붙이는가. 사용자가 연결하지 않은 사이트도 드는 목록이라, 연결한 서비스만 말해야 하는 아침 브리핑은 거짓이다
     */
    public ComposedInstructions compose(
        Long groupId, InstructionScope scope, boolean personStartedAnswer, boolean accountGuide, InstructionSet chosen, boolean listPlaybooks) {
        Map<String, String> rows = groupId == null ? Map.of() : settings.readByPrefix(groupId, GroupSetting.INSTRUCTION_PREFIX);
        InstructionSet set = chosen == null ? instructionSets.current() : chosen;
        return new ComposedInstructions(compose(groupId, rows, scope, personStartedAnswer, accountGuide, set, listPlaybooks), set);
    }


    /** 관리자 화면에 보일, 그 지시문을 쓰는 실행과 고칠 때의 경고, 짝인 품질 묶음이다. 공통 지침 절이 아니면 선언이 적은 이름만 있다. */
    public InstructionUse useOf(InstructionDeclaration declaration) {
        return InstructionSections.all().stream().filter(section -> declaration.equals(section.declaration())).findFirst()
            .map(section -> new InstructionUse(usedBy(section.scopeList()), section.warning(), section.qualityBundles()))
            .orElseGet(() -> new InstructionUse(declaration.usedBy(), null, List.of()));
    }


    private static String usedBy(List<InstructionScope> scopes) {
        return scopes.size() == InstructionScope.values().length ? "모든 실행" : scopes.stream().map(scope -> switch (scope) {
            case CONVERSATION -> "대화 실행";
            case SCHEDULED -> "예약 작업 실행";
            case PROACTIVE -> "먼저 살펴보기 실행";
        }).collect(Collectors.joining(", "));
    }


    /**
     * 이미 읽은 그룹의 {@code INSTRUCTION.} 줄로 글을 조립한다. 관리자 미리보기가 실행과 같은 글을 만들려고 이 함수를 쓴다(설계 DECISION9).
     *
     * @param rows 설정 종류에서 줄 값으로의 표. 고친 절의 줄만 있다
     */
    String compose(Long groupId, Map<String, String> rows, InstructionScope scope) {
        boolean personStartedAnswer = InstructionSections.of(InstructionSectionKey.NEXT_STEP_HABIT).appliesTo(scope);
        return compose(groupId, rows, scope, personStartedAnswer, personStartedAnswer, instructionSets.current(), true);
    }


    private String compose(Long groupId, Map<String, String> rows, InstructionScope scope, boolean personStartedAnswer, boolean accountGuide,
        InstructionSet set, boolean listPlaybooks) {
        List<String> parts = new ArrayList<>();
        for (InstructionSections.Section section : InstructionSections.all()) {
            if (PERSON_STARTED.contains(section.key()) ? personStartedAnswer : section.appliesTo(scope)) {
                String body = section.key() == InstructionSectionKey.MEMORY ? memoryBody(set, personStartedAnswer && accountGuide && scope.conversation()) : section.stored()
                    ? set.body(section.declaration())
                    : currentBody(groupId, section, rows.get(section.key().settingKey()));
                if (section.key() == InstructionSectionKey.TASK_KNOWLEDGE) {
                    body += "\n" + set.body(InstructionCatalog.BROWSER_GUIDE);
                    if (listPlaybooks) {
                        body += "\n공용 playbook: " + playbooks.all().stream()
                            .filter(playbook -> !playbook.common())
                            .map(playbook -> playbook.site() + " (" + String.join(", ", playbook.domains()) + ")")
                            .collect(Collectors.joining("; "));
                    }
                }
                parts.add(InstructionSections.render(section, body));
            }
        }
        return String.join(ContextBudgetWriter.SEPARATOR, parts);
    }


    /** 계좌 도구를 말하는 문장은 그 도구가 받는 실행에만 넣는다. 맡긴 실행, 예약 실행, 맡긴 일의 결과를 전하는 답은 쓰지 못할 도구를 가리키는 글을 받지 않는다. */
    private static String memoryBody(InstructionSet set, boolean accountGuide) {
        String common = set.part(InstructionCatalog.MEMORY, "common");
        return accountGuide ? common + "\n" + set.part(InstructionCatalog.MEMORY, "account") : common;
    }


    private static String currentBody(Long groupId, InstructionSections.Section section, String raw) {
        if (raw == null) {
            return section.defaultBody();
        }
        InstructionRows.BodyRead read = InstructionRows.readBody(raw);
        if (!read.readable()) {
            log.warn("shared instruction unreadable, using default groupId={} section={}", groupId, section.key());
            return section.defaultBody();
        }
        return read.body() == null ? section.defaultBody() : read.body();
    }
}
