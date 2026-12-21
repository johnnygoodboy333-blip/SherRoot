package com.sherroot.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int REQ_STORAGE = 1001;
    private static final int STEP_DELAY_MS = 650;

    private TextView rootStatus, statusLine, log, footer, toggleDetails, updateBanner;
    private ProgressBar progress;
    private Button btnClean, btnRecheck, btnOpenManager, btnOpenTiramisu, btnRemoveSelf;
    private LinearLayout setupGroup, progressGroup;
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private StringBuilder logBuf = new StringBuilder();
    private boolean isRooted = false;
    private boolean running = false;
    private boolean detailsShown = false;

    // Root managers that have their own "grant superuser to this app" screen.
    // Tiramisu itself is NOT one of these - it's the exploit app, not the su granter.
    private static final String[] ROOT_MANAGER_APPS = {
        "com.sukisu.nova",
        "com.topjohnwu.magisk",
        "eu.chainfire.supersu",
        "com.noshufou.android.su",
        "com.koushikdutta.superuser",
        "com.kingouser.com",
        "me.weishu.kernelsu"
    };

    // Everything deroot should offer to uninstall, including Tiramisu itself.
    private static final String[] KNOWN_ROOT_PKGS;
    static {
        KNOWN_ROOT_PKGS = new String[ROOT_MANAGER_APPS.length + 1];
        System.arraycopy(ROOT_MANAGER_APPS, 0, KNOWN_ROOT_PKGS, 0, ROOT_MANAGER_APPS.length);
        KNOWN_ROOT_PKGS[ROOT_MANAGER_APPS.length] = "tir.am.isu";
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

    // Fallback su binary locations, tried if the bare "su" command isn't resolvable
    // via this app process's PATH (some root managers don't put it on PATH for apps).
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

    private static final String GITHUB_REPO = "johnnygoodboy333-blip/SherRoot";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        rootStatus = (TextView) findViewById(R.id.rootStatus);
        statusLine = (TextView) findViewById(R.id.statusLine);
        log = (TextView) findViewById(R.id.log);
        footer = (TextView) findViewById(R.id.footer);
        progress = (ProgressBar) findViewById(R.id.progress);
        btnClean = (Button) findViewById(R.id.btnClean);
        btnRecheck = (Button) findViewById(R.id.btnRecheck);
        btnOpenManager = (Button) findViewById(R.id.btnOpenManager);
        btnOpenTiramisu = (Button) findViewById(R.id.btnOpenTiramisu);
        btnRemoveSelf = (Button) findViewById(R.id.btnRemoveSelf);
        setupGroup = (LinearLayout) findViewById(R.id.setupGroup);
        progressGroup = (LinearLayout) findViewById(R.id.progressGroup);
        toggleDetails = (TextView) findViewById(R.id.toggleDetails);
        updateBanner = (TextView) findViewById(R.id.updateBanner);

        btnClean.setOnClickListener(v -> ensurePermissionThenClean());
        btnRecheck.setOnClickListener(v -> checkRoot());
        btnRemoveSelf.setOnClickListener(v -> new Thread(() ->
                tryRunAsRoot("pm uninstall " + getPackageName())).start());
        toggleDetails.setOnClickListener(v -> {
            detailsShown = !detailsShown;
            log.setVisibility(detailsShown ? View.VISIBLE : View.GONE);
            toggleDetails.setText(detailsShown ? "HIDE DETAILS \u25B4" : "SHOW DETAILS \u25BE");
        });

        setUpTiramisuShortcut();
        checkRoot();
        checkForUpdate();
    }

    /** Looks up the latest GitHub release and shows a banner if it's newer than this build. */
    private void checkForUpdate() {
        new Thread(() -> {
            try {
                String currentVersion = getPackageManager()
                        .getPackageInfo(getPackageName(), 0).versionName;
                URL url = new URL("https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestProperty("User-Agent", "SherRoot-App");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                if (conn.getResponseCode() != 200) return;
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                conn.disconnect();

                String tag = new JSONObject(sb.toString()).optString("tag_name", "");
                String latest = tag.startsWith("v") ? tag.substring(1) : tag;
                if (!latest.isEmpty() && !latest.equals(currentVersion)) {
                    mainHandler.post(() -> {
                        updateBanner.setText("Update available: v" + latest + " (you have v" + currentVersion + ") - tap to download");
                        updateBanner.setVisibility(View.VISIBLE);
                        updateBanner.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://github.com/" + GITHUB_REPO + "/releases/latest"))));
                    });
                }
            } catch (Exception e) {
                // No internet, rate-limited, or malformed response - fail silently, no banner.
            }
        }).start();
    }

    /** Shows a shortcut to launch Tiramisu directly, if it's installed. */
    private void setUpTiramisuShortcut() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("tir.am.isu");
        if (launch != null) {
            btnOpenTiramisu.setVisibility(android.view.View.VISIBLE);
            btnOpenTiramisu.setOnClickListener(v -> startActivity(launch));
        } else {
            btnOpenTiramisu.setVisibility(android.view.View.GONE);
        }
    }

    private void checkRoot() {
        if (running) return;
        rootStatus.setText("Checking root status...");
        btnOpenManager.setVisibility(android.view.View.GONE);
        new Thread(() -> {
            boolean rooted = tryRunAsRoot("id");
            // If not rooted yet, see whether a root manager is installed but just hasn't
            // granted this app superuser access - if so, offer a direct shortcut to it.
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
                    } catch (PackageManager.NameNotFoundException e) {
                        // not installed, keep looking
                    }
                }
            }
            final String foundPkg = managerPkg;
            final String foundLabel = managerLabel;
            mainHandler.post(() -> {
                isRooted = rooted;
                if (isRooted) {
                    rootStatus.setText("ROOTED  \u2014  ready to deroot");
                    rootStatus.setBackgroundColor(0xFF0B2A4A);
                    rootStatus.setTextColor(0xFF60A5FA);
                    btnClean.setEnabled(true);
                    btnOpenManager.setVisibility(android.view.View.GONE);
                    setupGroup.setVisibility(View.GONE);
                } else if (foundPkg != null) {
                    rootStatus.setText(foundLabel + " found, but hasn't granted access yet");
                    rootStatus.setBackgroundColor(0xFF111C2E);
                    rootStatus.setTextColor(0xFFF87171);
                    btnClean.setEnabled(false);
                    setupGroup.setVisibility(View.VISIBLE);
                    btnOpenManager.setText(foundLabel.toUpperCase());
                    btnOpenManager.setVisibility(android.view.View.VISIBLE);
                    btnOpenManager.setOnClickListener(v -> {
                        Intent launch = getPackageManager().getLaunchIntentForPackage(foundPkg);
                        if (launch != null) startActivity(launch);
                    });
                } else {
                    rootStatus.setText("NOT ROOTED  \u2014  root with Tiramisu first, then recheck");
                    rootStatus.setBackgroundColor(0xFF111C2E);
                    rootStatus.setTextColor(0xFFF87171);
                    btnClean.setEnabled(false);
                    setupGroup.setVisibility(View.VISIBLE);
                }
            });
        }).start();
    }

    private void ensurePermissionThenClean() {
        if (!isRooted) return;
        boolean haveWrite = checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        boolean haveRead = checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        if (haveWrite && haveRead) {
            runCleanup();
        } else {
            requestPermissions(new String[]{
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    android.Manifest.permission.READ_EXTERNAL_STORAGE
            }, REQ_STORAGE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            runCleanup();
        }
    }

    private void setStatus(String text) {
        mainHandler.post(() -> statusLine.setText(text));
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

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private void runCleanup() {
        if (running) return;
        running = true;
        logBuf = new StringBuilder();
        mainHandler.post(() -> {
            btnClean.setEnabled(false);
            btnRecheck.setEnabled(false);
            btnRemoveSelf.setVisibility(View.GONE);
            progressGroup.setVisibility(View.VISIBLE);
            footer.setText("");
            log.setText("");
        });

        new Thread(() -> {
            updateProgress(5);
            setStatus("Starting...");
            sleep(STEP_DELAY_MS);

            // Step 1: /data/local/tmp leftovers
            setStatus("Scanning exploit leftovers...");
            updateProgress(15);
            sleep(STEP_DELAY_MS);
            boolean suOk = tryRunAsRoot("rm -rf " + String.join(" ", TMP_LEFTOVERS));
            sleep(400);
            if (suOk) {
                logLine("Exploit leftovers removed (" + TMP_LEFTOVERS.length + " known paths)");
            } else {
                logLine("Root access lost mid-run - exploit-leftover cleanup skipped");
            }
            updateProgress(40);
            setStatus("Exploit leftovers handled");
            sleep(STEP_DELAY_MS);

            // Step 2: root manager apps, silently uninstalled via su
            setStatus("Scanning installed packages...");
            updateProgress(50);
            sleep(STEP_DELAY_MS);

            ArrayList<Integer> userIds = listUserIds();
            ArrayList<String> removed = new ArrayList<>();
            for (String pkg : KNOWN_ROOT_PKGS) {
                boolean foundAny = false;
                for (int uid : userIds) {
                    if (packageExistsForUser(pkg, uid)) {
                        foundAny = true;
                        setStatus("Removing " + pkg + "...");
                        tryRunAsRoot("pm uninstall --user " + uid + " " + pkg);
                        sleep(350);
                    }
                }
                if (foundAny) removed.add(pkg);
            }
            sleep(300);
            if (!removed.isEmpty()) {
                logLine("Root-manager apps removed: " + String.join(", ", removed));
            } else {
                logLine("No root-manager apps found installed");
            }
            updateProgress(75);
            setStatus("Root-manager apps handled");
            sleep(STEP_DELAY_MS);

            // Step 3: Downloads folder leftovers
            setStatus("Scanning Downloads folder...");
            updateProgress(85);
            sleep(STEP_DELAY_MS);
            boolean haveWrite = checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
            if (!haveWrite) {
                logLine("Storage permission not granted - Downloads cleanup skipped");
            } else {
                File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                String[] knownNames = { "tiramisu.apk", "gilla_content_hook_embedded.js", "gilla_content_hook_embedded.txt", "test.txt" };
                ArrayList<String> deleted = new ArrayList<>();
                for (String name : knownNames) {
                    File f = new File(downloads, name);
                    if (f.exists() && f.delete()) deleted.add(name);
                }
                sleep(300);
                if (!deleted.isEmpty()) {
                    logLine("Downloads cleaned: " + String.join(", ", deleted));
                } else {
                    logLine("Downloads folder was already clean");
                }
            }
            updateProgress(100);
            setStatus("Done");
            sleep(300);

            mainHandler.post(() -> {
                footer.setText("Reboot the headset afterward to fully clear any in-memory root state.");
                btnRecheck.setEnabled(true);
                btnRemoveSelf.setVisibility(android.view.View.VISIBLE);
                running = false;
                checkRoot();
            });
        }).start();
    }

    private ArrayList<Integer> listUserIds() {
        ArrayList<Integer> ids = new ArrayList<>();
        String out = runAsRootCaptureOutput("pm list users");
        if (out != null) {
            Matcher m = Pattern.compile("UserInfo\\{(\\d+):").matcher(out);
            while (m.find()) {
                ids.add(Integer.parseInt(m.group(1)));
            }
        }
        if (ids.isEmpty()) ids.add(0);
        return ids;
    }

    private boolean packageExistsForUser(String pkg, int userId) {
        String out = runAsRootCaptureOutput("pm list packages --user " + userId + " " + pkg);
        return out != null && out.contains(pkg);
    }

    private boolean tryRunAsRoot(String cmd) {
        for (String suPath : SU_PATHS) {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{suPath, "-c", cmd});
                int code = p.waitFor();
                if (code == 0) return true;
            } catch (Exception e) {
                // this su path didn't resolve - try the next one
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
                int code = p.waitFor();
                if (code == 0) return sb.toString();
            } catch (Exception e) {
                // this su path didn't resolve - try the next one
            }
        }
        return null;
    }
}
