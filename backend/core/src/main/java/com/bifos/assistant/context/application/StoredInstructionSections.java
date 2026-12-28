package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.DefaultChangeAction;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.context.application.dto.SharedInstructionState;
import com.bifos.assistant.context.application.dto.SharedInstructionVersion;
import com.bifos.assistant.instruction.application.InstructionDocuments;
import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 글을 DB 로 옮긴 절을 지금의 공통 지침 화면 모양으로 읽고 쓴다. 글은 설치에 하나이고 그룹마다 다르지 않다.
 *
 * <p>이 화면에는 바뀐 보호 문장을 확인하는 자리가 없어, 보호 문장을 바꾸는 저장은 거절된다.
 *
 * <p>옮긴 절에는 코드의 기본값이 없다. 화면이 새 모양으로 바뀔 때까지 "기본값" 자리에는 그 글의 첫 버전을 보이고, 기본값으로 되돌리기는 첫 버전으로 되돌리기다.
 */
@Component
@RequiredArgsConstructor
class StoredInstructionSections {

    private final InstructionDocuments documents;
    private final UserDisplayNameService names;


    SharedInstructionSection view(InstructionSections.Section section, boolean withVersions) {
        List<InstructionVersion> versions = documents.history(section.declaration()).versions();
        // 설치 전체에 하나인 글이라 다른 그룹의 관리자가 저장했을 수 있다. 이름만 꺼낸다
        Map<Long, String> people = names.namesOf(versions.stream().map(InstructionVersion::savedBy).filter(Objects::nonNull).distinct().toList());
        InstructionVersion now = versions.getFirst();
        String first = versions.getLast().body();
        return new SharedInstructionSection(
            section.key(),
            section.title(),
            section.scopeList(),
            section.warning(),
            now.body(),
            first,
            now.body().equals(first) ? SharedInstructionState.DEFAULT : SharedInstructionState.MODIFIED,
            now.revision(),
            null,
            nameOf(now, people),
            now.savedAt(),
            deployReason(now),
            section.qualityBundles(),
            section.stored(),
            withVersions ? versions.stream().map(version -> view(version, people)).toList() : List.of());
    }


    void save(InstructionSections.Section section, String body, long revision, Long userId) {
        documents.save(section.declaration(), body, revision, userId, InstructionConfirmation.NONE);
    }


    void restore(InstructionSections.Section section, long toRevision, long revision, Long userId) {
        documents.restore(section.declaration(), toRevision, revision, userId, InstructionConfirmation.NONE);
    }


    /** {@code ADOPT} 는 첫 버전으로 되돌린다. {@code KEEP} 은 옮길 기준이 없어 아무것도 하지 않는다. */
    void changeDefault(InstructionSections.Section section, DefaultChangeAction action, long revision, Long userId) {
        if (action == DefaultChangeAction.ADOPT) {
            restore(section, documents.history(section.declaration()).versions().getLast().revision(), revision, userId);
        }
    }


    private static SharedInstructionVersion view(InstructionVersion version, Map<Long, String> people) {
        return new SharedInstructionVersion(
            version.revision(),
            version.body(),
            version.savedBy(),
            nameOf(version, people),
            version.savedAt(),
            version.restoredFrom() == null ? null : version.restoredFrom().longValue(),
            deployReason(version));
    }


    /** 화면의 까닭 칸은 사람이 아닌 쓰기에만 쓴다. 되돌리기는 되돌린 버전 칸이 보인다. */
    private static String deployReason(InstructionVersion version) {
        if (InstructionReason.SEED.equals(version.reason())) {
            return InstructionReason.SEED;
        }
        return version.reason().startsWith(InstructionReason.CHANGE) ? InstructionReason.CHANGE : null;
    }


    private static String nameOf(InstructionVersion version, Map<Long, String> people) {
        return version.savedBy() == null ? null : people.get(version.savedBy());
    }
}
