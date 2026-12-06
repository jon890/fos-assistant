package com.bifos.assistant.chat.artifact.infra;

import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.SocketCancellation;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;

public interface ArtifactSourceTransport {
    PinnedResponse get(
        InetAddress address,
        String originalHost,
        URI source,
        Duration connectTimeout,
        Duration readTimeout,
        SocketCancellation cancellation)
        throws IOException;
}
