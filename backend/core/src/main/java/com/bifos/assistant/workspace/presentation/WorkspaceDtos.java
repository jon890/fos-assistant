package com.bifos.assistant.workspace.presentation;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultImports;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.workspace.application.dto.WorkspaceAgent;
import com.bifos.assistant.workspace.application.dto.WorkspaceStatus;
import com.bifos.assistant.workspace.domain.WorkspaceDeletion;
import com.bifos.assistant.workspace.domain.WorkspaceEntry;
import com.bifos.assistant.workspace.domain.WorkspaceEntryKind;
import com.bifos.assistant.workspace.domain.WorkspaceListing;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 파일 공간 경로의 응답 모양이다. 계약은 {@code docs/features/agent/workspace/flow.md} 의 「실행 공간 파일」 의 「API」 가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WorkspaceDtos {

    public record StatusView(
        boolean available, boolean deletable, boolean exists, int runningExecutions, List<AgentView> agents) {

        static StatusView of(WorkspaceStatus status) {
            return new StatusView(
                status.available(),
                status.deletable(),
                status.exists(),
                status.runningExecutions(),
                status.agents().stream().map(AgentView::of).toList());
        }
    }

    public record AgentView(String code, String name, boolean shared) {

        static AgentView of(WorkspaceAgent agent) {
            return new AgentView(agent.code(), agent.name(), agent.shared());
        }
    }

    public record ListingView(String path, List<EntryView> entries, boolean truncated, String nextCursor) {

        static ListingView of(WorkspaceListing listing) {
            return new ListingView(
                listing.path(),
                listing.entries().stream().map(entry -> EntryView.of(listing.path(), entry)).toList(),
                listing.truncated(),
                listing.nextCursor());
        }
    }

    /**
     * 목록의 한 줄이다.
     *
     * @param size {@code FILE} 만 채운다
     * @param modifiedAt ISO-8601 문자열
     * @param importable 「내 파일로 가져오기」 를 할 수 있다. 비어 있지 않고 읽을 수 있는 파일이고 「내 파일」 이 받는 확장자이며 경로가
     * 보관 행의 경로 상한 안일 때만 참이다(스펙 workspace REQ21)
     */
    public record EntryView(
        String name, String kind, Long size, String modifiedAt, boolean readable, boolean openable, boolean importable) {

        static EntryView of(String parent, WorkspaceEntry entry) {
            return new EntryView(
                entry.name(),
                entry.kind().name(),
                entry.size(),
                entry.modifiedAt().toString(),
                entry.readable(),
                entry.openable(),
                importable(parent, entry));
        }


        /** 빈 파일과 경로가 너무 긴 파일은 「내 파일」 이 받지 않아 단추를 그리지 않는다. */
        private static boolean importable(String parent, WorkspaceEntry entry) {
            String path = parent == null || parent.isEmpty() ? entry.name() : parent + "/" + entry.name();
            return entry.kind() == WorkspaceEntryKind.FILE && entry.readable() && entry.size() != null && entry.size() > 0
                && VaultFileType.of(entry.name()).isPresent() && ArtifactVaultImports.fitsPath(path);
        }
    }

    /** 가져올 파일이다. 작업 폴더 안의 상대 경로다. */
    public record WorkspaceImportRequest(@NotBlank String path) {
    }

    /**
     * 가져온 결과다.
     *
     * @param id 「내 파일」 의 번호. {@code /files?item=<번호>} 로 연다
     * @param title 제목. 파일 이름이다. 같은 이름의 가져온 파일이 이미 있으면 뒤에 번호가 붙는다
     * @param kind {@code IMAGE}, {@code DOCUMENT}, {@code TABLE} 가운데 하나
     * @param already 같은 경로와 본문을 이미 가져와 새로 만들지 않았다
     */
    public record WorkspaceImportView(Long id, String title, String kind, long byteSize, boolean already) {

        static WorkspaceImportView of(ArtifactKept kept) {
            ArtifactVaultItem item = kept.item();
            return new WorkspaceImportView(item.id(), item.title(), item.kind(), item.byteSize(), kept.already());
        }
    }

    /**
     * 지우기의 결과다.
     *
     * @param entries 지운 항목 수
     * @param bytes 지운 일반 파일의 크기 합
     */
    public record DeletionView(String kind, long entries, long bytes) {

        static DeletionView of(WorkspaceDeletion deletion) {
            return new DeletionView(deletion.kind().name(), deletion.entries(), deletion.bytes());
        }
    }

}
