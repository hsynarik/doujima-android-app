package com.ccg.doujima;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class EspFinder {

    public interface Callback {
        void onProgress(String status);
        void onFound(String baseUrl, String ip, String source);
        void onNotFound(boolean hotspotActive, String detail);
    }

    public static boolean isHotspotInterfaceActive() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return false;
            for (NetworkInterface nif : Collections.list(ifaces)) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName().toLowerCase();
                // Samsung Galaxy S23 One UI uses swlan0 / ap0 / wlan2 / softap0 for Mobile Hotspot
                if (name.startsWith("swlan") || name.startsWith("ap") || name.startsWith("softap")
                        || name.equals("wlan1") || name.equals("wlan2")) {
                    for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                        if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static List<String> getLocalIpv4Subnets() {
        Set<String> prefixes = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return new ArrayList<>();
            for (NetworkInterface nif : Collections.list(ifaces)) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName().toLowerCase();
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) {
                    continue; // Skip cellular/VPN
                }
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip != null) {
                            int lastDot = ip.lastIndexOf('.');
                            if (lastDot > 0) {
                                prefixes.add(ip.substring(0, lastDot + 1));
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(prefixes);
    }

    public static boolean probeDoujimaApi(String ip, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + "/api/telemetry");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code == 200) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line = br.readLine();
                    return line != null && line.contains("\"maxD\"") && line.contains("\"raw\"");
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return false;
    }

    private static boolean tcpPort80Open(String ip, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, 80), timeoutMs);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String discoverViaNsd(Context ctx) {
        AtomicReference<String> foundIp = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);
        NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return null;

        WifiManager.MulticastLock mlock = null;
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                mlock = wm.createMulticastLock("doujima_mdns");
                mlock.setReferenceCounted(false);
                mlock.acquire();
            }
        } catch (Exception ignored) {
        }

        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String regType) {}
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) { latch.countDown(); }
            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
            @Override public void onDiscoveryStopped(String serviceType) {}
            @Override public void onServiceLost(NsdServiceInfo serviceInfo) {}

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                String sname = serviceInfo.getServiceName();
                if (sname != null && sname.toLowerCase().contains("doujima")) {
                    try {
                        nsd.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                            @Override public void onResolveFailed(NsdServiceInfo si, int err) {}
                            @Override
                            public void onServiceResolved(NsdServiceInfo si) {
                                InetAddress host = si.getHost();
                                if (host instanceof Inet4Address && host.getHostAddress() != null) {
                                    foundIp.compareAndSet(null, host.getHostAddress());
                                    latch.countDown();
                                }
                            }
                        });
                    } catch (Exception ignored) {
                    }
                }
            }
        };

        try {
            nsd.discoverServices("_http._tcp.", NsdManager.PROTOCOL_DNS_SD, listener);
            latch.await(1600, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try { nsd.stopServiceDiscovery(listener); } catch (Exception ignored) {}
            if (mlock != null && mlock.isHeld()) {
                try { mlock.release(); } catch (Exception ignored) {}
            }
        }
        return foundIp.get();
    }

    public static void findAsync(Context ctx, String lastIp, Callback cb) {
        new Thread(() -> {
            // 1. Last saved IP (fastest instant reconnect!)
            if (lastIp != null && !lastIp.isEmpty()) {
                cb.onProgress("Son bilinen IP kontrol ediliyor (" + lastIp + ")...");
                if (probeDoujimaApi(lastIp, 650)) {
                    cb.onFound("http://" + lastIp + "/", lastIp, "Kayıtlı IP");
                    return;
                }
            }

            // 2. Standalone AP direct IP (if connected to doujima1/2 Wi-Fi)
            cb.onProgress("AP (192.168.4.1) ve doujima.local taranıyor...");
            if (probeDoujimaApi("192.168.4.1", 550)) {
                cb.onFound("http://192.168.4.1/", "192.168.4.1", "Doujima1/2 AP");
                return;
            }

            // 3. Direct mDNS hostname lookup + Android NsdManager
            try {
                InetAddress mdnsAddr = InetAddress.getByName("doujima.local");
                if (mdnsAddr instanceof Inet4Address && mdnsAddr.getHostAddress() != null) {
                    String ip = mdnsAddr.getHostAddress();
                    if (probeDoujimaApi(ip, 800)) {
                        cb.onFound("http://" + ip + "/", ip, "mDNS");
                        return;
                    }
                }
            } catch (Exception ignored) {
            }

            String nsdIp = discoverViaNsd(ctx);
            if (nsdIp != null && probeDoujimaApi(nsdIp, 800)) {
                cb.onFound("http://" + nsdIp + "/", nsdIp, "mDNS (NSD)");
                return;
            }

            // 4. Parallel local Hotspot / Wi-Fi /24 subnet sweep (finds ESP32 on S23 Hotspot in < 1s!)
            List<String> subnets = getLocalIpv4Subnets();
            boolean hotspotUp = isHotspotInterfaceActive();
            if (!subnets.isEmpty()) {
                cb.onProgress("Hotspot / yerel ağ taranıyor (" + subnets.get(0) + "x)...");
                AtomicReference<String> hitIp = new AtomicReference<>(null);
                ExecutorService pool = Executors.newFixedThreadPool(36);
                for (String prefix : subnets) {
                    for (int host = 1; host <= 254; host++) {
                        final String candidate = prefix + host;
                        pool.submit(() -> {
                            if (hitIp.get() != null) return;
                            if (tcpPort80Open(candidate, 240)) {
                                if (probeDoujimaApi(candidate, 500)) {
                                    hitIp.compareAndSet(null, candidate);
                                }
                            }
                        });
                    }
                }
                pool.shutdown();
                try {
                    pool.awaitTermination(3200, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                }
                pool.shutdownNow();

                if (hitIp.get() != null) {
                    String ip = hitIp.get();
                    cb.onFound("http://" + ip + "/", ip, hotspotUp ? "S23 Hotspot" : "Yerel Ağ");
                    return;
                }
            }

            if (hotspotUp) {
                cb.onNotFound(true, "S23 Hotspot açık ama Doujima1/2 henüz ağda görünmedi. ESP32'de güç olduğundan ve 2.4 GHz + WPA2/WPA3 açık olduğundan emin ol.");
            } else {
                cb.onNotFound(false, "S23 Mobil Erişim Noktası (Hotspot) kapalı görünüyor veya doujima1/2 ağına bağlı değilsin.");
            }
        }, "doujima-finder").start();
    }
}
