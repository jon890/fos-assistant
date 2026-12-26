package com.bifos.assistant.quality.browserguide.application.dto;

import com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict;
import java.time.Instant;

/** 화면 도구를 쓴 실행 하나의 시작 시각과 판정이다. 사용자, 그룹, 대화는 담지 않는다. */
public record JudgedRun(Instant startedAt, BrowserGuideVerdict verdict) {
}
