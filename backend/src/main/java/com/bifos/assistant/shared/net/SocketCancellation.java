package com.bifos.assistant.shared.net;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class SocketCancellation {
    private final AtomicReference<Closeable> active = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();


    public void register(Closeable closeable) {
        if (closed.get()) {
            close(closeable);
            return;
        }
        active.set(closeable);
        if (closed.get()) {
            close(active.getAndSet(null));
        }
    }


    public void close() {
        closed.set(true);
        close(active.getAndSet(null));
    }


    private static void close(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // 취소하려고 닫는 것이다. 닫기 실패는 소켓이 이미 끊겼다는 뜻이라 할 일이 없다.
            }
        }
    }
}
