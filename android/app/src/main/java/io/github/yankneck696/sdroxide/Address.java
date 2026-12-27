package io.github.yankneck696.sdroxide;

import java.net.URI;

/** Where an SDRoxide TCI server is, read from what an operator types. */
final class Address {
    static final int DEFAULT_PORT = 50001;

    final String host;
    final int port;

    private Address(String host, int port) {
        this.host = host;
        this.port = port;
    }

    /**
     * Takes {@code host} or {@code host:port}, with or without {@code ws://}.
     *
     * @throws IllegalArgumentException if it is neither, with words for the operator
     */
    static Address parse(String typed) {
        String s = typed.trim();
        if (s.isEmpty()) throw new IllegalArgumentException("Enter the computer's address");
        if (!s.contains("://")) s = "ws://" + s;
        if (!s.startsWith("ws://")) throw new IllegalArgumentException("Enter just the address and port");
        URI u;
        try {
            u = new URI(s);
        } catch (Exception e) {
            throw new IllegalArgumentException("That address isn't valid");
        }
        String host = u.getHost();
        if (host == null || host.isEmpty() || u.getPort() > 65535 || u.getPort() == 0)
            throw new IllegalArgumentException("That address isn't valid");
        return new Address(host, u.getPort() > 0 ? u.getPort() : DEFAULT_PORT);
    }

    /** The host without the brackets an IPv6 literal wears in a URL. */
    String dialHost() {
        return host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
    }

    @Override
    public String toString() {
        return host + (port == DEFAULT_PORT ? "" : ":" + port);
    }
}
