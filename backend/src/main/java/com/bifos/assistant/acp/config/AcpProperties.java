package com.bifos.assistant.acp.config;

import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Agent Client Protocol(ACP)로 붙이는 런타임의 설정이다(docs/features/runtime-abstraction/design.md 의 「ACP 구현」).
 *
 * <p>런타임을 어디에 어떤 권한으로 띄우는지는 운영이 {@code command} 로 정한다. 값은 우리 환경의 것이라 이 저장소가 기본값을 두지 않는다.
 *
 * @param enabled ACP 런타임 전체를 켜는가. 꺼져 있으면 구현 빈이 없어 그 런타임의 실행은 실패로 기록된다
 * @param handshakeTimeout 프로세스를 띄운 뒤 initialize 와 세션 열기 한 번을 기다리는 한도
 * @param runTimeout 사람이 답을 기다리는 실행의 한도. 설정 파일이 {@code hermes.run-timeout} 과 같은 값을 준다
 * @param backgroundRunTimeout 사람이 기다리지 않는 실행의 한도. 설정 파일이 {@code hermes.background-run-timeout} 과 같은 값을 준다
 * @param runtimes 런타임 종류마다 띄우는 방법
 */
@Validated
@ConfigurationProperties(prefix = "assistant.runtime.acp")
public record AcpProperties(
    Boolean enabled,
    Duration handshakeTimeout,
    Duration runTimeout,
    Duration backgroundRunTimeout,
    Map<RuntimeKind, Launch> runtimes) {

    public AcpProperties {
        enabled = enabled != null && enabled;
        handshakeTimeout = handshakeTimeout == null ? Duration.ofSeconds(60) : handshakeTimeout;
        runTimeout = runTimeout == null ? Duration.ofMinutes(5) : runTimeout;
        backgroundRunTimeout = backgroundRunTimeout == null ? Duration.ofMinutes(20) : backgroundRunTimeout;
        backgroundRunTimeout = backgroundRunTimeout.compareTo(runTimeout) < 0 ? runTimeout : backgroundRunTimeout;
        runtimes = runtimes == null ? Map.of() : Map.copyOf(runtimes);
    }


    /**
     * 런타임 하나를 띄우는 방법이다.
     *
     * @param command 프로세스를 띄우는 명령과 인자. 셸을 거치지 않는다. {@code {unit}} 은 격리 단위로 바뀐다
     * @param cwd 세션을 열 때 런타임에 알리는 작업 디렉터리. 런타임이 보는 절대 경로이고 {@code {unit}} 은 격리 단위로 바뀐다
     * @param model 런타임 설정에 적은 모델 이름. ACP 응답에 모델이 없는 런타임의 실행 기록에 이 값을 적는다. 비우면 {@code unknown} 이다
     * @param provider 그 모델의 provider 이름. 비우면 {@code unknown} 이다
     * @param imageAsResource 사진을 {@code image} 블록이 아니라 {@code resource} 블록의 {@code blob} 으로 보내는가. 이미지 입력을
     * 알리지 않으면서 이 모양은 받는 런타임에서 켠다
     * @param usageFile Control Plane 이 읽는 그 런타임의 사용량 기록 파일 자리. ACP 응답에 토큰을 넣지 않는 런타임(ZeroClaw)만 쓴다.
     * {@code {unit}} 은 격리 단위로 바뀐다. 비우면 그 런타임의 실행 기록에 토큰을 읽지 못했다고 표시한다
     */
    public record Launch(
        List<String> command, String cwd, String model, String provider, Boolean imageAsResource, String usageFile) {


        static final String UNKNOWN = "unknown";

        public Launch {
            command = command == null ? List.of() : List.copyOf(command);
            imageAsResource = imageAsResource != null && imageAsResource;
            // 비워 두면 실행 기록이 대화가 고른 모델로 채워진다. 런타임은 그 모델을 받지 않으므로 모른다고 적는다
            model = model == null || model.isBlank() ? UNKNOWN : model;
            provider = provider == null || provider.isBlank() ? UNKNOWN : provider;
        }
    }
}
