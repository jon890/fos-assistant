package com.bifos.assistant.admin.instruction.presentation;

import com.bifos.assistant.context.application.dto.DefaultChangeAction;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.context.application.dto.SharedInstructionVersion;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 공통 지침 API 가 주고받는 모양이다. 칸의 뜻은 {@code docs/features/admin/shared-instructions/design.md} 의 「관리자 API」 가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SharedInstructionAdminDtos {

    /**
     * 절 하나다. {@code baseDefault} 는 기본값이 바뀐 절에만 있다. {@code versions} 는 한 절 읽기와 쓰기 응답에만 있고 목록에는 칸이 없다.
     */
    public record SectionView(
        String key,
        String title,
        List<String> scopes,
        String warning,
        String body,
        String defaultBody,
        String state,
        long revision,
        String baseDefault,
        String lastSavedByName,
        Instant lastSavedAt,
        String lastReason,
        List<String> qualityBundles,
        boolean installationWide,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<VersionView> versions) {
        /** 목록 줄이다. 이력을 넣지 않는다. */
        static SectionView listed(SharedInstructionSection section) {
            return of(section, null);
        }


        /** 한 절 읽기와 쓰기 응답이다. 이력을 새것부터 넣는다. */
        static SectionView detailed(SharedInstructionSection section) {
            return of(section, section.versions().stream().map(VersionView::from).toList());
        }


        private static SectionView of(SharedInstructionSection section, List<VersionView> versions) {
            return new SectionView(
                section.key().name(),
                section.title(),
                section.scopes().stream().map(Enum::name).toList(),
                section.warning(),
                section.body(),
                section.defaultBody(),
                section.state().name(),
                section.revision(),
                section.baseDefault(),
                section.lastSavedByName(),
                section.lastSavedAt(),
                section.lastReason(),
                section.qualityBundles(),
                section.installationWide(),
                versions);
        }
    }

    /** 이력의 버전 하나다. 기본값으로 되돌린 버전은 {@code body} 가 null 이다. 저장한 사람을 찾지 못하면 이름이 null 이다. */
    public record VersionView(
        long revision, String body, String savedByName, Instant savedAt, Long restoredFrom, String reason) {
        static VersionView from(SharedInstructionVersion version) {
            return new VersionView(
                version.revision(),
                version.body(),
                version.savedByName(),
                version.savedAt(),
                version.restoredFrom(),
                version.reason());
        }
    }

    /** 실행 종류 하나의 공통 지침 전체 글과 그 글자 수다. 글자 수는 {@code String.length()} 로 실행 기록의 문맥 글자 수와 같은 단위다. */
    public record PreviewView(String text, int chars) {
        static PreviewView of(String text) {
            return new PreviewView(text, text.length());
        }
    }

    /** 저장 요청이다. {@code revision} 은 화면이 읽은 그 절의 쓰기 번호다. */
    public record SaveRequest(String body, @NotNull Long revision) {
    }

    /** 되돌리기 요청이다. {@code toRevision} 이 null 이면 기본값으로 되돌린다. */
    public record RestoreRequest(Long toRevision, @NotNull Long revision) {
    }

    /** 기본값 바뀜 처리 요청이다. */
    public record DefaultChangeRequest(@NotNull DefaultChangeAction action, @NotNull Long revision) {
    }
}
