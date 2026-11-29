package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;

/** 격리 단위 하나의 런타임 프로세스를 띄운다. */
public interface AcpLauncher {

    /** 띄우지 못하면 {@link AcpException} 을 던진다. */
    AcpTransport launch(AcpProperties.Launch launch, String unit);
}
