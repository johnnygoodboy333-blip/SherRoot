package com.sherroot.app;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AndroidUtils;

public class MainActivity extends android.app.Activity {

    // How long the cleanup sequence runs for. The real work is spread across
    // this window (with the rainbow LED running) so the progress is easy to follow.
    private static final long CLEANUP_TOTAL_MS = 60000L;

    private static final String[] ROOT_MANAGER_APPS = {
        "com.sukisu.nova",
        "com.topjohnwu.magisk",
        "eu.chainfire.supersu",
        "com.noshufou.android.su",
        "com.koushikdutta.superuser",
        "com.kingouser.com",
        "me.weishu.kernelsu"
    };

    private static final String[] KNOWN_ROOT_PKGS;
    static {
        KNOWN_ROOT_PKGS = new String[ROOT_MANAGER_APPS.length + 1];
        System.arraycopy(ROOT_MANAGER_APPS, 0, KNOWN_ROOT_PKGS, 0, ROOT_MANAGER_APPS.length);
        KNOWN_ROOT_PKGS[KNOWN_ROOT_PKGS.length - 1] = "tir.am.isu";
    }

    private static final String[] TMP_LEFTOVERS = {
        "/data/local/tmp/tiramisu",
        "/data/local/tmp/.tiramisu",
        "/data/local/tmp/.tcmd",
        "/data/local/tmp/run-out.txt",
        "/data/local/tmp/tiramisu-q2",
        "/data/local/tmp/mochi",
        "/data/local/tmp/mochi.log",
        "/data/local/tmp/q2.log",
        "/data/local/tmp/q2root.log",
        "/data/local/tmp/frida-server"
    };

    private static final String[] DOWNLOAD_LEFTOVERS = {
        "tiramisu.apk",
        "gilla_content_hook_embedded.js",
        "gilla_content_hook_embedded.txt",
        "test.txt"
    };

    private static final String[] SU_PATHS = {
        "su",
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/vendor/bin/su",
        "/data/adb/ksu/bin/su",
        "/debug_ramdisk/su"
    };

    private static final String RED_LED = "/sys/class/leds/red/brightness";
    private static final String GREEN_LED = "/sys/class/leds/green/brightness";
    private static final String BLUE_LED = "/sys/class/leds/blue/brightness";

    private TextView rootStatus, statusLine, log, footer, toggleDetails, adbStatus;
    private ProgressBar progress;
    private View ledPreview;
    private Button btnClean, btnRecheck, btnOpenManager, btnRemoveSelf, btnWireless, btnPair;
    private EditText pairPortField, pairCodeField;
    private LinearLayout progressGroup;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();
    private boolean isRooted = false;
    private boolean running = false;
    private boolean detailsShown = false;
    private WifiManager.MulticastLock multicastLock;

    private volatile boolean rainbowOn = false;
    private Thread rainbowThread;
    private LedWriter ledWriter;

    private interface LedWriter {
        void write(int r, int g, int b) throws Exception;
        void close();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        rootStatus = findViewById(R.id.rootStatus);
        adbStatus = findViewById(R.id.adbStatus);
        statusLine = findViewById(R.id.statusLine);
        log = findViewById(R.id.log);
        footer = findViewById(R.id.footer);
        toggleDetails = findViewById(R.id.toggleDetails);
        progress = findViewById(R.id.progress);
        ledPreview = findViewById(R.id.ledPreview);
        btnClean = findViewById(R.id.btnClean);
        btnRecheck = findViewById(R.id.btnRecheck);
        btnOpenManager = findViewById(R.id.btnOpenManager);
        btnRemoveSelf = findViewById(R.id.btnRemoveSelf);
        btnWireless = findViewById(R.id.btnWireless);
        btnPair = findViewById(R.id.btnPair);
        pairPortField = findViewById(R.id.pairPort);
        pairCodeField = findViewById(R.id.pairCode);
        progressGroup = findViewById(R.id.progressGroup);

        btnClean.setOnClickListener(v -> runCleanup());
        btnRecheck.setOnClickListener(v -> { checkRoot(); checkAdbConnection(false); });
        btnWireless.setOnClickListener(v -> openWirelessDebugging());
        btnPair.setOnClickListener(v -> pairAdb());
        btnRemoveSelf.setOnClickListener(v -> new Thread(() -> {
            String out = runShell("pm uninstall " + getPackageName() + "; echo SHERROOT_DONE");
            if (out == null || !out.contains("SHERROOT_DONE")) {
                mainHandler.post(() -> setStatus("Could not uninstall SherRoot automatically - remove it from Settings > Apps"));
            }
        }).start());
        toggleDetails.setOnClickListener(v -> {
            detailsShown = !detailsShown;
            log.setVisibility(detailsShown ? View.VISIBLE : View.GONE);
            toggleDetails.setText(detailsShown ? "HIDE DETAILS \u25B4" : "SHOW DETAILS \u25BE");
        });

        setUpTiramisuShortcutless();
        checkRoot();
        checkAdbConnection(false);
    }

    private void setUpTiramisuShortcutless() {
        // Wireless Debugging lives in Settings; btnWireless handles opening it.
    }

    @Override
    protected void onDestroy() {
        stopRainbowLed(false);
        releaseMulticastLock();
        super.onDestroy();
    }

    // ---------- Wireless debugging / ADB ----------

    private void openWirelessDebugging() {
        Intent[] candidates = {
            new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
            new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            new Intent(android.provider.Settings.ACTION_SETTINGS)
        };
        for (Intent intent : candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                setStatus("Turn on Wireless debugging, tap Pair device with Wi-Fi QR code, then enter the port + code");
                return;
            } catch (Exception ignored) {
                // try the next settings screen
            }
        }
        setStatus("Could not open Settings - open Wireless debugging from Developer options manually");
    }

    private void pairAdb() {
        String portText = pairPortField.getText().toString().trim();
        String code = pairCodeField.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (Exception e) {
            setAdbStatus("Enter the pairing port shown on the headset first");
            return;
        }
        if (code.length() < 4) {
            setAdbStatus("Enter the 6-digit pairing code shown on the headset first");
            return;
        }
        setAdbStatus("Pairing...");
        new Thread(() -> {
            acquireMulticastLock();
            try {
                AbsAdbConnectionManager manager = AdbManager.getInstance(this);
                String host = AndroidUtils.getHostIpAddress(this);
                if (host == null) host = "127.0.0.1";
                manager.setHostAddress(host);
                boolean ok = manager.pair(host, port, code);
                if (ok) {
                    try { manager.autoConnect(this, 6000); } catch (Exception ignored) {}
                    setAdbStatus(manager.isConnected()
                            ? "Wireless ADB: paired and connected"
                            : "Wireless ADB: paired - tap CLEAN UP HEADSET");
                } else {
                    setAdbStatus("Pairing failed - check the port/code and try again");
                }
            } catch (Exception e) {
                setAdbStatus("Pairing failed: " + e.getMessage());
            } finally {
                releaseMulticastLock();
            }
        }).start();
    }

    private void checkAdbConnection(boolean verbose) {
        new Thread(() -> {
            boolean connected = ensureAdbConnected();
            mainHandler.post(() -> {
                if (connected) setAdbStatus("Wireless ADB: connected");
                else if (verbose) setAdbStatus("Wireless ADB: not connected - pair above");
            });
        }).start();
    }

    private boolean ensureAdbConnected() {
        try {
            AbsAdbConnectionManager manager = AdbManager.getInstance(this);
            if (manager.isConnected()) return true;
            acquireMulticastLock();
            try {
                return manager.autoConnect(this, 6000);
            } catch (AdbPairingRequiredException e) {
                return false;
            } catch (Exception e) {
                return false;
            } finally {
                releaseMulticastLock();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private void acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wifi != null) multicastLock = wifi.createMulticastLock("sherroot-adb-mdns");
            }
            if (multicastLock != null && !multicastLock.isHeld()) multicastLock.acquire();
        } catch (Exception ignored) {}
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        } catch (Exception ignored) {}
    }

    private String runAdbShell(String cmd) {
        try {
            AbsAdbConnectionManager manager = AdbManager.getInstance(this);
            if (!manager.isConnected() && !ensureAdbConnected()) return null;
            try (AdbStream stream = manager.openStream("shell:" + cmd);
                 InputStream in = stream.openInputStream()) {
                StringBuilder sb = new StringBuilder();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                return sb.toString();
            }
        } catch (Exception e) {
            logLine("ADB shell failed: " + e.getMessage());
            return null;
        }
    }

    /** Runs a shell command as root when available, otherwise over wireless ADB. */
    private String runShell(String cmd) {
        if (isRooted) {
            String out = runAsRootCaptureOutput(cmd);
            if (out != null) return out;
        }
        return runAdbShell(cmd);
    }

    private boolean shellAvailable() {
        return isRooted || ensureAdbConnected();
    }

    // ---------- Cleanup (about a minute, with rainbow LED) ----------

    private void runCleanup() {
        if (running) return;
        running = true;
        mainHandler.post(() -> {
            btnClean.setEnabled(false);
            btnRecheck.setEnabled(false);
            btnPair.setEnabled(false);
            btnWireless.setEnabled(false);
            btnRemoveSelf.setVisibility(View.GONE);
            progressGroup.setVisibility(View.VISIBLE);
            footer.setText("");
            log.setText("");
        });
        logBuf.setLength(0);

        new Thread(() -> startRainbowLed()).start();
        new Thread(() -> {
            long start = System.currentTimeMillis();
            boolean didTmp = false, didApps = false, didDownloads = false, didVerify = false;
            try {
                while (true) {
                    long elapsed = System.currentTimeMillis() - start;
                    int pct = (int) Math.min(100, elapsed * 100L / CLEANUP_TOTAL_MS);
                    updateProgress(pct);

                    if (!didTmp && elapsed >= 8000) { didTmp = true; setStatus("Cleaning /data/local/tmp leftovers..."); cleanupTmp(); }
                    else if (!didApps && elapsed >= 22000) { didApps = true; setStatus("Removing root apps..."); cleanupApps(); }
                    else if (!didDownloads && elapsed >= 36000) { didDownloads = true; setStatus("Cleaning Downloads leftovers..."); cleanupDownloads(); }
                    else if (!didVerify && elapsed >= 48000) { didVerify = true; setStatus("Verifying /data/local/tmp..."); verifyTmp(); }
                    else if (elapsed < 8000) setStatus("Starting up - rainbow LED on, hang tight (~1 minute)...");
                    else if (elapsed < 22000) setStatus("Cleaning /data/local/tmp leftovers...");
                    else if (elapsed < 36000) setStatus("Removing root apps...");
                    else if (elapsed < 48000) setStatus("Cleaning Downloads leftovers...");
                    else setStatus("Verifying everything is gone...");

                    if (elapsed >= CLEANUP_TOTAL_MS) break;
                    Thread.sleep(200);
                }
            } catch (InterruptedException ignored) {
            }
            stopRainbowLed(true);
            updateProgress(100);
            setStatus("Done");
            mainHandler.post(() -> {
                footer.setText("Reboot the headset afterward to fully clear any in-memory root state.");
                btnClean.setEnabled(true);
                btnRecheck.setEnabled(true);
                btnPair.setEnabled(true);
                btnWireless.setEnabled(true);
                btnRemoveSelf.setVisibility(View.VISIBLE);
                running = false;
                checkRoot();
                checkAdbConnection(false);
            });
        }).start();
    }

    private void cleanupTmp() {
        String cmd = "rm -rf " + String.join(" ", TMP_LEFTOVERS) + "; echo SHERROOT_DONE";
        String out = runShell(cmd);
        if (out != null && out.contains("SHERROOT_DONE")) {
            logLine("Exploit leftovers removed (" + TMP_LEFTOVERS.length + " known paths)");
        } else if (isRooted || ensureAdbConnected()) {
            logLine("Tmp cleanup command ran but could not be verified - see Verify step");
        } else {
            logLine("Skipped /data/local/tmp cleanup - no root and not ADB-paired (pair above, or root if available)");
        }
    }

    private void cleanupApps() {
        if (!shellAvailable()) {
            logLine("Skipped app removal - no shell access (pair wireless ADB above to enable it)");
            return;
        }
        ArrayList<Integer> userIds = listUserIds();
        ArrayList<String> removed = new ArrayList<>();
        for (String pkg : KNOWN_ROOT_PKGS) {
            boolean foundAny = false;
            for (int uid : userIds) {
                if (packageExistsForUser(pkg, uid)) {
                    foundAny = true;
                    runShell("pm uninstall --user " + uid + " " + pkg + "; echo SHERROOT_DONE");
                    try { Thread.sleep(250); } catch (InterruptedException ignored) {}
                }
            }
            if (foundAny) removed.add(pkg);
        }
        logLine(removed.isEmpty()
                ? "No root-manager apps found installed"
                : "Root-manager apps removed: " + String.join(", ", removed));
    }

    private void cleanupDownloads() {
        String most = runShell("rm -f "
                + "/sdcard/Download/tiramisu.apk "
                + "/sdcard/Download/gilla_content_hook_embedded.js "
                + "/sdcard/Download/gilla_content_hook_embedded.txt "
                + "/sdcard/Download/test.txt; echo SHERROOT_DONE");
        if (most != null && most.contains("SHERROOT_DONE")) {
            logLine("Downloads cleaned (known leftover names)");
            return;
        }
        // Fallback: shared-storage access (may need the storage permission).
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        ArrayList<String> deleted = new ArrayList<>();
        for (String name : DOWNLOAD_LEFTOVERS) {
            File f = new File(downloads, name);
            if (f.exists() && f.delete()) deleted.add(name);
        }
        logLine(deleted.isEmpty() ? "Downloads folder was already clean / not reachable" : "Downloads cleaned: " + deleted);
    }

    private void verifyTmp() {
        String out = runShell("ls -A /data/local/tmp 2>/dev/null; echo SHERROOT_DONE");
        if (out == null) {
            logLine("Verify skipped - no shell access. Some files may remain in /data/local/tmp.");
            return;
        }
        String[] lines = out.replace("SHERROOT_DONE", "").trim().split("\\s+");
        ArrayList<String> remaining = new ArrayList<>();
        for (String name : TMP_LEFTOVERS) {
            String base = name.substring(name.lastIndexOf('/') + 1);
            for (String line : lines) {
                if (line.equals(base)) { remaining.add(base); break; }
            }
        }
        if (remaining.isEmpty() && lines.length > 0 && !lines[0].isEmpty()) {
            logLine("Verified: known leftovers are gone from /data/local/tmp (" + (lines.length) + " other entries left alone)");
        } else if (remaining.isEmpty()) {
            logLine("Verified: /data/local/tmp is empty of known leftovers");
        } else {
            logLine("Some files remained in /data/local/tmp: " + remaining
                    + " - reboot and try again, or run cleanup as the headset host");
        }
    }

    private ArrayList<Integer> listUserIds() {
        ArrayList<Integer> ids = new ArrayList<>();
        String out = runShell("pm list users");
        if (out != null) {
            Matcher m = Pattern.compile("UserInfo\\{(\\d+):").matcher(out);
            while (m.find()) ids.add(Integer.parseInt(m.group(1)));
        }
        if (ids.isEmpty()) ids.add(0);
        return ids;
    }

    private boolean packageExistsForUser(String pkg, int userId) {
        String out = runShell("pm list packages --user " + userId + " " + pkg);
        return out != null && out.contains(pkg);
    }

    // ---------- Rainbow LED ----------

    private static String ledCommand(int r, int g, int b, String joiner) {
        return "echo " + r + " > " + RED_LED + joiner
             + "echo " + g + " > " + GREEN_LED + joiner
             + "echo " + b + " > " + BLUE_LED;
    }

    private synchronized void startRainbowLed() {
        if (rainbowOn) return;
        // Pick a writer: a persistent root shell if rooted, else a persistent ADB shell.
        LedWriter writer = null;
        if (isRooted) {
            writer = tryOpenRootLedWriter();
        }
        if (writer == null && ensureAdbConnected()) {
            writer = tryOpenAdbLedWriter();
        }
        if (writer == null) {
            logLine("Rainbow LED unavailable (needs root or a paired ADB shell) - continuing cleanup");
            return;
        }
        ledWriter = writer;
        rainbowOn = true;
        rainbowThread = new Thread(() -> {
            float hue = 0f;
            try {
                while (rainbowOn) {
                    int color = Color.HSVToColor(new float[]{hue, 1f, 1f});
                    int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
                    ledWriter.write(r, g, b);
                    mainHandler.post(() -> ledPreview.setBackgroundColor(color));
                    hue = (hue + 2f) % 360f;
                    Thread.sleep(30);
                }
            } catch (Exception e) {
                if (rainbowOn) logLine("Rainbow LED stopped: " + e.getMessage());
            }
        });
        rainbowThread.start();
    }

    private LedWriter tryOpenRootLedWriter() {
        for (String suPath : SU_PATHS) {
            try {
                Process proc = Runtime.getRuntime().exec(new String[]{suPath});
                OutputStream out = proc.getOutputStream();
                return new LedWriter() {
                    @Override public void write(int r, int g, int b) throws Exception {
                        out.write((ledCommand(r, g, b, "; ") + "\n").getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    }
                    @Override public void close() {
                        try { out.close(); } catch (Exception ignored) {}
                        try { proc.destroy(); } catch (Exception ignored) {}
                    }
                };
            } catch (Exception ignored) {
                // next su path
            }
        }
        return null;
    }

    private LedWriter tryOpenAdbLedWriter() {
        try {
            AbsAdbConnectionManager manager = AdbManager.getInstance(this);
            AdbStream stream = manager.openStream("shell:");
            OutputStream out = stream.openOutputStream();
            return new LedWriter() {
                @Override public void write(int r, int g, int b) throws Exception {
                    out.write((ledCommand(r, g, b, "; ") + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
                @Override public void close() {
                    try { out.close(); } catch (Exception ignored) {}
                    try { stream.close(); } catch (Exception ignored) {}
                }
            };
        } catch (Exception e) {
            return null;
        }
    }

    private synchronized void stopRainbowLed(boolean restoreWhite) {
        rainbowOn = false;
        if (ledWriter != null) {
            if (restoreWhite) {
                try { ledWriter.write(255, 255, 255); } catch (Exception ignored) {}
            }
            try { ledWriter.close(); } catch (Exception ignored) {}
            ledWriter = null;
        }
    }

    // ---------- Root status ----------

    private void checkRoot() {
        rootStatus.setText("Checking root status...");
        btnOpenManager.setVisibility(View.GONE);
        new Thread(() -> {
            boolean rooted = tryRunAsRoot("id");
            String managerPkg = null;
            String managerLabel = null;
            if (!rooted) {
                PackageManager pm = getPackageManager();
                for (String pkg : ROOT_MANAGER_APPS) {
                    try {
                        ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                        managerPkg = pkg;
                        managerLabel = pm.getApplicationLabel(info).toString();
                        break;
                    } catch (PackageManager.NameNotFoundException ignored) {
                    }
                }
            }
            final String foundPkg = managerPkg;
            final String foundLabel = managerLabel;
            mainHandler.post(() -> {
                isRooted = rooted;
                if (isRooted) {
                    rootStatus.setText("ROOTED  \u2014  ready to clean (root mode)");
                    rootStatus.setBackgroundColor(0xFFFFFFFF);
                    rootStatus.setTextColor(0xFF000000);
                    btnOpenManager.setVisibility(View.GONE);
                } else if (foundPkg != null) {
                    rootStatus.setText(foundLabel + " found, but hasn't granted access yet (or use wireless ADB below)");
                    rootStatus.setBackgroundColor(0xFF111111);
                    rootStatus.setTextColor(0xFFFFFFFF);
                    btnOpenManager.setText(foundLabel.toUpperCase(Locale.US));
                    btnOpenManager.setVisibility(View.VISIBLE);
                    btnOpenManager.setOnClickListener(v -> {
                        Intent launch = getPackageManager().getLaunchIntentForPackage(foundPkg);
                        if (launch != null) startActivity(launch);
                    });
                } else {
                    rootStatus.setText("NOT ROOTED  \u2014  no problem: pair wireless ADB below, no root needed");
                    rootStatus.setBackgroundColor(0xFF111111);
                    rootStatus.setTextColor(0xFFFFFFFF);
                }
            });
        }).start();
    }

    // ---------- Root helpers ----------

    private boolean tryRunAsRoot(String cmd) {
        for (String suPath : SU_PATHS) {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{suPath, "-c", cmd});
                if (p.waitFor() == 0) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private String runAsRootCaptureOutput(String cmd) {
        for (String suPath : SU_PATHS) {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{suPath, "-c", cmd});
                BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String l;
                while ((l = out.readLine()) != null) sb.append(l).append("\n");
                if (p.waitFor() == 0) return sb.toString();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    // ---------- UI helpers ----------

    private void setStatus(String text) {
        mainHandler.post(() -> statusLine.setText(text));
    }

    private void setAdbStatus(String text) {
        mainHandler.post(() -> adbStatus.setText("Wireless ADB: " + text.replaceFirst("^Wireless ADB:\\s*", "")));
    }

    private void logLine(String s) {
        mainHandler.post(() -> {
            logBuf.append(s).append("\n");
            log.setText(logBuf.toString().trim());
        });
    }

    private void updateProgress(int pct) {
        mainHandler.post(() -> progress.setProgress(pct));
    }
}
