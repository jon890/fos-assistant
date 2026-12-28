package com.bifos.assistant.context.application.service;

import com.bifos.assistant.context.application.SharedInstructions;
import com.bifos.assistant.context.application.dto.InstructionUse;
import com.bifos.assistant.instruction.application.InstructionDocuments;
import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import com.bifos.assistant.instruction.application.dto.InstructionHistory;
import com.bifos.assistant.instruction.application.dto.InstructionShelf;
import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionGuard;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.admin.InstructionDetailView;
import com.bifos.assistant.shared.contract.admin.InstructionGuardView;
import com.bifos.assistant.shared.contract.admin.InstructionListView;
import com.bifos.assistant.shared.contract.admin.InstructionVersionView;
import com.bifos.assistant.shared.contract.admin.InstructionView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * 관리자가 모든 지시문을 한곳에서 읽고 고친다({@code docs/features/admin/shared-instructions/design.md} 의 「관리자 화면과 API」).
 *
 * <p>목록은 코드의 선언에서 나온다. 지시문을 DB 로 옮기며 선언을 더하면 여기에 저절로 나타난다. 글은 설치 전체에 하나라 어느 그룹의 관리자가 고쳐도 모든 그룹에 쓰인다.
 */
@Service
@RequiredArgsConstructor
public class InstructionLibrary {

    private final InstructionDocuments documents;
    private final SharedInstructions shared;
    private final UserDisplayNameService names;


    /** 모든 지시문의 지금 글이다. */
    public InstructionListView list(CurrentUser admin) {
        requireAdmin(admin);
        InstructionShelf shelf = documents.all();
        Map<Long, String> people = peopleOf(shelf.instructions().stream().map(InstructionHistory::latest));
        return new InstructionListView(shelf.edition(), shelf.instructions().stream().map(each -> view(each, people)).toList());
    }


    /** @throws ApiException 모르는 열쇠면 {@code SHARED_INSTRUCTION_UNKNOWN} */
    public InstructionDetailView read(CurrentUser admin, String key) {
        requireAdmin(admin);
        return detail(documents.declaration(key));
    }


    /** @throws ApiException {@link InstructionDocuments#save} 와 같다 */
    public InstructionDetailView save(CurrentUser admin, String key, String body, int revision, InstructionConfirmation confirmation) {
        requireAdmin(admin);
        InstructionDeclaration declaration = documents.declaration(key);
        return written(declaration, () -> documents.save(declaration, body, revision, admin.id(), confirmation));
    }


    /** @throws ApiException {@link InstructionDocuments#restore} 와 같다 */
    public InstructionDetailView restore(CurrentUser admin, String key, int toRevision, int revision, InstructionConfirmation confirmation) {
        requireAdmin(admin);
        InstructionDeclaration declaration = documents.declaration(key);
        return written(declaration, () -> documents.restore(declaration, toRevision, revision, admin.id(), confirmation));
    }


    private InstructionDetailView written(InstructionDeclaration declaration, Runnable write) {
        try {
            write.run();
        } catch (PessimisticLockingFailureException ex) {
            // 잠금을 기다리다 졌다. 다른 쓰기가 먼저 했으므로 다시 읽게 한다
            throw new ApiException(ErrorCode.SHARED_INSTRUCTION_CONFLICT, "instruction changed since it was read");
        }
        return detail(declaration);
    }


    private InstructionDetailView detail(InstructionDeclaration declaration) {
        InstructionHistory history = documents.history(declaration);
        Map<Long, String> people = peopleOf(history.versions().stream());
        List<InstructionGuard> changed = history.document().changedGuards();
        return new InstructionDetailView(
            view(history, people),
            history.document().lead().orElse(null),
            declaration.parts().stream().sorted().toList(),
            declaration.slots().stream().sorted().toList(),
            declaration.names().stream().sorted().toList(),
            history.document().guards().stream().map(guard -> new InstructionGuardView(guard.text(), guard.keeps(), changed.contains(guard))).toList(),
            history.versions().stream().map(version -> new InstructionVersionView(version.revision(), version.body(), nameOf(version, people), version.savedAt(),
                InstructionReason.kind(version.reason()), version.restoredFrom())).toList());
    }


    private InstructionView view(InstructionHistory history, Map<Long, String> people) {
        InstructionDeclaration declaration = history.declaration();
        InstructionUse use = shared.useOf(declaration);
        InstructionVersion latest = history.latest();
        return new InstructionView(
            declaration.id().key(), declaration.kind(), declaration.title(), use.usedBy(), use.warning(),
            latest.body(), latest.body().length(), latest.revision(),
            nameOf(latest, people), latest.savedAt(), InstructionReason.kind(latest.reason()),
            history.document().guards().size(), history.document().changedGuards().size(), use.qualityBundles());
    }


    /** 다른 그룹의 관리자가 저장했을 수 있어 그룹을 가리지 않고 이름만 꺼낸다. */
    private Map<Long, String> peopleOf(Stream<InstructionVersion> versions) {
        return names.namesOf(versions.map(InstructionVersion::savedBy).filter(Objects::nonNull).distinct().toList());
    }


    private static String nameOf(InstructionVersion version, Map<Long, String> people) {
        return version.savedBy() == null ? null : people.get(version.savedBy());
    }


    private static void requireAdmin(CurrentUser user) {
        if (!user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
    }
}
