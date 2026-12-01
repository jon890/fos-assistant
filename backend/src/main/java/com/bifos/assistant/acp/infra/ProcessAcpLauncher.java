package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 설정의 명령으로 런타임을 자식 프로세스로 띄운다. 셸을 거치지 않는다.
 *
 * <p>표준 오류는 {@link AcpProcessWatch} 가 끝까지 읽고, 프로세스가 끝나면 종료 코드와 줄 수를 로그에 남긴다. 런타임이 그곳에
 * 프롬프트나 토큰을 적을 수 있어 내용은 DEBUG 에만 남긴다.
 */
@Component
@RequiredArgsConstructor
public class ProcessAcpLauncher implements AcpLauncher {

    /** 격리 단위는 Control Plane 이 만든 값이지만, 명령 인자와 경로에 들어가므로 모양을 한 번 더 본다. */
    private static final Pattern UNIT = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    static final String UNIT_PLACEHOLDER = "{unit}";

    /** 출력을 닫은 런타임이 스스로 끝나기를 기다리는 시간이다. */
    private static final Duration EXIT_GRACE = Duration.ofSeconds(5);

    private final BackgroundTasks tasks;


    @Override
    public AcpTransport launch(AcpProperties.Launch launch, String unit) {
        if (launch == null || launch.command().isEmpty()) {
            throw new AcpException(null, "no launch command is configured for this runtime");
        }
        if (!UNIT.matcher(unit).matches()) {
            throw new AcpException(null, "the runtime unit has an unexpected shape");
        }
        List<String> command = launch.command().stream().map(part -> part.replace(UNIT_PLACEHOLDER, unit)).toList();
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            // Control Plane 의 환경 변수에는 비밀값이 있다. 물려주지 않는다. 런타임에 필요한 환경은 명령이 정한다
            builder.environment().clear();
            Process process = builder.start();
            AtomicBoolean stopped = new AtomicBoolean();
            tasks.start("acp-stderr-" + unit, new AcpProcessWatch(unit, process.getErrorStream(), process::waitFor, stopped::get));
            return new AcpTransport(process.getInputStream(), process.getOutputStream(), () -> {
                stopped.set(true);
                process.destroyForcibly();
            }, () -> endAfterGrace(process));
        } catch (IOException ex) {
            throw new AcpException("could not start the runtime process", ex);
        }
    }


    /**
     * 런타임이 출력을 닫았으면 곧 스스로 끝난다. 바로 강제로 끝내면 종료 코드가 런타임이 낸 값 대신 강제 종료 값으로 남으므로, 잠시 기다려도
     * 끝나지 않을 때만 강제로 끝낸다. 읽는 스레드를 붙잡지 않게 기다리지 않고 돌아온다.
     */
    private static void endAfterGrace(Process process) {
        process.onExit().orTimeout(EXIT_GRACE.toMillis(), TimeUnit.MILLISECONDS).exceptionally(timeout -> {
            process.destroyForcibly();
            return process;
        });
    }
}
