package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.user.domain.GroupSetting;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 모든 실행에 넣는 공통 지침을 그룹마다 정한다({@code docs/features/admin/shared-instructions/design.md}).
 *
 * <p>절마다 그룹이 고친 글이 있으면 그 글을, 없으면 코드의 기본값을 쓴다. 고친 절은 {@code group_setting} 의 {@code INSTRUCTION.<열쇠>} 줄이다.
 * 실행을 조립할 때마다 DB 에서 읽고 캐시를 두지 않는다(설계 DECISION3). 줄이 없는 그룹의 글은 기본값 상수를 이어 붙인 글과 글자까지 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SharedInstructions {

    private final GroupSettingStore settings;
    private final ServicePlaybooks playbooks;


    /**
     * 그 그룹의 실행에 넣을 공통 지침 글이다. 범위에 드는 절을 절 목록의 순서대로 빈 줄 하나를 사이에 두고 이어 붙인다.
     *
     * <p>읽지 못한 줄은 그 절만 기본값으로 조립하고 경고를 남긴다. 실행을 멈추면 그 그룹의 모든 대화가 멈추고, 보호 문장은 기본값에 있다(설계 DECISION4).
     *
     * @param groupId 요청자의 그룹. null 이면 줄을 읽지 않고 모든 절이 기본값이다
     */
    public String compose(Long groupId, InstructionScope scope) {
        Map<String, String> rows = groupId == null ? Map.of() : settings.readByPrefix(groupId, GroupSetting.INSTRUCTION_PREFIX);
        return compose(groupId, rows, scope);
    }


    /**
     * 이미 읽은 그룹의 {@code INSTRUCTION.} 줄로 글을 조립한다. 관리자 미리보기가 실행과 같은 글을 만들려고 이 함수를 쓴다(설계 DECISION9).
     *
     * @param rows 설정 종류에서 줄 값으로의 표. 고친 절의 줄만 있다
     */
    String compose(Long groupId, Map<String, String> rows, InstructionScope scope) {
        List<String> parts = new ArrayList<>();
        for (InstructionSections.Section section : InstructionSections.all()) {
            if (section.appliesTo(scope)) {
                String body = currentBody(groupId, section, rows.get(section.key().settingKey()));
                if (section.key() == InstructionSectionKey.TASK_KNOWLEDGE) {
                    body += "\n공용 playbook: " + playbooks.all().stream()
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
