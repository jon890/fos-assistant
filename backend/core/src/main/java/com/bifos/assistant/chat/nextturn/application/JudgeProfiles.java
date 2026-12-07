package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 답 중 글 판정 전용 profile 을 준비한다(docs/features/chat/mid-turn-message/design.md 의 「판정 profile」, 설계 DECISION2).
 *
 * <p>설정이 켜진 Control Plane 이 처음 판단할 때 그 profile 이 없으면 대시보드 plugin 의 생성 감싸기에 판정 틀로 만들고, key 를 지금 profile key 자리에
 * 둔다. 홈서버 손작업이 없다(ADR-018). 준비 확인이 거짓이면 판단 실패({@code PROFILE_NOT_READY})로 보고 부르는 쪽이 도는 답에 넣는다.
 *
 * <p>준비된 것을 본 뒤 {@link #READY_FOR} 동안은 다시 묻지 않는다. 판단마다 대시보드를 부르지 않으려는 것이다. 만들기는 이 프로세스 안에서 한 번에 하나다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JudgeProfiles {

    static final Duration READY_FOR = Duration.ofMinutes(10);

    /** 그 profile 의 gateway 가 요청마다 검사하는 값이다(HermesProfileProvisioner 와 같다). */
    private static final String API_KEY_ENV = "API_SERVER_KEY";
    private static final String MODEL_NAME_ENV = "API_SERVER_MODEL_NAME";
    private static final int KEY_BYTES = 32;

    private final LiveProperties<MidTurnProperties> properties;
    private final HermesProperties hermes;
    private final HermesDashboardClient dashboard;
    private final HermesProfileKeyStore keyStore;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    private Instant readyUntil;


    /**
     * 판정 profile 이 준비됐으면 그 실행 대상을 돌려준다. 없으면 만든다.
     *
     * @throws JudgeProfileNotReady 만들지 못했거나 준비 확인이 거짓일 때. 부르는 쪽이 판단 실패로 본다
     */
    public synchronized RuntimeTarget ensureReady() {
        String name = properties.current().judgeProfile();
        Instant now = clock.instant();
        if (readyUntil != null && now.isBefore(readyUntil)) {
            return targetOf(name);
        }
        try {
            Optional<Boolean> readiness = dashboard.judgeReadiness(name);
            if (readiness.isEmpty()) {
                create(name);
                readiness = dashboard.judgeReadiness(name);
            } else if (!hasKey(name)) {
                // 만든 뒤 key 를 두기 전에 멈췄다. 새 key 를 .env 와 key 자리에 함께 둔다
                writeKey(name);
            }
            if (!readiness.orElse(false)) {
                throw new JudgeProfileNotReady("the judge profile is not ready");
            }
        } catch (JudgeProfileNotReady ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("판정 profile 을 준비하지 못했다 kind={}", ex.getClass().getSimpleName());
            throw new JudgeProfileNotReady("could not prepare the judge profile", ex);
        }
        readyUntil = now.plus(READY_FOR);
        return targetOf(name);
    }


    /**
     * 판정 profile 을 가리키는 저장하지 않은 에이전트 값이다. 번호가 없어 실행 줄의 {@code agent_id} 가 빈다. 실행 기록, 모델 칸, 비용 계산이 에이전트를 받는
     * 길을 그대로 쓰려는 것이다. 공유 범주로 보아 개인 구독 토큰을 읽지 않고, 비용은 구독 경로로 센다(mid-turn-message 설계 「판단 호출」).
     */
    public Agent judgeAgent() {
        String name = properties.current().judgeProfile();
        return Agent.of(name, "답 중 글 판정", name, hermes.profileBaseUrl(name), CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP, null);
    }


    private RuntimeTarget targetOf(String name) {
        return new RuntimeTarget(RuntimeKind.HERMES, hermes.profileBaseUrl(name), name);
    }


    private void create(String name) {
        dashboard.createJudgeProfile(name);
        try {
            writeKey(name);
        } catch (RuntimeException failure) {
            // key 를 두지 못한 판정 profile 은 쓸 수 없다. 다음 판단이 다시 만들게 거둔다
            try {
                keyStore.delete(name);
                dashboard.deleteProfile(name);
            } catch (RuntimeException rollback) {
                log.warn("판정 profile 을 거두지 못했다 kind={}", rollback.getClass().getSimpleName());
            }
            throw failure;
        }
        log.info("판정 profile 을 만들었다 profile={}", name);
    }


    private void writeKey(String name) {
        byte[] bytes = new byte[KEY_BYTES];
        random.nextBytes(bytes);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        dashboard.putEnv(name, MODEL_NAME_ENV, name);
        dashboard.putEnv(name, API_KEY_ENV, key);
        keyStore.write(name, key);
    }


    private boolean hasKey(String name) {
        try {
            keyStore.resolve(name);
            return true;
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.HERMES_PROFILE_KEY_MISSING) {
                return false;
            }
            throw ex;
        }
    }


    /** 판정 profile 을 쓸 수 없다. 판단 실패 사유 {@code PROFILE_NOT_READY} 다. */
    public static class JudgeProfileNotReady extends RuntimeException {

        JudgeProfileNotReady(String message) {
            super(message);
        }


        JudgeProfileNotReady(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
