package com.rebirthroot;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.rebirthroot.databinding.ActivityMainBinding;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final int PASSES = 4;

    private static final String EXPLOIT_SCRIPT =
            "# RebirthRoot engine\n" +
            "$ export REBIRTH_PASSES=4\n" +
            "$ export REBIRTH_PAYLOAD_PATH=/data/local/tmp/rebirthroot/root_payload\n" +
            "$ export REBIRTH_MARKER_PATH=/data/local/tmp/ROOTED_FLAG\n" +
            "$ export REBIRTH_EXIT_ON_FAIL=1\n" +
            "$ /data/local/tmp/rebirthroot/pwn_stage\n\n";

    private ActivityMainBinding b;
    private EngineManager engine;
    private SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService rootProbeExecutor = Executors.newSingleThreadExecutor();
    private boolean rootDetected;
    private boolean rootProbeStarted;
    private boolean rootProbeInFlight;
    private long lastRootProbeAt;
    private String rootStatusDetail = "Detecting root status";
    private boolean rootProbeActive;
    private final Runnable rootProbeTicker = new Runnable() {
        @Override
        public void run() {
            if (!rootProbeActive) return;
            requestRootStatusProbe();
            main.postDelayed(this, 2500);
        }
    };

    private String suManagerId = "auto";
    private String suCustomPackage = "";
    private String resolvedManagerPackage;

    private final StringBuilder terminalBuffer = new StringBuilder();
    private String lastEngineLog = "";
    private boolean runActive;
    private boolean runDone;
    private boolean runSuccess;
    private boolean managerStepStarted;
    private boolean managerStepRunning;

    private boolean diagnosticsRequested;
    private String selinuxState = "—";
    private AlertDialog suPickerDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(b.getRoot(), (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });

        prefs = getSharedPreferences("rebirth", MODE_PRIVATE);
        suManagerId = prefs.getString("su_manager", "auto");
        if (SuManagerSupport.indexOf(suManagerId) == 0 && !"auto".equals(suManagerId)) {
            suManagerId = "auto";
        }
        suCustomPackage = prefs.getString("su_custom_package", "");

        engine = EngineManager.get(this);
        setupDevice();
        setupSuManagerUi();
        setupActions();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (b.terminalContainer.getVisibility() == View.VISIBLE) {
                    showHome();
                } else {
                    finish();
                }
            }
        });

        engine.setListener(this::onEngineUpdate);
        renderAll();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (b != null) {
            renderAll();
            rootProbeActive = true;
            main.removeCallbacks(rootProbeTicker);
            main.post(rootProbeTicker);
        }
    }

    @Override
    protected void onPause() {
        rootProbeActive = false;
        main.removeCallbacks(rootProbeTicker);
        super.onPause();
    }

    private void setupDevice() {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        String deviceName = model;
        if (!manufacturer.isEmpty() && !model.toLowerCase().startsWith(manufacturer.toLowerCase())) {
            deviceName = manufacturer + " " + model;
        }
        b.deviceModel.setText(deviceName.isEmpty() ? "—" : deviceName);
        b.deviceAndroid.setText(Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        String kernel = System.getProperty("os.version");
        b.deviceKernel.setText(kernel == null || kernel.isEmpty() ? "—" : kernel);
        b.deviceAbi.setText(Build.SUPPORTED_ABIS.length == 0 ? "—" : Build.SUPPORTED_ABIS[0]);
        b.deviceSelinux.setText(selinuxState);
    }

    private void setupSuManagerUi() {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, SuManagerSupport.LABELS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        b.spinnerSuManager.setAdapter(adapter);
        b.spinnerSuManager.setSelection(SuManagerSupport.indexOf(suManagerId), false);
        updateCustomRowVisibility();

        b.spinnerSuManager.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String selected = SuManagerSupport.idAt(position);
                if (!selected.equals(suManagerId)) {
                    suManagerId = selected;
                    prefs.edit().putString("su_manager", selected).apply();
                    renderAll();
                    if ("other".equals(selected)) showSuAppPicker();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupActions() {
        b.btnShizukuAccess.setOnClickListener(v -> handleShizukuAccess());
        b.btnSuPick.setOnClickListener(v -> showSuAppPicker());
        b.suCustomRow.setOnClickListener(v -> showSuAppPicker());
        b.btnExploit.setOnClickListener(v -> handleExploitClick());
        b.btnTerminalBack.setOnClickListener(v -> showHome());
        b.btnDone.setOnClickListener(v -> showHome());
        b.btnCopyLogs.setOnClickListener(v -> copyTerminalLog());
        b.btnAboutGithub.setOnClickListener(v ->
                openUrl("https://github.com/xplicit-dev/RebirthRoot"));
        b.aboutRepoText.setOnClickListener(v ->
                openUrl("https://github.com/xplicit-dev/RebirthRoot"));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateCustomRowVisibility() {
        b.suCustomRow.setVisibility("other".equals(suManagerId) ? View.VISIBLE : View.GONE);
    }

    private void handleShizukuAccess() {
        if (!engine.hasShizukuBinder()) {
            if (!engine.isShizukuInstalled()) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://shizuku.rikka.app/download/")));
                } catch (Throwable t) {
                    Toast.makeText(this, "Shizuku is not installed", Toast.LENGTH_SHORT).show();
                }
                return;
            }
            Intent launch = getPackageManager()
                    .getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) {
                startActivity(launch);
            } else {
                Toast.makeText(this, "Open Shizuku to start its service", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (!engine.hasShizukuPermission()) {
            engine.requestShizukuPermission();
            return;
        }
        if (!engine.hasService()) {
            engine.ensureBound();
        }
    }

    private void handleExploitClick() {
        if (runActive || runDone) {
            showTerminal();
            return;
        }
        if (!engine.hasService()) {
            Toast.makeText(this, "Allow Shizuku access first", Toast.LENGTH_SHORT).show();
            return;
        }
        beginRun();
    }

    private void beginRun() {
        runActive = true;
        runDone = false;
        runSuccess = false;
        managerStepStarted = false;
        managerStepRunning = false;
        lastEngineLog = "";
        terminalBuffer.setLength(0);
        resolvedManagerPackage = SuManagerSupport.resolvePackage(this, suManagerId, suCustomPackage);

        terminalBuffer.append(EXPLOIT_SCRIPT);
        terminalBuffer.append("# SU manager: ")
                .append(resolvedManagerPackage == null ? "none detected" : resolvedManagerPackage)
                .append("\n");

        b.terminalResult.setVisibility(View.GONE);
        b.btnCopyLogs.setVisibility(View.GONE);
        b.btnDone.setVisibility(View.GONE);
        b.terminalStatus.setText("Starting");
        updateTerminalText(true);
        showTerminal();
        engine.startExploit(PASSES);
        renderAll();
    }

    private void onEngineUpdate() {
        if (b == null) return;

        String log = engine.getLog();
        if (runActive && !log.equals(lastEngineLog)) {
            if (log.startsWith(lastEngineLog)) {
                String delta = log.substring(lastEngineLog.length());
                if (!delta.isEmpty()) appendTerminal(delta);
            } else {
                appendTerminal(log);
            }
            lastEngineLog = log;
            updateTerminalText(true);
        }

        if (!engine.hasService()) diagnosticsRequested = false;
        if (engine.hasService() && !diagnosticsRequested) {
            diagnosticsRequested = true;
            engine.runDiagnostics();
        }
        String diagnostics = engine.getDiagnosticsText();
        if (diagnostics != null) {
            if (diagnostics.contains("Permissive")) {
                selinuxState = "Permissive";
            } else if (diagnostics.contains("Enforcing")) {
                selinuxState = "Enforcing";
            }
        }

        if (runActive && !managerStepStarted && !runDone) {
            if (engine.isRootAchieved()) {
                if (resolvedManagerPackage == null) {
                    appendTerminal("\n# No SU manager selected — root only.\n");
                    completeRun(true);
                } else {
                    managerStepStarted = true;
                    startManagerStep(resolvedManagerPackage);
                }
            } else if (engine.isFailed()
                    || (engine.getExitCode() != Integer.MIN_VALUE
                    && !engine.isStarting() && !engine.isRunning())) {
                String error = engine.getLastError();
                if (error != null && !error.isEmpty()) appendTerminal("\n# " + error + "\n");
                String phase = engine.getPhaseLine();
                if (phase != null && !phase.isEmpty()) appendTerminal("# " + phase + "\n");
                appendTerminal("\n# Exploit failed.\n");
                completeRun(false);
            }
        }

        renderAll();
    }

    private void startManagerStep(String pkg) {
        final String script = SuManagerSupport.buildLoadScript(pkg);
        appendTerminal("\n# SU manager handoff — " + pkg + "\n");
        appendTerminal(prefixScript(script));
        appendTerminal("\n# script output\n");
        updateTerminalText(true);
        managerStepRunning = true;
        renderTerminalStatus();

        new Thread(() -> {
            String result = "";
            String suResult = "";
            try {
                if (!engine.installSuHelperBlocking()) {
                    result = "REBIRTH_SU_HELPER_FAILED\n";
                } else {
                    for (int attempt = 0; attempt < 3; attempt++) {
                        result = SuManagerSupport.runRootScript(script, 30_000);
                        if (result.contains("REBIRTH_SU_LOADED")
                                || result.contains("REBIRTH_SU_NO_LIB")
                                || result.contains("REBIRTH_SU_HELPER_FAILED")
                                || result.contains("__REBIRTH_SU_END__")) {
                            break;
                        }
                        try { Thread.sleep(500); } catch (InterruptedException ignored) {}
                    }
                }

                boolean allowShell = result.contains("REBIRTH_SU_ALLOW_SHELL=--allow-shell");
                boolean loaded = result.contains("REBIRTH_SU_LOADED");
                if (loaded && allowShell) {
                    for (int attempt = 0; attempt < 20; attempt++) {
                        suResult = engine.runSuCommandBlocking("setenforce 0; getenforce; id");
                        if (suResult.contains("uid=0")) break;
                        try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
                    }
                }
                if (suResult.contains("uid=0")) {
                    engine.runSuCommandBlocking(
                            "am start -n com.rebirthroot/.MainActivity >/dev/null 2>&1");
                }
            } catch (Throwable t) {
                result = result + "\nREBIRTH_SU_ERROR: " + t;
            }

            final String out = result;
            final String su = suResult;
            main.post(() -> {
                appendTerminal(out.endsWith("\n") ? out : out + "\n");
                if (su != null && !su.isEmpty()) {
                    appendTerminal("\n# /system/bin/su -c \"setenforce 0; getenforce; id\"\n");
                    appendTerminal(su.endsWith("\n") ? su : su + "\n");
                    if (su.contains("Permissive")) selinuxState = "Permissive";
                    else if (su.contains("Enforcing")) selinuxState = "Enforcing";
                }
                if (out.contains("REBIRTH_SU_LOADED")) {
                    appendTerminal("\n# SU manager loaded.\n");
                } else if (out.contains("REBIRTH_SU_NO_LIB")) {
                    appendTerminal("\n# No libksud.so found for this manager package.\n");
                } else if (out.contains("REBIRTH_SU_HELPER_FAILED")) {
                    appendTerminal("\n# Could not install the SU helper.\n");
                } else if (out.contains("REBIRTH_SU_LATE_RC=")) {
                    appendTerminal("\n# SU manager did not finish loading.\n");
                } else {
                    appendTerminal("\n# SU manager was not loaded.\n");
                }
                managerStepRunning = false;
                updateTerminalText(true);
                completeRun(engine.isRootAchieved());
            });
        }, "rebirth-su-load").start();
    }

    private static String prefixScript(String script) {
        StringBuilder out = new StringBuilder();
        for (String line : script.split("\n")) {
            if (line.isEmpty()) continue;
            out.append("$ ").append(line).append('\n');
        }
        return out.toString();
    }

    private void completeRun(boolean success) {
        if (runDone) return;
        runDone = true;
        runActive = false;
        runSuccess = success;
        if (success) {
            appendTerminal("\n# Root successful.\n");
            rootProbeStarted = true;
            rootDetected = true;
            rootStatusDetail = engine.isKernelSuLoaded()
                    ? "KernelSU active" : "Root shell available";
        }
        b.terminalResult.setText(success ? "Success" : "Failed");
        b.terminalResult.setTextColor(ContextCompat.getColor(this,
                success ? R.color.success_green : R.color.nothing_red_bright));
        b.terminalResult.setVisibility(View.VISIBLE);
        b.btnCopyLogs.setVisibility(View.VISIBLE);
        b.btnDone.setVisibility(success ? View.VISIBLE : View.GONE);
        b.terminalStatus.setText(success ? "Success" : "Failed");
        updateTerminalText(true);
        renderAll();
    }

    private void renderAll() {
        if (b == null) return;
        renderRootStatusCard();
        renderShizukuState();
        renderSuStatus();
        renderCustomManagerRow();
        renderExploitButton();
        renderTerminalStatus();
        b.deviceSelinux.setText(selinuxState);
    }

    private void renderRootStatusCard() {
        if (!rootProbeStarted) {
            b.rootStatusTitle.setText("Checking…");
            b.rootStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            b.rootStatusDetail.setText("Detecting root status");
        } else if (rootDetected) {
            b.rootStatusTitle.setText("Rooted");
            b.rootStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.success_green));
            b.rootStatusDetail.setText(rootStatusDetail);
        } else {
            b.rootStatusTitle.setText("Not rooted");
            b.rootStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
            b.rootStatusDetail.setText("No active root session");
        }
    }

    private void requestRootStatusProbe() {
        long now = SystemClock.uptimeMillis();
        if (rootProbeInFlight || now - lastRootProbeAt < 1200) return;
        lastRootProbeAt = now;
        rootProbeInFlight = true;
        rootProbeExecutor.execute(() -> {
            boolean shell = SuManagerSupport.probeRootShell();
            boolean ksu = engine.isKernelSuLoaded();
            boolean rooted = shell || ksu;
            String detail = shell ? "Root shell available"
                    : ksu ? "KernelSU active" : "No active root session";
            main.post(() -> {
                rootProbeInFlight = false;
                boolean changed = !rootProbeStarted || rooted != rootDetected
                        || !detail.equals(rootStatusDetail);
                rootProbeStarted = true;
                rootDetected = rooted;
                rootStatusDetail = detail;
                if (changed && b != null) renderRootStatusCard();
            });
        });
    }

    private void renderShizukuState() {
        boolean service = engine.hasService();
        boolean binder = engine.hasShizukuBinder();
        boolean permission = engine.hasShizukuPermission();

        if (service) {
            int uid = engine.getShizukuUid();
            String identity = uid == 0 ? "root" : uid == 2000 ? "ADB shell" : "uid " + uid;
            b.shizukuStatus.setText("Connected  •  " + identity);
            b.btnShizukuAccess.setVisibility(View.GONE);
        } else if (!binder) {
            if (!engine.isShizukuInstalled()) {
                b.shizukuStatus.setText("Not installed");
                b.btnShizukuAccess.setText("Install");
            } else {
                b.shizukuStatus.setText("Not running");
                b.btnShizukuAccess.setText("Open");
            }
            b.btnShizukuAccess.setVisibility(View.VISIBLE);
        } else if (!permission) {
            b.shizukuStatus.setText("Permission required");
            b.btnShizukuAccess.setText("Allow");
            b.btnShizukuAccess.setVisibility(View.VISIBLE);
        } else {
            b.shizukuStatus.setText(engine.isBinding() ? "Connecting…" : "Service not connected");
            b.btnShizukuAccess.setText("Connect");
            b.btnShizukuAccess.setVisibility(View.VISIBLE);
        }
    }

    private void renderSuStatus() {
        String label = SuManagerSupport.labelOf(suManagerId);
        String pkg = SuManagerSupport.resolvePackage(this, suManagerId, suCustomPackage);
        String status;
        if ("auto".equals(suManagerId)) {
            status = pkg == null ? "No supported manager detected"
                    : "Detected: " + SuManagerSupport.packageLabel(pkg) + " (" + pkg + ")";
        } else if ("other".equals(suManagerId)) {
            if (suCustomPackage.isEmpty()) {
                status = "No app selected";
            } else if (!SuManagerSupport.isValidPackageName(suCustomPackage)) {
                status = "Invalid app selection";
            } else if (!SuManagerSupport.isInstalled(this, suCustomPackage)) {
                status = "Not installed: " + suCustomPackage;
            } else {
                status = "Selected: " + SuManagerSupport.appLabel(this, suCustomPackage);
            }
        } else {
            status = pkg == null ? label + " is not installed"
                    : "Selected: " + SuManagerSupport.packageLabel(pkg);
        }
        if (engine.isKernelSuLoaded()) status += "  •  KernelSU active";
        b.suStatusText.setText(status);
    }

    private void renderCustomManagerRow() {
        if (!"other".equals(suManagerId)) {
            b.suCustomRow.setVisibility(View.GONE);
            return;
        }
        b.suCustomRow.setVisibility(View.VISIBLE);
        int muted = ContextCompat.getColor(this, R.color.text_muted);
        if (suCustomPackage.isEmpty()) {
            b.suCustomIcon.setImageResource(R.drawable.ic_flame);
            b.suCustomIcon.setImageTintList(ColorStateList.valueOf(muted));
            b.suCustomName.setText("No app selected");
            b.suCustomPackageText.setText("Choose an installed app");
            b.btnSuPick.setText("Choose app");
            return;
        }
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(suCustomPackage, 0);
            CharSequence label = ai.loadLabel(pm);
            b.suCustomIcon.setImageDrawable(ai.loadIcon(pm));
            b.suCustomIcon.setImageTintList(null);
            b.suCustomName.setText(label == null || label.length() == 0
                    ? suCustomPackage : label.toString());
            b.suCustomPackageText.setText(suCustomPackage);
        } catch (Throwable t) {
            b.suCustomIcon.setImageResource(R.drawable.ic_flame);
            b.suCustomIcon.setImageTintList(ColorStateList.valueOf(muted));
            b.suCustomName.setText("App not installed");
            b.suCustomPackageText.setText(suCustomPackage);
        }
        b.btnSuPick.setText("Change");
    }

    private void showSuAppPicker() {
        if (suPickerDialog != null && suPickerDialog.isShowing()) return;
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_su_app_picker, null);
        EditText search = content.findViewById(R.id.appPickerSearch);
        ListView list = content.findViewById(R.id.appPickerList);
        SuAppPickerAdapter adapter = new SuAppPickerAdapter(loadInstalledApps());
        list.setAdapter(adapter);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                adapter.filter(s.toString());
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Select SU manager")
                .setView(content)
                .setNegativeButton("Cancel", null)
                .create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry entry = adapter.getItem(position);
            dialog.dismiss();
            selectCustomManager(entry.info.packageName);
        });
        dialog.setOnDismissListener(d -> {
            if (suPickerDialog == dialog) suPickerDialog = null;
        });
        suPickerDialog = dialog;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private List<AppEntry> loadInstalledApps() {
        PackageManager pm = getPackageManager();
        List<AppEntry> entries = new ArrayList<>();
        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            if (getPackageName().equals(ai.packageName)) continue;
            CharSequence label = ai.loadLabel(pm);
            String text = label == null ? "" : label.toString().trim();
            if (text.isEmpty()) text = ai.packageName;
            entries.add(new AppEntry(ai, text));
        }
        Collator collator = Collator.getInstance(Locale.getDefault());
        Collections.sort(entries, (a, b) -> collator.compare(a.label, b.label));
        return entries;
    }

    private void selectCustomManager(String pkg) {
        suManagerId = "other";
        suCustomPackage = pkg;
        prefs.edit().putString("su_manager", "other")
                .putString("su_custom_package", pkg).apply();
        int otherIndex = SuManagerSupport.indexOf("other");
        if (b.spinnerSuManager.getSelectedItemPosition() != otherIndex) {
            b.spinnerSuManager.setSelection(otherIndex, false);
        }
        renderAll();
    }

    private void renderExploitButton() {
        boolean viewing = runActive || runDone;
        boolean canStart = engine.hasService() && !viewing;
        b.btnExploit.setEnabled(viewing || canStart);
        b.btnExploit.setText(viewing ? "View Terminal" : "Exploit");
    }

    private void renderTerminalStatus() {
        if (b.terminalContainer.getVisibility() != View.VISIBLE) return;
        int green = ContextCompat.getColor(this, R.color.success_green);
        int red = ContextCompat.getColor(this, R.color.nothing_red_bright);
        int neutral = ContextCompat.getColor(this, R.color.text_secondary);
        if (managerStepRunning) {
            b.terminalStatus.setText("SU manager");
            b.terminalStatus.setTextColor(neutral);
        } else if (runDone) {
            b.terminalStatus.setText(runSuccess ? "Success" : "Failed");
            b.terminalStatus.setTextColor(runSuccess ? green : red);
        } else if (engine.isRootAchieved()) {
            b.terminalStatus.setText("Rooted");
            b.terminalStatus.setTextColor(green);
        } else if (engine.isFailed()) {
            b.terminalStatus.setText("Failed");
            b.terminalStatus.setTextColor(red);
        } else if (engine.isStarting()) {
            b.terminalStatus.setText("Starting");
            b.terminalStatus.setTextColor(neutral);
        } else if (engine.isRunning()) {
            int attempt = engine.getAttempt();
            b.terminalStatus.setText(attempt >= 0 ? "pwn_stage · " + attempt : "pwn_stage");
            b.terminalStatus.setTextColor(neutral);
        } else {
            b.terminalStatus.setText(runActive ? "Running" : "");
            b.terminalStatus.setTextColor(neutral);
        }
    }

    private void showTerminal() {
        b.homeContainer.setVisibility(View.GONE);
        b.terminalContainer.setVisibility(View.VISIBLE);
        renderTerminalStatus();
    }

    private void showHome() {
        b.terminalContainer.setVisibility(View.GONE);
        b.homeContainer.setVisibility(View.VISIBLE);
        renderAll();
    }

    private void appendTerminal(String text) {
        if (text == null || text.isEmpty()) return;
        terminalBuffer.append(text);
        if (terminalBuffer.length() > 600_000) {
            terminalBuffer.delete(0, terminalBuffer.length() - 600_000);
        }
    }

    private void updateTerminalText(boolean scroll) {
        CharSequence colored = colorizeTerminal(terminalBuffer.toString());
        b.terminalLog.setText(colored);
        if (scroll) {
            b.terminalScroll.post(() -> b.terminalScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private CharSequence colorizeTerminal(String text) {
        SpannableStringBuilder ssb = new SpannableStringBuilder(text);
        int red = ContextCompat.getColor(this, R.color.nothing_red_bright);
        int green = ContextCompat.getColor(this, R.color.success_green);
        int neutral = ContextCompat.getColor(this, R.color.text_secondary);
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            String line = text.substring(start, end);
            if (line.contains("PWN_SUCCESS") || line.contains("REBIRTH_SU_LOADED")
                    || line.contains("Root successful") || line.contains("SU manager loaded.")) {
                ssb.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new ForegroundColorSpan(green), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.startsWith("$ ") || line.startsWith("# ")) {
                ssb.setSpan(new ForegroundColorSpan(neutral), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.contains("FAILED") || line.contains("ERROR")
                    || line.contains("QUARANTINE") || line.contains("Aborted")) {
                ssb.setSpan(new ForegroundColorSpan(red), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            start = end + 1;
        }
        return ssb;
    }

    private void copyTerminalLog() {
        String text = terminalBuffer.toString();
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("RebirthRoot log", text));
            Toast.makeText(this, "Logs copied", Toast.LENGTH_SHORT).show();
        }
    }
    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class AppEntry {
        final ApplicationInfo info;
        final String label;

        AppEntry(ApplicationInfo info, String label) {
            this.info = info;
            this.label = label;
        }
    }

    private final class SuAppPickerAdapter extends BaseAdapter {
        private final List<AppEntry> all = new ArrayList<>();
        private final List<AppEntry> shown = new ArrayList<>();
        SuAppPickerAdapter(List<AppEntry> entries) {
            all.addAll(entries);
            shown.addAll(entries);
        }

        void filter(String query) {
            String q = query == null ? "" : query.trim().toLowerCase(Locale.getDefault());
            shown.clear();
            if (q.isEmpty()) {
                shown.addAll(all);
            } else {
                for (AppEntry entry : all) {
                    if (entry.label.toLowerCase(Locale.getDefault()).contains(q)
                            || entry.info.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                        shown.add(entry);
                    }
                }
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return shown.size(); }
        @Override public AppEntry getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            AppEntry entry = getItem(position);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(8), dp(4), dp(8));
            row.setMinimumHeight(dp(56));
            TypedValue tv = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            if (tv.resourceId != 0) row.setBackgroundResource(tv.resourceId);

            ImageView icon = new ImageView(MainActivity.this);
            icon.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
            icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            icon.setImageDrawable(entry.info.loadIcon(getPackageManager()));
            row.addView(icon);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            texts.setPadding(dp(12), 0, 0, 0);

            TextView name = new TextView(MainActivity.this);
            name.setText(entry.label);
            name.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.text_primary));
            name.setTextSize(15);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(name);

            TextView pkg = new TextView(MainActivity.this);
            pkg.setText(entry.info.packageName);
            pkg.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.text_secondary));
            pkg.setTextSize(11);
            pkg.setSingleLine(true);
            pkg.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(pkg);
            row.addView(texts);
            return row;
        }
    }

}
