package ru.morhollow.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class BridgeHttp {
    private static final int MAX_RESPONSE_BYTES = 16_384;
    private final String base;
    private final String secret;

    BridgeHttp(int port, String secret) {
        this(localUrl(port), secret);
    }

    static String localUrl(int port) {
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("Invalid bridge port");
        }
        return "http://127.0.0.1:" + port + "/v1";
    }

    BridgeHttp(String url, String secret) {
        if (secret == null || secret.length() < 32 || secret.length() > 400
                || !secret.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid bridge secret");
        }

        final URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid bridge URL", exception);
        }

        String host = uri.getHost();
        String scheme = uri.getScheme();
        boolean loopback = "127.0.0.1".equals(host)
                || "localhost".equalsIgnoreCase(host)
                || "[::1]".equals(host);
        String path = uri.getRawPath();

        if (host == null || path == null || path.contains("..")
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65_535
                || !path.matches("/[A-Za-z0-9_./-]*v1/?")
                || !("https".equalsIgnoreCase(scheme)
                    || ("http".equalsIgnoreCase(scheme) && loopback))) {
            throw new IllegalArgumentException(
                    "Use an HTTPS /v1 endpoint, or loopback HTTP for local testing");
        }

        this.base = uri.toString().replaceAll("/+$", "") + "/";
        this.secret = secret;
    }

    String post(String route, Map<String, String> parameters) throws IOException {
        if (!route.matches("status|link|chat|poll")) {
            throw new IllegalArgumentException("Invalid route");
        }

        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            if (!form.isEmpty()) {
                form.append('&');
            }
            form.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            form.append('=');
            form.append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }

        byte[] body = form.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) URI.create(base + route)
                .toURL().openConnection(Proxy.NO_PROXY);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(2_500);
            connection.setReadTimeout(6_000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + secret);
            connection.setRequestProperty(
                    "Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);

            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }

            int status = connection.getResponseCode();
            boolean expectedLinkRejection = "link".equals(route)
                    && status >= 400 && status < 500 && status != 401 && status != 403;
            if ((status < 200 || status >= 300) && !expectedLinkRejection) {
                throw new IOException("Bridge HTTP " + status);
            }

            InputStream response = status >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            if (response == null) {
                return "HTTP " + status;
            }

            try (InputStream input = response;
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1_024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (output.size() + read > MAX_RESPONSE_BYTES) {
                        throw new IOException("Bridge response too large");
                    }
                    output.write(buffer, 0, read);
                }
                return output.toString(StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
