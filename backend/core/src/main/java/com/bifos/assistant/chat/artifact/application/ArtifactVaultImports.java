package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.chat.artifact.domain.ArtifactReferences;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 사용자가 작업 폴더(실행 공간)에서 읽은 파일 하나를 「내 파일로 가져오기」 로 넣는다(스펙 workspace REQ21, DECISION24).
 *
 * <p>나온 대화가 없어 대화 번호를 비운다. 제목은 파일 이름이다. 같은 경로와 본문의 살아 있는 보관본이 있으면 새로 만들지 않고 그것을
 * 준다. 지운 같은 보관본은 다시 만든다(DECISION25). 형식, 상한, 용량은 {@link ArtifactVaultService#keep} 이 다른 길과 같게 본다.
 */
@Service
@RequiredArgsConstructor
public class ArtifactVaultImports {

    /** {@code chat_artifact.path} 의 상한({@code VARCHAR(500)}, 글자 수)이다. 작업 폴더 경로는 더 길 수 있어 가져오기가 먼저 본다. */
    private static final int MAX_PATH_CHARS = 500;

    private final ArtifactVaultService vault;
    private final ArtifactVaultProperties properties;


    /**
     * 동시에 도는 보관의 자리가 없으면 「보관」 단추처럼 기다리지 않고 거절한다.
     *
     * <p>작업 폴더는 그 사용자의 에이전트들이 함께 써서 누가 만든 파일인지 모른다. 만든 에이전트는 비워 둔다.
     *
     * @param path 작업 폴더 안의 상대 경로. 읽기와 주인 확인은 부르는 쪽이 한다
     */
    public ArtifactKept importFromWorkspace(Long ownerUserId, String path, byte[] bytes) {
        if (!fitsPath(path)) {
            throw new ApiException(ErrorCode.ARTIFACT_VAULT_UNSUPPORTED, "the path of this file is too long");
        }
        String normalized = ArtifactReferences.normalize(path);
        String name = normalized == null ? null : normalized.substring(normalized.lastIndexOf('/') + 1);
        return vault.keep(ownerUserId, null, null, VaultOrigin.IMPORT_WORKSPACE, path, bytes, name, null, null);
    }


    /** 보관 행의 경로 칸에 들어가는 길이인가. 작업 폴더 목록이 가져오기 단추를 그릴지 정할 때도 쓴다. */
    public static boolean fitsPath(String path) {
        return path != null && path.codePointCount(0, path.length()) <= MAX_PATH_CHARS;
    }


    /** 파일 하나의 상한이다. 가져오기가 읽기 전에 쓴다. */
    public long maxFileBytes() {
        return properties.maxFileBytes();
    }
}
