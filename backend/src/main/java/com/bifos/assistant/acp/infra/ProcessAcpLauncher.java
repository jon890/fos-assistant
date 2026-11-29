package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;
import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 설정의 명령으로 런타임을 자식 프로세스로 띄운다. 셸을 거치지 않는다.
 *
 * <p>표준 오류는 버린다. 런타임이 그곳에 프롬프트나 토큰을 적을 수 있어 Control Plane 로그로 옮기지 않는다.
 */
@Component
public class ProcessAcpLauncher implements AcpLauncher {

    /** 격리 단위는 Control Plane 이 만든 값이지만, 명령 인자와 경로에 들어가므로 모양을 한 번 더 본다. */
    private static final Pattern UNIT = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    static final String UNIT_PLACEHOLDER = "{unit}";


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
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
            // Control Plane 의 환경 변수에는 비밀값이 있다. 물려주지 않는다. 런타임에 필요한 환경은 명령이 정한다
            builder.environment().clear();
            Process process = builder.start();
            return new AcpTransport(process.getInputStream(), process.getOutputStream(), process::destroyForcibly);
        } catch (IOException ex) {
            throw new AcpException("could not start the runtime process", ex);
        }
    }
}
