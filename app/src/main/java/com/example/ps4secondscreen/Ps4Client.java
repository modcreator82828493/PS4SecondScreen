package com.example.ps4secondscreen;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Локальное обнаружение PS4 по UDP (то же самое, что делают приложения «PS4 Second Screen» и Remote Play).
 * Только java.net, без Android, поэтому класс можно проверять обычным javac.
 *
 * SRCH   -> PS4 отвечает "HTTP/1.1 200 Ok" (включена) или "HTTP/1.1 620 Server Standby" (режим покоя).
 * WAKEUP -> будит PS4 в режиме покоя, нужен user-credential своей учётной записи.
 */
public final class Ps4Client {
    public static final int PS4_PORT = 987;
    public static final int LOCAL_PORT = 9303;
    public static final String PROTOCOL_VERSION = "00020020";

    private Ps4Client() {}

    /** Состояние одной консоли. */
    public static final class Info {
        public String address = "";
        public String hostId = "";
        public String hostType = "PS4";
        public String hostName = "PS4";
        public String systemVersion = "";
        public String appName = "";
        public String titleId = "";
        public int requestPort;
        public int statusCode;      // 200 включена, 620 режим покоя
        public String statusText = "";

        public boolean isOn() { return statusCode == 200; }
        public boolean isStandby() { return statusCode == 620; }
        public boolean hasApp() { return appName != null && !appName.isEmpty(); }

        @Override
        public String toString() {
            return hostName + " (" + address + ") " + statusCode + " " + statusText;
        }
    }

    // ------------------------------------------------------------------ пакеты

    public static String buildSearch() {
        return "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:" + PROTOCOL_VERSION + "\n";
    }

    public static String buildWake(String credential) {
        return "WAKEUP * HTTP/1.1\nclient-type:a\nauth-type:C\nuser-credential:" + credential
                + "\ndevice-discovery-protocol-version:" + PROTOCOL_VERSION + "\n";
    }

    /** Разбор ответа PS4. Возвращает null, если это не ответ консоли. */
    public static Info parse(String response, String fromAddress) {
        if (response == null) return null;
        String[] lines = response.split("\r?\n");
        if (lines.length == 0 || !lines[0].startsWith("HTTP/1.1 ")) return null;

        Info info = new Info();
        info.address = fromAddress;
        String[] first = lines[0].split(" ", 3);
        try {
            info.statusCode = Integer.parseInt(first[1].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        info.statusText = first.length > 2 ? first[2].trim() : "";

        Map<String, String> h = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int c = lines[i].indexOf(':');
            if (c <= 0) continue;
            h.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
        }
        info.hostId = get(h, "host-id", "");
        info.hostType = get(h, "host-type", "PS4");
        info.hostName = get(h, "host-name", "PS4");
        info.systemVersion = get(h, "system-version", "");
        info.appName = get(h, "running-app-name", "");
        info.titleId = get(h, "running-app-titleid", "");
        try {
            info.requestPort = Integer.parseInt(get(h, "host-request-port", "0"));
        } catch (NumberFormatException e) {
            info.requestPort = 0;
        }
        return info;
    }

    private static String get(Map<String, String> m, String k, String def) {
        String v = m.get(k);
        return v == null ? def : v;
    }

    // ------------------------------------------------------------------ сеть

    private static DatagramSocket openSocket(int localPort) throws IOException {
        DatagramSocket s = new DatagramSocket(null);
        s.setReuseAddress(true);
        try {
            s.bind(new InetSocketAddress(localPort));
        } catch (IOException e) {
            // порт занят, берём любой свободный: PS4 отвечает на порт, с которого пришёл запрос
            s.close();
            s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(0));
        }
        s.setBroadcast(true);
        return s;
    }

    /**
     * Ищет консоли. target: адрес консоли или "255.255.255.255" для поиска по всей сети.
     * Ждёт timeoutMs и собирает все ответы (по одной записи на host-id).
     */
    public static List<Info> search(String target, int port, int localPort, int timeoutMs) {
        Map<String, Info> found = new LinkedHashMap<>();
        DatagramSocket s = null;
        try {
            s = openSocket(localPort);
            byte[] out = buildSearch().getBytes(StandardCharsets.US_ASCII);
            s.send(new DatagramPacket(out, out.length, InetAddress.getByName(target), port));

            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[2048];
            while (true) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                s.setSoTimeout((int) left);
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    s.receive(p);
                } catch (SocketTimeoutException e) {
                    break;
                }
                String text = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                Info info = parse(text, p.getAddress().getHostAddress());
                if (info != null) {
                    String key = info.hostId.isEmpty() ? info.address : info.hostId;
                    found.put(key, info);
                }
            }
        } catch (IOException e) {
            // нет сети или запрещён broadcast: вернём то, что нашли
        } finally {
            if (s != null) s.close();
        }
        return new ArrayList<>(found.values());
    }

    /** Состояние одной известной консоли (SRCH напрямую по IP). null, если не ответила. */
    public static Info status(String ip, int port, int localPort, int timeoutMs) {
        List<Info> r = search(ip, port, localPort, timeoutMs);
        return r.isEmpty() ? null : r.get(0);
    }

    /** Разбудить консоль. Возвращает false, если credential неверный по формату или нет сети. */
    public static boolean wake(String ip, int port, int localPort, String credential) {
        if (credential == null || !credential.trim().matches("[0-9A-Za-z]{6,64}")) return false;
        DatagramSocket s = null;
        try {
            s = openSocket(localPort);
            byte[] out = buildWake(credential.trim()).getBytes(StandardCharsets.US_ASCII);
            InetAddress a = InetAddress.getByName(ip);
            // PS4 в режиме покоя иногда слышит только повторы
            for (int i = 0; i < 3; i++) {
                s.send(new DatagramPacket(out, out.length, a, port));
                try {
                    Thread.sleep(150);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            if (s != null) s.close();
        }
    }
}
