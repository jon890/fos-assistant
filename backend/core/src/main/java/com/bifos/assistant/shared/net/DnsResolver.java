package com.bifos.assistant.shared.net;

import java.net.InetAddress;

public interface DnsResolver {
    InetAddress[] resolve(String host) throws Exception;
}
