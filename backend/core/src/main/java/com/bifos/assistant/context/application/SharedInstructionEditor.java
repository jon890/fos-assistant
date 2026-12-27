package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.DefaultChangeAction;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * 관리자가 설치 전체의 공통 지침 절을 읽고, 저장하고, 이력의 버전이나 첫 글로 되돌린다
 * ({@code docs/features/admin/shared-instructions/design.md} 의 「쓰기 규칙」 과 「관리자 API」). 실행 조립은 {@link SharedInstructions} 가 맡는다.
 *
 * <p>글은 {@link StoredInstructionSections} 가 읽고 쓴다. 화면이 읽은 {@code revision} 과 다르거나 잠금을 기다리다 지면 충돌로 답한다(rule-68).
 */
@Service
@RequiredArgsConstructor
public class SharedInstructionEditor {

    private final SharedInstructions sharedInstructions;
    private final StoredInstructionSections storedSections;


    /**
     * 모든 절을 절 목록 순서로 읽는다. 이력은 넣지 않는다.
     *
     * @throws ApiException 관리자가 아니면 {@code FORBIDDEN}
     */
    public List<SharedInstructionSection> list(CurrentUser admin) {
        requireAdmin(admin);
        return InstructionSections.all().stream().map(section -> storedSections.view(section, false)).toList();
    }


    /**
     * 그 범위의 실행에 들어가는 공통 지침 전체 글이다. 실행 조립과 같은 함수로 만든다(설계 DECISION9). 실행마다 바뀌는 지시와 기억 구역은 넣지 않는다.
     *
     * @throws ApiException 관리자가 아니면 {@code FORBIDDEN}
     */
    public String preview(CurrentUser admin, InstructionScope scope) {
        requireAdmin(admin);
        return sharedInstructions.preview(scope);
    }


    /**
     * 한 절을 이력과 함께 읽는다.
     *
     * @throws ApiException 관리자가 아니면 {@code FORBIDDEN}
     */
    public SharedInstructionSection section(CurrentUser admin, InstructionSectionKey key) {
        requireAdmin(admin);
        return storedSections.view(InstructionSections.of(key), true);
    }


    /**
     * 본문을 저장한다. 정규화한 본문이 지금 글과 같으면 쓰지 않는다.
     *
     * @throws ApiException 빈 글이면 {@code SHARED_INSTRUCTION_BLANK}, {@code revision} 이 다르면 {@code SHARED_INSTRUCTION_CONFLICT}
     */
    public SharedInstructionSection save(CurrentUser admin, InstructionSectionKey key, String body, long revision) {
        requireAdmin(admin);
        String normalized = normalize(body);
        if (normalized.isBlank()) {
            throw new ApiException(ErrorCode.SHARED_INSTRUCTION_BLANK, "shared instruction body is blank");
        }
        return write(admin, key, section -> storedSections.save(section, normalized, revision, admin.id()));
    }


    /**
     * 이력의 버전이나 기본값으로 되돌린다. 이력 버전으로 되돌리기는 지금 글과 같아도 새 버전을 남긴다(스펙 REQ5).
     *
     * @param toRevision 되돌릴 버전. null 이면 기본값으로 되돌린다
     * @throws ApiException 이력에 없는 번호면 {@code SHARED_INSTRUCTION_VERSION_NOT_FOUND}
     */
    public SharedInstructionSection restore(CurrentUser admin, InstructionSectionKey key, Long toRevision, long revision) {
        requireAdmin(admin);
        if (toRevision == null) {
            return changeDefault(admin, key, DefaultChangeAction.ADOPT, revision);
        }
        return write(admin, key, section -> storedSections.restore(section, toRevision, revision, admin.id()));
    }


    /**
     * 기본값 바뀜을 처리한다. {@code ADOPT} 는 첫 글로 되돌리고 {@code KEEP} 은 아무것도 바꾸지 않는다({@link StoredInstructionSections#changeDefault}).
     */
    public SharedInstructionSection changeDefault(
        CurrentUser admin, InstructionSectionKey key, DefaultChangeAction action, long revision) {
        requireAdmin(admin);
        return write(admin, key, section -> storedSections.changeDefault(section, action, revision, admin.id()));
    }


    private SharedInstructionSection write(CurrentUser admin, InstructionSectionKey key, Consumer<InstructionSections.Section> change) {
        try {
            change.accept(InstructionSections.of(key));
        } catch (PessimisticLockingFailureException ex) {
            throw conflict();
        }
        return section(admin, key);
    }


    /** 줄바꿈을 {@code \n} 으로 맞추고 끝의 공백과 빈 줄을 지운다. 앞의 공백과 본문 안은 그대로 둔다(설계 DECISION6). */
    static String normalize(String body) {
        if (body == null) {
            return "";
        }
        return body.replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
    }


    private static void requireAdmin(CurrentUser user) {
        if (!user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.SHARED_INSTRUCTION_CONFLICT, "shared instruction changed since it was read");
    }
}
