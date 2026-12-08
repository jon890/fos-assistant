package com.bifos.assistant.workspace.application;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultImports;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.mcp.application.port.SandboxFiles;
import com.bifos.assistant.mcp.application.port.SandboxFiles.SandboxFile;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import com.bifos.assistant.workspace.domain.WorkspacePath;
import com.bifos.assistant.workspace.infra.WorkspaceTree;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 요청자의 작업 폴더(실행 공간) 파일 하나를 「내 파일」 에 넣는다(스펙 workspace REQ21, 설계의 「작업 폴더에서 가져오기」).
 *
 * <p>주인 디렉터리는 요청자로만 정한다({@code u<사용자 번호>}). 요청 값은 그 안의 상대 경로뿐이라 다른 사용자의 공간에 닿지 않는다.
 * 읽기는 넣기 도구와 같은 {@link SandboxFiles} 의 링크 규칙과 상한을 쓰고, 원본은 그대로 둔다. 로그에 경로를 남기지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WorkspaceImportService {

    private final LiveProperties<WorkspaceProperties> properties;
    private final SandboxFiles sandboxFiles;
    private final ArtifactVaultImports vault;


    /**
     * @param rawPath 작업 폴더 안의 상대 경로
     * @throws ApiException 작업 폴더를 쓸 수 없으면 {@link ErrorCode#WORKSPACE_UNAVAILABLE}, 받지 않는 형식이면
     * {@link ErrorCode#ARTIFACT_VAULT_UNSUPPORTED}, 없거나 폴더, 링크, 읽을 수 없는 파일이면
     * {@link ErrorCode#WORKSPACE_ENTRY_NOT_FOUND}, 파일 하나의 상한을 넘으면 {@link ErrorCode#WORKSPACE_IMPORT_TOO_LARGE}
     */
    public ArtifactKept importFile(CurrentUser user, String rawPath) {
        WorkspaceProperties current = properties.current();
        if (!current.available() || !WorkspaceTree.isDirectoryNoFollow(current.rootPath())) {
            throw new ApiException(ErrorCode.WORKSPACE_UNAVAILABLE, "workspace is not configured");
        }
        WorkspacePath path = WorkspacePath.parse(rawPath);
        if (path.isRoot()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "workspace import needs a file path");
        }
        // 읽기 전에 형식을 본다. 받지 않는 형식이면 크기와 상관없이 같은 까닭으로 거절한다.
        if (VaultFileType.of(path.value()).isEmpty()) {
            throw new ApiException(ErrorCode.ARTIFACT_VAULT_UNSUPPORTED, "this kind of file is not kept");
        }
        SandboxFile file = sandboxFiles.read(ownerKey(user), path.value(), vault.maxFileBytes());
        return switch (file.status()) {
            case FOUND -> {
                ArtifactKept kept = vault.importFromWorkspace(user.id(), path.value(), file.bytes());
                log.info("workspace file imported user={} id={} already={}", user.id(), kept.item().id(), kept.already());
                yield kept;
            }
            case TOO_LARGE -> throw new ApiException(
                ErrorCode.WORKSPACE_IMPORT_TOO_LARGE, "this file is larger than the limit of my files");
            case MISSING -> throw new ApiException(ErrorCode.WORKSPACE_ENTRY_NOT_FOUND, "workspace entry not found");
        };
    }


    /** 실행 공간의 주인 키다. 요청자로만 만든다. {@link WorkspaceService} 와 같은 값이다. */
    private static String ownerKey(CurrentUser user) {
        return "u" + user.id();
    }
}
