package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.InstructionChange;
import com.bifos.assistant.instruction.domain.InstructionId;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** 이미지에 실린 변경 파일({@code instructions/changes/<열쇠>/<모양 번호>.md})을 읽는다. 쓰는 때와 규칙은 {@code db/instructions/README.md} 가 갖는다. */
@Component
public class InstructionChanges {

    private static final String LOCATION = "classpath*:instructions/changes/*/*.md";


    /**
     * 모든 변경 파일이다.
     *
     * @throws IllegalStateException 파일의 자리가 머리의 열쇠와 모양 번호와 다를 때
     */
    Map<InstructionId, InstructionChange> read() {
        Map<InstructionId, InstructionChange> changes = new TreeMap<>();
        for (Resource resource : InstructionCopies.resources(LOCATION)) {
            InstructionChange change = InstructionChange.parse(InstructionCopies.text(resource));
            InstructionId id = change.id();
            if (!resource.getDescription().contains("/" + id.key() + "/" + id.contract() + ".md")) {
                throw new IllegalStateException("지시문 변경 파일의 자리가 머리와 다르다: " + id);
            }
            changes.put(id, change);
        }
        return changes;
    }
}
