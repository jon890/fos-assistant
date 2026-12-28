package com.bifos.assistant.chat.artifact.infra.projection;

import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import java.time.Instant;

/** 보관 목록의 한 줄이다. 묶음이면 뿌리 행이고 묶음 안 파일의 수와 바이트를 더해 준다. 암호화한 본문은 읽지 않는다. */
public interface ArtifactVaultRow {

    Long getId();


    String getPath();


    long getByteSize();


    Instant getCreatedAt();


    /** 묶음 안에서 뿌리가 부르는 파일의 수. 묶음이 아니면 0 이다. */
    long getPartCount();


    /** 묶음 안에서 뿌리가 부르는 파일의 평문 바이트 수 합. */
    long getPartBytes();


    Long getConversationId();


    /** 암호화한 제목과 설명. 없으면 null 이다. */
    String getVaultMeta();


    Long getVaultMetaKeyId();


    /** 들어온 길. 자동 보관과 「보관」 단추는 null 이다. */
    VaultOrigin getVaultOrigin();


    /** 만든 에이전트의 번호. 모르면 null 이다. */
    Long getAgentId();
}
