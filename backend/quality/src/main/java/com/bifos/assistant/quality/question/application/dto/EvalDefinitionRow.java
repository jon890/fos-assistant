package com.bifos.assistant.quality.question.application.dto;

import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.domain.type.DefinitionState;
import java.time.Instant;

/**
 * 묶음이나 문항 하나의 지금 상태다.
 *
 * @param questionKey 경로에 적는 문항의 자리. 묶음이면 {@code _bundle} 이다
 * @param title 묶음의 제목이나 문항의 갈래
 * @param changedByName 지금 버전을 만든 관리자의 이름. 배포가 만들었거나 그 사용자가 없으면 null
 * @param pendingRev 기다리는 개발 PR 의 글의 번호. 없으면 null
 * @param problem 평가가 이 글을 건너뛰는 까닭. 모르는 칸이나 틀린 값이 있거나, 펼친 id 가 앞에 도는 문항과 겹칠 때다. 없으면 null
 */
public record EvalDefinitionRow(
    DefinitionKind kind, String bundleKey, String questionKey, String title, DefinitionState state, boolean localOnly, int version,
    DefinitionReason reason, String changedByName, Instant changedAt, Integer pendingRev, EvalDefinitionProblem problem) {
}
