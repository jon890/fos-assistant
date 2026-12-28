package com.bifos.assistant.quality.upload.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.ModelUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 로컬에서 돌린 평가 실행 한 번의 결과다. 본문을 읽은 그대로라 값은 {@code EvalImportReader} 가 확인한 뒤에만 쓴다.
 *
 * <p>질문과 답, 채점 까닭의 글, 폴더 경로와 컴퓨터 이름의 칸을 두지 않는다. 그룹과 온 곳의 칸도 없다. 둘은 서버가 정한다.
 *
 * @param externalKey 로컬 실행을 시작할 때 만든 번호
 * @param commitSha 평가가 돈 코드의 커밋. 모르면 null
 */
public record EvalImportRequest(
    UUID externalKey,
    Instant startedAt,
    Instant finishedAt,
    String commitSha,
    ModelTier tier,
    PinnedModel plannedModel,
    List<Item> items) {

    /**
     * 문항 하나를 한 번 돌린 결과다.
     *
     * @param attempt 같은 실행에서 그 문항을 돌린 회차. 1 부터다
     * @param definition 돌린 문항의 글이 무엇이었는지. 모르면 null
     * @param rule 처음 어긴 규칙의 이름. 대상과 까닭의 글은 보내지 않는다
     */
    public record Item(
        String bundle,
        String question,
        Integer attempt,
        Definition definition,
        EvalItemStatus status,
        String reasonCode,
        String rule,
        Instant startedAt,
        Long elapsedMs,
        ItemUsage usage,
        List<ModelUsage> usageByModel,
        List<TurnTrace> turns) {
    }

    /**
     * 돌린 문항 글의 표시다. 글은 보내지 않는다.
     *
     * @param rev 묶음 파일의 rev. 고치는 중인 글은 rev 가 같아도 내용이 다를 수 있어 버전을 찾는 데 쓰지 않는다
     * @param hash {@code DefinitionBody} 와 같은 방법으로 만든 해시
     */
    public record Definition(Integer rev, String hash) {
    }
}
