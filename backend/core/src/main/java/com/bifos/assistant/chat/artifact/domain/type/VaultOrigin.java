package com.bifos.assistant.chat.artifact.domain.type;

import java.util.List;

/**
 * 보관 행이 들어온 길이다(ADR-20261119 / file-space-put). 자동 보관과 「보관」 단추로 들어온 행은 값이 없다.
 *
 * <p>{@code vault_origin} 칸은 {@code VARCHAR(16)} 이다. 새 값은 16자를 넘지 않는다.
 *
 * <p>길을 나누는 까닭은 경로의 이름 공간이 달라서다. 실행 공간의 {@code a/b.png} 와 대화 폴더의 {@code a/b.png} 는 다른 파일이다.
 */
public enum VaultOrigin {

    /** 에이전트의 넣기 도구가 대화의 결과물 폴더에서 읽어 넣었다. */
    PUT,

    /** 에이전트의 넣기 도구가 실행 공간에서 읽어 넣었다. 경로는 실행 공간 안의 상대 경로다. */
    PUT_WORKSPACE,

    /** 에이전트가 사용자의 브라우저가 받은 파일을 넣었다. 경로는 받은 파일의 이름이다. */
    PUT_BROWSER,

    /**
     * 사용자가 작업 폴더(실행 공간)의 파일을 「내 파일로 가져오기」 로 넣었다(스펙 workspace REQ21). 경로는 실행 공간 안의 상대 경로이고
     * 나온 대화가 없어 대화 번호가 비어 있다.
     */
    IMPORT_WORKSPACE;


    /** 넣기 도구가 넣은 길 모두다. 답 아래 파일 줄은 이 길로 들어온 행에서만 만든다. */
    public static final List<VaultOrigin> PUT_ORIGINS = List.of(PUT, PUT_WORKSPACE, PUT_BROWSER);
}
