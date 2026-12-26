package com.bifos.assistant.context.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 관리자가 읽는 공통 지침 절 하나다. 칸의 뜻은 {@code docs/features/admin/shared-instructions/design.md} 의 「관리자 API」 가 갖는다.
 *
 * @param warning 고칠 때 보이는 경고. 없으면 null 이다
 * @param body 지금 실행에 들어가는 글이다. 기본값을 따르면 기본값과 같다
 * @param revision 그 절의 쓰기 번호. 줄이 없으면 0 이다. 쓰기 요청이 함께 보낸다
 * @param baseDefault 마지막 저장 때의 기본값. 고치지 않은 절이면 null 이다
 * @param lastSavedAt 마지막 버전의 시각. 기본값으로 되돌린 버전도 센다. 버전이 없으면 null 이다
 * @param qualityBundles 그 절과 짝인 품질 묶음 id. 없으면 빈 목록이다
 * @param installationWide 글이 설치 전체에 하나라 저장하면 모든 그룹에 적용되는 절인가. 거짓이면 저장한 그룹에만 적용된다
 * @param versions 새것부터의 이력. 목록 읽기에서는 비어 있다
 */
public record SharedInstructionSection(
    InstructionSectionKey key,
    String title,
    List<InstructionScope> scopes,
    String warning,
    String body,
    String defaultBody,
    SharedInstructionState state,
    long revision,
    String baseDefault,
    String lastSavedByName,
    Instant lastSavedAt,
    String lastReason,
    List<String> qualityBundles,
    boolean installationWide,
    List<SharedInstructionVersion> versions) {
}
