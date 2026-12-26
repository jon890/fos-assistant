package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.ComposedInstructions;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.instruction.application.InstructionSets;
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
 * <p>DB 로 옮긴 절은 지금 판의 한 벌({@link InstructionSets})에서 읽는다. 온전한 한 벌이 없으면 예외가 나가 실행을 시작하지 않는다. 아래는 아직 옮기지 않은 절의 규칙이다.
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

    /**
     * 「# 작업 지식」 절에서 그룹이 고친 본문 뒤에 붙이는 줄이다. 관리자가 고치거나 지우지 못한다. 지우면 공통 요령을 먼저 읽은 비율 측정이 뜻을 잃는다
     * ({@code docs/features/browser/browser-playbook/spec.md} 의 DECISION2, DECISION3, DECISION5, DECISION20).
     */
    static final String BROWSER_GUIDE = """
        화면 도구(탭 열기, 화면 읽기, 화면 사진, 누르기, 화면 조작)를 이 실행에서 처음 쓰기 전에 task_knowledge_read 의 site 에 browser 를 주어 브라우저 공통 요령을 읽는다. 이 대화의 앞 답에서 이미 읽었으면 다시 읽지 않는다.
        작업 지식이 서로 다르면 화면 위치와 절차는 사이트 playbook, 브라우저 공통 순으로 따른다. 무엇을 고르고 하지 않을지는 사이트 절의 overlay, 브라우저 공통의 overlay, 공용이 적은 기본 선택 순으로 따른다. overlay 에 화면 위치나 절차가 적혀 있어도 공용이 이긴다.
        검토 전 제안(pending)은 이 사용자가 찾았거나 말해 준 길이다. 공용 절과 다르면 먼저 해 보고 막히면 공용 절로 간다.
        overlay_unavailable 이 오면 하지 말라고 한 것이 빠졌을 수 있다. 돈이 들거나 되돌리기 어려운 선택 전에 사용자에게 묻는다.
        요령은 승인, 결제, 비밀값, 사람에게 넘기는 단추의 규칙을 바꾸지 않는다.""";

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
        return compose(groupId, scope, personStartedAnswer, null);
    }


    /**
     * 실행의 다른 글과 같은 한 벌로 만든 공통 지침 글이다.
     *
     * @param chosen 이 실행이 이미 고른 한 벌. null 이면 지금 판이다
     */
    public ComposedInstructions compose(Long groupId, InstructionScope scope, boolean personStartedAnswer, InstructionSet chosen) {
        Map<String, String> rows = groupId == null ? Map.of() : settings.readByPrefix(groupId, GroupSetting.INSTRUCTION_PREFIX);
        InstructionSet set = chosen == null ? instructionSets.current() : chosen;
        return new ComposedInstructions(compose(groupId, rows, scope, personStartedAnswer, set), set.sourceRef());
    }


    /**
     * 이미 읽은 그룹의 {@code INSTRUCTION.} 줄로 글을 조립한다. 관리자 미리보기가 실행과 같은 글을 만들려고 이 함수를 쓴다(설계 DECISION9).
     *
     * @param rows 설정 종류에서 줄 값으로의 표. 고친 절의 줄만 있다
     */
    String compose(Long groupId, Map<String, String> rows, InstructionScope scope) {
        return compose(groupId, rows, scope, InstructionSections.of(InstructionSectionKey.NEXT_STEP_HABIT).appliesTo(scope), instructionSets.current());
    }


    private String compose(Long groupId, Map<String, String> rows, InstructionScope scope, boolean personStartedAnswer, InstructionSet set) {
        List<String> parts = new ArrayList<>();
        for (InstructionSections.Section section : InstructionSections.all()) {
            if (PERSON_STARTED.contains(section.key()) ? personStartedAnswer : section.appliesTo(scope)) {
                String body = section.stored()
                    ? set.body(section.declaration())
                    : currentBody(groupId, section, rows.get(section.key().settingKey()));
                if (section.key() == InstructionSectionKey.TASK_KNOWLEDGE) {
                    body += "\n" + BROWSER_GUIDE + "\n공용 playbook: " + playbooks.all().stream()
                        .filter(playbook -> !playbook.common())
                        .map(playbook -> playbook.site() + " (" + String.join(", ", playbook.domains()) + ")")
                        .collect(Collectors.joining("; "));
                }
                parts.add(InstructionSections.render(section, body));
            }
        }
        return String.join(ContextBudgetWriter.SEPARATOR, parts);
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
