package com.bifos.assistant.chat.turn.config;

import com.bifos.assistant.model.domain.type.ModelTier;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 답이 도는 중 보낸 글의 의도를 판단해 반영하는 기능의 설정이다(docs/features/chat/mid-turn-message/design.md 의 「설정」).
 *
 * <p>설정 하나가 판단, 도는 실행에 넣기(steer), 맡긴 일 구역을 함께 켜고 끈다(스펙 DECISION22). 꺼져 있으면 답 중 글은 언제나 대기열로 간다. steer
 * 요청의 제한 시간({@code assistant.chat.steer.timeout})은 Hermes 클라이언트가 한 곳에서 읽는다.
 *
 * @param enabled 켜면 판단과 넣기를 한다. 배포 뒤 운영 확인을 마치고 켠다
 * @param judgeProfile 판정 전용 profile 이름. 설치에 하나를 두고 모든 사용자가 함께 쓴다
 * @param judgeTier 판단 실행이 쓸 그룹의 모델 칸. 그룹이 그 칸을 비워 두면 대화 없는 실행의 차례로 간다
 * @param judgeTimeout 판단 한 번의 상한. 넘으면 판단 실패로 보고 도는 답에 넣는다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.chat.mid-turn")
public record MidTurnProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("fos-mid-turn-judge") String judgeProfile,
    @DefaultValue("INSTANT") ModelTier judgeTier,
    @DefaultValue("10s") Duration judgeTimeout) {
}
