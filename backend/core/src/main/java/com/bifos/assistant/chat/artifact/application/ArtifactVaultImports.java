package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.chat.artifact.domain.ArtifactReferences;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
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

    private final ArtifactVaultService vault;
    private final ArtifactVaultProperties properties;


    /**
     * 동시에 도는 보관의 자리가 없으면 「보관」 단추처럼 기다리지 않고 거절한다.
     *
     * @param path 작업 폴더 안의 상대 경로. 읽기와 주인 확인은 부르는 쪽이 한다
     */
    public ArtifactKept importFromWorkspace(Long ownerUserId, String path, byte[] bytes) {
        String normalized = ArtifactReferences.normalize(path);
        String name = normalized == null ? null : normalized.substring(normalized.lastIndexOf('/') + 1);
        return vault.keep(ownerUserId, null, VaultOrigin.IMPORT_WORKSPACE, path, bytes, name, null, null);
    }


    /** 파일 하나의 상한이다. 가져오기가 읽기 전에 쓴다. */
    public long maxFileBytes() {
        return properties.maxFileBytes();
    }
}
