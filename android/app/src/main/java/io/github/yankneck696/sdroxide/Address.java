package io.github.yankneck696.sdroxide;

import java.net.URI;

/** Where a station is, read from what an operator types. */
final class Address {
    static final int DEFAULT_PORT = 4950;

    final boolean https;
    final String host;
    final int port;
    /** Always starts and ends with a slash. */
    final String path;

    private Address(boolean https, String host, int port, String path) {
        this.https = https;
        this.host = host;
        this.port = port;
        this.path = path;
    }

    /**
     * Takes {@code host}, {@code host:port}, or a whole http(s) address.
     * A bare host, or http with no port, means sdroxide's own port 4950.
     *
     * @throws IllegalArgumentException if it is none of those
     */
    static Address parse(String typed) {
        String s = typed.trim();
        if (s.isEmpty()) throw new IllegalArgumentException("Enter the station's address");
        if (!s.contains("://")) s = "http://" + s;
        URI u;
        try {
            u = new URI(s);
        } catch (Exception e) {
            throw new IllegalArgumentException("That address isn't valid");
        }
        String scheme = u.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https"))
            throw new IllegalArgumentException("The address must start with http:// or https://");
        String host = u.getHost();
        if (host == null || host.isEmpty() || u.getPort() > 65535 || u.getPort() == 0)
            throw new IllegalArgumentException("That address isn't valid");
        boolean https = scheme.equals("https");
        int port = u.getPort() > 0 ? u.getPort() : https ? 443 : DEFAULT_PORT;
        String path = u.getRawPath() == null ? "" : u.getRawPath();
        if (path.endsWith("/index.html")) path = path.substring(0, path.length() - 10);
        if (!path.startsWith("/")) path = "/" + path;
        if (!path.endsWith("/")) path += "/";
        return new Address(https, host, port, path);
    }

    /** The host without the brackets an IPv6 literal wears in a URL. */
    String dialHost() {
        return host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
    }

    String url() {
        return (https ? "https://" : "http://") + host + ":" + port + path;
    }

    @Override
    public String toString() {
        boolean usual = port == (https ? 443 : DEFAULT_PORT);
        return (https ? "https://" : "") + host + (usual ? "" : ":" + port)
                + (path.equals("/") ? "" : path);
    }
}
