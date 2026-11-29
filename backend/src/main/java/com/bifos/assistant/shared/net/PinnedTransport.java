package com.bifos.assistant.shared.net;

import java.io.IOException;
import java.net.InetAddress;

/**
 * 고정한 IP 로 HTTPS 요청 하나를 보낸다. 고정한 IP 로 연결하고 SNI 와 {@code Host} 는 원래 이름을 쓴다.
 *
 * <p>200 이 아닌 답도 상태와 머리를 그대로 돌려준다. 넘기기를 부르는 쪽이 따라간다.
 */
@FunctionalInterface
public interface PinnedTransport {

    PinnedResponse get(InetAddress address, String host, PinnedRequest request, SocketCancellation cancellation)
        throws IOException;
}
