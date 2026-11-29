package com.bifos.assistant.shared.net;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

public record PinnedResponse(int status, Map<String, String> headers, InputStream body)
    implements
        AutoCloseable {
    @Override
    public void close() throws IOException {
        body.close();
    }
}
