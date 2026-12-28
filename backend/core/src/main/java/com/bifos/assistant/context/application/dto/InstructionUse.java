package com.bifos.assistant.context.application.dto;

import java.util.List;

/**
 * 지시문 하나를 어디에 쓰는가.
 *
 * @param usedBy 쓰는 실행의 이름. 화면이 그대로 보인다
 * @param warning 고칠 때 늘 보일 경고. 없으면 null 이다
 * @param qualityBundles 짝인 품질 묶음 id. 없으면 빈 목록이다
 */
public record InstructionUse(String usedBy, String warning, List<String> qualityBundles) {
}
