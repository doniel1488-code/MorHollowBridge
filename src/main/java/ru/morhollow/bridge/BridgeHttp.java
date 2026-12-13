package ru.morhollow.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.StringJoiner;

final class BridgeHttp {
    private final String baseUrl;
    private final String secret;

    BridgeHttp(String url, String secret) {
        if (secret == null || !secret.matches("[A-Za-z0-9_-]{32,400}")) {
            throw new IllegalArgumentException("bridge-secret must contain 32-400 URL-safe ASCII characters");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid bridge-url", ex);
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        String path = uri.getRawPath();
        boolean localHttp = "http".equalsIgnoreCase(scheme) && host != null
                && (host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost") || host.equals("::1"));
        boolean secureHttps = "https".equalsIgnoreCase(scheme);
        if ((!localHttp && !secureHttps) || path == null || !path.matches("/[A-Za-z0-9_./-]*v1/?")
                || path.contains("..") || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("Use HTTPS /v1 endpoint, or loopback HTTP for local testing");
        }
        this.baseUrl = uri.toString().replaceAll("/+$", "");
        this.secret = secret;
    }

    static String localUrl(int port) {
        return "http://127.0.0.1:" + port + "/v1";
    }

    Response post(String route, Map<String, String> fields) throws IOException {
        if (!route.matches("status|link|chat|poll")) throw new IllegalArgumentException("Unsupported bridge route");
        StringJoiner body = new StringJoiner("&");
        fields.forEach((key, value) -> body.add(encode(key) + "=" + encode(value)));
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) URI.create(baseUrl + "/" + route)
                .toURL().openConnection(Proxy.NO_PROXY);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(6000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + secret);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            connection.setRequestProperty("Accept", "text/plain, application/json");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (var output = connection.getOutputStream()) {
                output.write(bytes);
            }
            int status = connection.getResponseCode();
            var stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String response = "";
            if (stream != null) {
                try (var input = stream; var output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        if (output.size() + read > 16_384) throw new IOException("Bridge response too large");
                        output.write(buffer, 0, read);
                    }
                    response = output.toString(StandardCharsets.UTF_8);
                }
            }
            return new Response(status, response);
        } finally {
            connection.disconnect();
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    record Response(int statusCode, String body) {
        boolean successful() { return statusCode >= 200 && statusCode < 300; }
    }
}
