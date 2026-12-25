package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.dto.IssuedProfileToken;
import com.bifos.assistant.agent.application.port.ProfileProvisioning;
import com.bifos.assistant.agent.application.port.ProfileTokens;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * profile 하나를 끝까지 만들고, Control Plane 이 만든 profile 을 거둔다.
 *
 * <p>만드는 순서와 실패했을 때 되돌리는 일을 이 클래스가 안다. 반만 만들어진 profile 을 남기지
 * 않는다. 남기면 같은 이름으로 다시 만들 수 없고, 그 사람은 profile 이 있는데도 대화하지 못한다.
 *
 * <p>그 profile 에 묶인 MCP 토큰도 이 클래스가 다룬다. 만들 때 발급해 {@code .env} 에 넣고, 되돌리거나
 * 거둘 때 폐기한다. 토큰은 profile 만 증명하므로(ADR-032) profile 과 함께 생기고 함께 사라져야 한다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class HermesProfileProvisioner implements ProfileProvisioning {

    /** 접두를 붙여 부를 때 Hermes 가 이 profile 을 가리키는 이름이다. */
    private static final String MODEL_NAME_ENV = "API_SERVER_MODEL_NAME";

    /** 그 profile 의 gateway 가 요청마다 검사하는 값이다. */
    private static final String API_KEY_ENV = "API_SERVER_KEY";

    private final HermesDashboardClient dashboard;
    private final HermesProfileKeyStore keyStore;
    private final ProfileKeyFactory keys;
    private final ProfileTokens tokens;


    /**
     * profile 을 만들고 그 profile 의 key 를 {@code .env} 와 key 디렉터리에 함께 쓴다.
     *
     * <p>{@code .env} 에 넣는 것은 {@code MCP_FOS_ASSISTANT_API_KEY}, {@code API_SERVER_MODEL_NAME},
     * {@code API_SERVER_KEY} 셋뿐이다. MCP 토큰은 만들기 요청에 실어 대시보드 plugin 이 넣고, 나머지 둘은 뒤에 넣는다. listener 설정을 함께 적으면 공유 listener 를 쓰는 구성에서
     * gateway 가 뜰 때 그 profile 을 건너뛰고, 그 사람이 처음 대화할 때에야 드러난다. 근거는
     * {@code hermes/docs/contract/profile-provisioning.md} 의 「공유 listener 를 쓰는 profile 에는 listener 설정을 넣지
     * 않는다」가 갖는다.
     *
     * <p>MCP 토큰은 profile 을 만들기 전에 발급해 만들기 요청에 함께 보낸다. 만들기 요청 안에서 gateway 가 plugin 과 MCP 를
     * 다시 읽어 곧바로 붙는데, 그때 토큰이 없으면 연결이 실패하고 Hermes 가 다시 붙기를 미룬다(2026-12-14 로컬 실측 약 90초).
     * 그 사이 첫 대화는 Control Plane 도구 없이 돈다. 발급은 따로 커밋하므로 붙는 순간 토큰이 유효하다.
     *
     * <p>만들기가 실패하면 거절과 결과를 모르는 실패를 구분한다. 거절이면 만든 것이 없으니 방금 발급한 토큰만 폐기한다. 시간 초과나 연결
     * 끊김이면 Hermes 가 늦게라도 만들 수 있어 그 profile 까지 거둔다. 그때도 거두지 못하면 다음 시도가 시작할 때 거둔다.
     */
    @Override
    public void provision(String profileName) {
        removeAbandoned(profileName);
        // 아래에서 결과를 모르는 실패를 되돌리며 profile 을 지운다. 만들기 전에 없던 이름이어야 지울 것이 우리가 만든 것이다.
        if (dashboard.profileExists(profileName)) {
            throw new ApiException(ErrorCode.HERMES_PROFILE_EXISTS, "this Hermes profile name is already taken");
        }
        IssuedProfileToken token = tokens.issueForProfile(profileName, "profile " + profileName);
        try {
            dashboard.createProfile(profileName, token.rawToken());
        } catch (HermesRequestRejected refusal) {
            // 만든 것이 없다. 이름이 이미 쓰이는 경우 그 profile 과 그 profile 의 토큰은 건드리지 않는다.
            revokeIssued(profileName, token);
            throw refusal;
        } catch (RuntimeException failure) {
            throw rollbackUnknownCreate(profileName, token, failure);
        }
        try {
            String key = keys.next();
            dashboard.putEnv(profileName, MODEL_NAME_ENV, profileName);
            dashboard.putEnv(profileName, API_KEY_ENV, key);
            keyStore.write(profileName, key);
        } catch (RuntimeException failure) {
            throw rollback(profileName, token, failure);
        }
    }


    /**
     * Control Plane 이 만든 profile 을 거둔다.
     *
     * <p>토큰을 먼저 폐기해 남은 연결의 호출을 막고, profile 을 지운 뒤 key 파일을 지운다. 하나라도 실패하면
     * 그 오류를 그대로 던진다. 부르는 쪽이 그것을 보고 에이전트를 지우지 않게 하기 위해서다. 없는 profile
     * 은 이미 지운 것으로 보므로, 다시 부르면 끝까지 거둔다.
     */
    @Override
    public void deprovision(String profileName) {
        tokens.revokeAllFor(profileName);
        dashboard.deleteProfile(profileName);
        keyStore.delete(profileName);
    }


    /**
     * 만든 것을 거두고, 부르는 쪽으로 올릴 오류를 고른다.
     *
     * <p>토큰을 먼저 폐기하고, key 파일을 지운 뒤 profile 을 지운다. 토큰을 먼저 폐기해야 거두는 사이에
     * 남은 연결이 Control Plane 을 부르지 못한다. key 파일은 내용을 쓰다 실패해도 빈 채로 남을 수 있어,
     * 지우지 않으면 그 이름으로 다시 만들 수 없다.
     *
     * <p>하나가 실패해도 나머지는 시도한다. 모두 거둬야 같은 이름을 다시 쓸 수 있고, 앞의 실패로 뒤를
     * 건너뛰면 거두지 못한 것이 늘어난다.
     *
     * <p>모두 거뒀으면 거뒀다는 것이 드러나는 오류로 바꾼다. 같은 이름으로 다시 시도할 수 있다는
     * 뜻이기도 하다. 하나라도 거두지 못했으면 원래 오류를 그대로 올리고 거두기 실패는 로그로만
     * 남긴다. 거두기 실패가 원래 원인을 가리면 무엇 때문에 만들지 못했는지 알 수 없게 된다.
     *
     * <p>profile 을 지우지 못했으면 기록을 남겨 다음 시도의 {@link #removeAbandoned} 가 거두게 한다.
     */
    private RuntimeException rollback(String profileName, IssuedProfileToken token, RuntimeException failure) {
        boolean tokensRevoked = revokeTokens(profileName);
        boolean keyRemoved = removeKey(profileName);
        boolean profileRemoved = removeProfile(profileName);
        if (!profileRemoved) {
            recordAbandoned(profileName, token);
        }
        if (!tokensRevoked || !keyRemoved || !profileRemoved) {
            return failure;
        }
        return new ApiException(
            ErrorCode.HERMES_PROVISION_FAILED,
            "could not provision the Hermes profile; the half-made profile was removed",
            failure);
    }


    /**
     * 만들었는지 모르는 실패를 되돌린다.
     *
     * <p>토큰을 먼저 폐기하고 결과를 모른다고 적은 뒤 지운다. Hermes 가 아직 만드는 중이어도 지우기는 만들기가 끝난 다음에 처리되므로 늦게
     * 생긴 profile 도 지워진다. 지우기 응답까지 늦어 실패로 끝나면 원래 오류를 올리고, 남은 것은 다음 시도의 {@link #removeAbandoned} 가
     * 거둔다.
     */
    private RuntimeException rollbackUnknownCreate(String profileName, IssuedProfileToken token, RuntimeException failure) {
        try {
            tokens.revokeUnconfirmed(token.tokenId());
            if (!removeUnconfirmed(profileName)) {
                return failure;
            }
        } catch (RuntimeException rollbackFailure) {
            log.error("profile 만들기의 결과를 몰라 되돌리려 했으나 실패했다 profile={}", profileName, rollbackFailure);
            return failure;
        }
        return new ApiException(
            ErrorCode.HERMES_PROVISION_FAILED,
            "could not confirm the Hermes profile was created; it was removed",
            failure);
    }


    /**
     * 앞선 시도가 만들다 남긴 profile 이 있으면 거둔다. 남아 있으면 그 이름으로 다시 만들 수 없다.
     *
     * <p>거두지 못해도 이어 간다. 이름이 정말 막혀 있으면 이미 쓰이는 이름이라고 알린다.
     */
    private void removeAbandoned(String profileName) {
        if (tokens.hasUnconfirmedCreate(profileName)) {
            log.info("앞서 끝내지 못한 만들기가 있어 남은 profile 을 거둔다 profile={}", profileName);
            removeUnconfirmed(profileName);
        }
    }


    /**
     * 앞선 만들기가 남긴 profile 을 지우고, 지웠으면 그 기록을 닫는다.
     *
     * <p>기록은 만들기 전에 그 이름이 비어 있던 시도에만 남는다. 그래도 폐기하지 않은 토큰이나 key 파일이 있으면 누가 쓰는 profile 이므로
     * 지우지 않는다. key 파일은 만들기의 마지막에 쓰고, 거둘 때는 profile 을 지운 뒤에야 지운다. 사람이 Hermes 에서 직접 만든 profile 은
     * 관리 표식이 없어 대시보드 plugin 이 지우기를 거절한다.
     */
    private boolean removeUnconfirmed(String profileName) {
        if (tokens.hasLiveToken(profileName) || keyStore.exists(profileName) || !removeProfile(profileName)) {
            return false;
        }
        tokens.settleUnconfirmed(profileName);
        return true;
    }


    private void recordAbandoned(String profileName, IssuedProfileToken token) {
        try {
            tokens.revokeUnconfirmed(token.tokenId());
        } catch (RuntimeException recordFailure) {
            log.error("지우지 못한 profile 을 기록하려 했으나 그것도 실패했다. 다음 시도가 거두지 못한다 profile={}",
                profileName, recordFailure);
        }
    }


    private void revokeIssued(String profileName, IssuedProfileToken token) {
        try {
            tokens.revokeIssued(token.tokenId());
        } catch (RuntimeException revokeFailure) {
            log.error("profile 을 만들지 못해 발급한 MCP 토큰을 폐기하려 했으나 그것도 실패했다. 쓰이지 않을 토큰이 남는다 profile={}",
                profileName, revokeFailure);
        }
    }


    private boolean revokeTokens(String profileName) {
        try {
            tokens.revokeAllFor(profileName);
            return true;
        } catch (RuntimeException rollbackFailure) {
            log.error(
                "profile 을 만들다 실패해 MCP 토큰을 폐기하려 했으나 그것도 실패했다. 쓰이지 않을 토큰이 남는다 profile={}",
                profileName,
                rollbackFailure);
            return false;
        }
    }


    private boolean removeKey(String profileName) {
        try {
            keyStore.delete(profileName);
            return true;
        } catch (RuntimeException rollbackFailure) {
            log.error(
                "profile 을 만들다 실패해 key 파일을 거두려 했으나 그것도 실패했다. 그 이름으로 다시 만들 수 없다 profile={}",
                profileName,
                rollbackFailure);
            return false;
        }
    }


    private boolean removeProfile(String profileName) {
        try {
            dashboard.deleteProfile(profileName);
            return true;
        } catch (RuntimeException rollbackFailure) {
            log.error(
                "profile 을 만들다 실패해 되돌리려 했으나 그것도 실패했다. 반만 만들어진 profile 이 남는다 profile={}",
                profileName,
                rollbackFailure);
            return false;
        }
    }
}
