package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.quality.question.domain.type.DefinitionKind;

/**
 * 평가 DB 에 있는 묶음이나 문항 하나의 지금 상태다. 글은 담지 않고 해시만 갖는다.
 *
 * @param question 문항의 식별자. 묶음이면 빈 글자다
 * @param currentHash 지금 쓰는 글의 해시
 * @param appliedRev 마지막으로 반영한 파일의 {@code rev}. 화면에서만 만들었으면 0 이다
 * @param appliedHash 마지막으로 반영한 파일 글의 해시. {@code currentHash} 와 다르면 화면에서 고친 것이다
 * @param pendingRev 기다리는 파일 글의 {@code rev}. 없으면 0 이다
 * @param pendingHash 기다리는 파일 글의 해시. 없으면 null
 */
public record EvalDefinition(
    Long id, DefinitionKind kind, String bundle, String question, int position, int currentVersion, String currentHash, int appliedRev,
    String appliedHash, int pendingRev, String pendingHash) {

    /** 마지막으로 반영한 뒤 화면에서 고쳤는가. */
    public boolean edited() {
        return !currentHash.equals(appliedHash);
    }


    /** 배포가 이 파일의 글로 지금 글을 바꾸는가. 이미 반영했거나, 지금 글과 같거나, 화면에서 고쳐 기다리게 둘 글이면 거짓이다. */
    public boolean replacedBy(BundleFile.Entry entry) {
        return entry.rev() > appliedRev && !entry.body().hash().equals(currentHash) && !edited();
    }
}
