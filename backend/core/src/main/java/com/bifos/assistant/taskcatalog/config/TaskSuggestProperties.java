package com.bifos.assistant.taskcatalog.config;

import java.time.LocalTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 할 일 화면 추천 탭의 비서 제안 설정이다(docs/features/agent/task-catalog/design.md 의 「제안의 하루와 상태(PR3)」). 키는 {@code assistant.task-catalog.suggestions}
 * 이다.
 *
 * @param enabled 04:00 작업과 탭을 열 때 만들기를 돌릴지다. 꺼져 있으면 상태 응답이 늘 {@code NONE} 이다. 화면이 생기기 전에는 매일 모델 실행이 도는 비용을 막으려고
 * 끈다(설계 DECISION14)
 * @param dayStart 제안 하루가 바뀌는 서비스 시간대 시각이다(스펙 DECISION14)
 */
@Validated
@ConfigurationProperties(prefix = "assistant.task-catalog.suggestions")
public record TaskSuggestProperties(@DefaultValue("false") boolean enabled, @DefaultValue("04:00") LocalTime dayStart) {
}
