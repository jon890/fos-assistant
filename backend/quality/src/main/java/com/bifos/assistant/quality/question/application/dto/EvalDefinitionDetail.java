package com.bifos.assistant.quality.question.application.dto;

import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import java.time.Instant;
import java.util.List;

/**
 * 묶음이나 문항 하나의 글과 고친 기록이다.
 *
 * @param pending 화면에서 고친 글과 겹쳐 기다리는 개발 PR 의 글. 없으면 null
 * @param versions 새 버전부터다
 */
public record EvalDefinitionDetail(EvalDefinitionRow definition, DefinitionBody body, Pending pending, List<Version> versions) {

    public record Pending(int rev, DefinitionBody body) {
    }

    /**
     * @param restoredFrom 되돌린 버전. 되돌리기가 아니면 null
     * @param changedByName 이 버전을 만든 관리자의 이름. 배포가 만들었거나 그 사용자가 없으면 null
     */
    public record Version(int version, DefinitionBody body, DefinitionReason reason, Integer restoredFrom, String changedByName, Instant changedAt) {
    }
}
