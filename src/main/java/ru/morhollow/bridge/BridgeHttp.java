/*
 * Decompiled with https://jar.tools
 */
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
import java.util.Iterator;
import java.util.Map;

final class BridgeHttp {
    private final String base;
    private final String secret;

    BridgeHttp(int var1, String var2) {
        this((String)BridgeHttp.localUrl(var1), var2);
    }

    static String localUrl(int var0) {
        return "http://127.0.0.1:" + var0 + "/v1";
    }

    BridgeHttp(String var1, String var2) {
        if ((var2 == null) || ((var2.length() < 32) || ((var2.length() > 400) || (!(var2.matches("[A-Za-z0-9_-]+")))))) {
            throw new IllegalArgumentException("Invalid bridge secret");
        }
        URI var3;
        try {
            var3 = URI.create(var1);
        }
        catch (IllegalArgumentException e4) {
            throw new IllegalArgumentException("Invalid bridge URL", e4);
        }
        String var4 = var3.getHost();
        String var5 = var3.getScheme();
        int var6 = ("127.0.0.1".equals(var4)) || (("localhost".equalsIgnoreCase(var4)) || (!(!"[::1]".equals(var4)))) ? 1 : 0;
        if ((var4 == null) || ((var3.getRawPath() == null) || ((var3.getRawPath().contains("..")) || ((var3.getRawUserInfo() != null) || ((var3.getRawQuery() != null) || ((var3.getRawFragment() != null) || (("https".equalsIgnoreCase(var5)) ? ((var3.getPort() > 65535) || ((var3.getPort() == 0) || (!(var3.getRawPath().matches("/[A-Za-z0-9_./-]*v1/?"))))) : ((!"http".equalsIgnoreCase(var5)) || ((var6 == 0) || ((var3.getPort() > 65535) || ((var3.getPort() == 0) || (!(var3.getRawPath().matches("/[A-Za-z0-9_./-]*v1/?")))))))))))))) {
            throw new IllegalArgumentException("Use an HTTPS /v1 endpoint, or loopback HTTP for local testing");
        }
        this.base = var3.toString().replaceAll("/+$", "") + "/";
        this.secret = var2;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    String post(String var1, Map<String, String> var2) throws IOException {
        if (!var1.matches("status|link|chat|poll")) {
            throw new IllegalArgumentException("Invalid route");
        }
        StringBuilder var3 = new StringBuilder();
        Iterator var4 = var2.entrySet().iterator();
        while (true) {
            if (!var4.hasNext()) break;
            Map.Entry var5 = (Map.Entry)var4.next();
            if (var3.length() > 0) {
                var3.append('&');
            }
            var3.append(URLEncoder.encode((String)var5.getKey(), StandardCharsets.UTF_8));
            var3.append('=');
            var3.append(URLEncoder.encode((String)var5.getValue(), StandardCharsets.UTF_8));
        }
        byte[] var4Reuse0 = var3.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection var5Reuse1 = (HttpURLConnection)URI.create(this.base + var1).toURL().openConnection(Proxy.NO_PROXY);
        try {
            var5Reuse1.setInstanceFollowRedirects(false);
            var5Reuse1.setConnectTimeout(2500);
            var5Reuse1.setReadTimeout(6000);
            var5Reuse1.setRequestMethod("POST");
            var5Reuse1.setRequestProperty("Authorization", "Bearer " + this.secret);
            var5Reuse1.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            var5Reuse1.setDoOutput(true);
            var5Reuse1.setFixedLengthStreamingMode(var4Reuse0.length);
            OutputStream var6 = var5Reuse1.getOutputStream();
            try {
                var6.write(var4Reuse0);
            }
            catch (Throwable e7) {
                if (var6 != null) {
                    try {
                        var6.close();
                    }
                    catch (Throwable e8) {
                        e7.addSuppressed(e8);
                    }
                }
                throw e7;
            }
            if (var6 != null) {
                var6.close();
            }
            var6 = var5Reuse1.getResponseCode();
            if ((var6 < 200) ? ((!var1.equals("link")) || ((var6 < 400) || ((var6 >= 500) || ((var6 == 401) || (!(var6 != 403)))))) : (!(var6 < 300) && ((!var1.equals("link")) || ((var6 < 400) || ((var6 >= 500) || ((var6 == 401) || (!(var6 != 403)))))))) {
                throw new IOException("Bridge HTTP " + var6);
            }
            InputStream var7 = var6 >= 400 ? var5Reuse1.getErrorStream() : var5Reuse1.getInputStream();
            if (var7 == null) {
                String var8 = "HTTP " + var6;
                var5Reuse1.disconnect();
                return var8;
            }
            InputStream var8 = var7;
            ByteArrayOutputStream var9;
            try {
                var9 = new ByteArrayOutputStream();
                String var12;
                try {
                    byte[] var10 = new byte[1024];
                    while (true) {
                        int tmp2 = var8.read(var10);
                        int var11 = tmp2;
                        if (tmp2 == -1) break;
                        if (var9.size() + var11 > 16384) {
                            throw new IOException("Response too large");
                        }
                        var9.write(var10, 0, var11);
                    }
                    var12 = new String(var9.toByteArray(), StandardCharsets.UTF_8);
                }
                catch (Throwable e10) {
                    try {
                        var9.close();
                    }
                    catch (Throwable e11) {
                        e10.addSuppressed(e11);
                    }
                    throw e10;
                }
                var9.close();
                if (var8 != null) {
                    var8.close();
                }
                var5Reuse1.disconnect();
                return var12;
            }
            catch (Throwable e9) {
                if (var8 != null) {
                    try {
                        var8.close();
                    }
                    catch (Throwable e10) {
                        e9.addSuppressed(e10);
                    }
                }
                throw e9;
            }
        }
        finally {
            var5Reuse1.disconnect();
        }
    }
}
