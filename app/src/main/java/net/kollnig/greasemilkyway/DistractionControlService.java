package net.kollnig.greasemilkyway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import net.kollnig.distractionlib.BaseDistractionControlService;
import net.kollnig.distractionlib.ElementPickerOverlay;
import net.kollnig.distractionlib.FilterRule;
import net.kollnig.distractionlib.FilterRuleParser;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class DistractionControlService extends BaseDistractionControlService {
    private static final String TAG = "DistractionControlService";

    private static DistractionControlService instance;

    private ServiceConfig config;
    private ElementPickerNotification pickerNotification;
    private PauseNotification pauseNotification;
    private ElementPickerOverlay pickerOverlay;
    private BroadcastReceiver pickerReceiver;
    private final Runnable updateRulesRunnable = this::updateRules;

    private OpeningPause pause;
    private View openingPrompt;
    private final Runnable checkPrompt = this::tick;

    @Override protected Set<String> visitPackages() {
        return pause == null ? Collections.emptySet() : pause.selected();
    }

    @Override protected String currentVisit() {
        return pause == null ? null : pause.visit();
    }

    @Override protected void onVisitChanged(String pkg, boolean adopting) {
        hidePrompt();
        if (pkg == null) {
            pause.leave();
        } else if (adopting) {
            pause.adopt(pkg);
        } else if (pause.enter(pkg, System.currentTimeMillis())) {
            showPrompt(pkg);
        }
    }

    @Override protected boolean isOpeningPromptVisible() {
        return openingPrompt != null;
    }

    private void showPrompt(String pkg) {
        forceClearCurrentOverlays();
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.OPAQUE);
        try {
            Context themed = new ContextThemeWrapper(this, R.style.Theme_GreaseMilkyway);
            View prompt = LayoutInflater.from(themed).inflate(R.layout.opening_prompt, null);
            String name = AppCatalog.getDisplayName(this, pkg);
            TextView question = prompt.findViewById(R.id.opening_question);
            question.setText(getString(R.string.opening_question, name));
            TextView proceed = prompt.findViewById(R.id.opening_continue);
            proceed.setText(getString(R.string.opening_continue, name));
            proceed.setOnClickListener(v -> {
                proceed.setEnabled(false);
                getUiHandler().removeCallbacks(checkPrompt);
                pause.start(System.currentTimeMillis());
                tick();
            });
            prompt.findViewById(R.id.opening_decline).setOnClickListener(v -> {
                boolean stillHere = pkg.equals(activePackage());
                hidePrompt();
                if (stillHere) {
                    pause.decline();
                    performGlobalAction(GLOBAL_ACTION_HOME);
                }
            });
            getOverlayWindowManager().addView(prompt, params);
            openingPrompt = prompt;
            pause.shown();
            // A missed departure event must not strand the prompt over another app.
            getUiHandler().postDelayed(checkPrompt, 1000);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot show opening pause", e);
            hidePrompt();
        }
    }

    private void tick() {
        if (openingPrompt == null) return;
        String active = activePackage();
        if (!currentVisit().equals(active)) {
            refreshCurrentVisit(active);
            return;
        }
        long now = System.currentTimeMillis();
        TextView proceed = openingPrompt.findViewById(R.id.opening_continue);
        if (proceed.isEnabled()) {
            getUiHandler().postDelayed(checkPrompt, 1000);
            return;
        }
        if (pause.complete(now)) {
            hidePrompt();
            reevaluateBlockingState();
            return;
        }
        long remaining = pause.remaining(now);
        proceed.setText(getString(R.string.opening_countdown, (remaining + 999) / 1000));
        getUiHandler().postDelayed(checkPrompt, Math.min(remaining, 1000));
    }

    private void hidePrompt() {
        getUiHandler().removeCallbacks(checkPrompt);
        if (openingPrompt == null) return;
        try {
            getOverlayWindowManager().removeViewImmediate(openingPrompt);
        } catch (IllegalArgumentException alreadyRemoved) {
            Log.w(TAG, "Opening pause already detached");
        }
        openingPrompt = null;
    }

    public static DistractionControlService getInstance() {
        return instance;
    }

    public void updateRules() {
        if (instance == null) {
            return;
        }

        getUiHandler().removeCallbacks(updateRulesRunnable);
        reloadRulesFromSource();
    }

    @Override
    protected List<FilterRule> loadRules() {
        if (config == null) {
            config = new ServiceConfig(this);
        }
        return config.getRules();
    }

    @Override
    protected List<FilterRule> loadNavigationRules() {
        if (config == null) {
            config = new ServiceConfig(this);
        }
        return config.getNavigationRules();
    }

    @Override
    protected boolean shouldProcessRules() {
        return pickerOverlay == null || !pickerOverlay.isActive();
    }

    @Override
    protected long getNotificationTimeout() {
        if (config == null) {
            config = new ServiceConfig(this);
        }
        return config.getNotificationTimeoutMs();
    }

    @Override
    protected void onServiceReady() {
        instance = this;
        pause = new OpeningPause(this);
        config = new ServiceConfig(this);

        pickerNotification = new ElementPickerNotification(this);
        pauseNotification = new PauseNotification(this);
        pickerOverlay = new ElementPickerOverlay(this, getOverlayWindowManager(),
                new ElementPickerOverlay.Listener() {
                    @Override
                    public void onRuleChosen(String ruleString) {
                        saveAndApplyPickerRule(ruleString);
                    }

                    @Override
                    public void onRuleUndone(String ruleString) {
                        undoPickerRule(ruleString);
                    }

                    @Override
                    public void onNavigationRuleChosen(String ruleString) {
                        saveAndApplyPickerNavigationRule(ruleString);
                    }

                    @Override
                    public void onNavigationRuleUndone(String ruleString) {
                        undoPickerNavigationRule(ruleString);
                    }

                    @Override
                    public void onPickerDismissed() {
                        stopPickerMode();
                    }

                    @Override
                    public void onPickerDone(String packageName) {
                        stopPickerMode();
                        if (packageName == null || packageName.isEmpty()) {
                            return;
                        }
                        Intent detailIntent = new Intent(DistractionControlService.this,
                                AppDetailActivity.class);
                        detailIntent.putExtra(AppDetailActivity.EXTRA_PACKAGE_NAME, packageName);
                        detailIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        startActivity(detailIntent);
                    }
                });

        pickerReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (ElementPickerNotification.ACTION_START_PICKER.equals(action)) {
                    if (intent.getBooleanExtra(
                            ElementPickerNotification.EXTRA_NAVIGATION_PICKER, false)) {
                        startPickerMode(null, EnumSet.of(ElementPickerOverlay.Mode.NAVIGATE));
                    } else {
                        startPickerMode();
                    }
                } else if (ElementPickerNotification.ACTION_STOP_PICKER.equals(action)) {
                    stopPickerMode();
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(ElementPickerNotification.ACTION_START_PICKER);
        filter.addAction(ElementPickerNotification.ACTION_STOP_PICKER);
        ContextCompat.registerReceiver(this, pickerReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onServiceTeardown() {
        instance = null;

        if (pickerOverlay != null) {
            pickerOverlay.hide();
        }
        if (pickerNotification != null) {
            pickerNotification.cancelNotification();
        }
        if (pauseNotification != null) {
            pauseNotification.cancel();
        }
        if (pickerReceiver != null) {
            try {
                unregisterReceiver(pickerReceiver);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onRulesReloaded() {
        scheduleNextRuleUpdate();
    }

    @Override
    protected void onPauseNotificationShouldShow(String packageName) {
        if (pauseNotification != null) {
            pauseNotification.show(packageName, getAppLabel(packageName));
        }
    }

    @Override
    protected void onPauseNotificationShouldCancel() {
        if (pauseNotification != null) {
            pauseNotification.cancel();
        }
    }

    public void startPickerMode() {
        startPickerMode(null, EnumSet.of(
                ElementPickerOverlay.Mode.BLOCK, ElementPickerOverlay.Mode.BLOCK_ALL));
    }

    /** Starts the picker only for the requested app; notification entry remains unscoped. */
    public void startPickerMode(String forPackage, EnumSet<ElementPickerOverlay.Mode> allowedActions) {
        if (pickerOverlay == null || pickerNotification == null) {
            return;
        }

        Log.i(TAG, "Starting picker mode");
        hidePrompt();
        clearCurrentOverlays();
        if (pickerOverlay.isActive()) {
            pickerOverlay.hide();
        }
        pickerOverlay.show(forPackage, allowedActions);
        pickerNotification.showPickerActiveNotification();
    }

    public void stopPickerMode() {
        if (pickerOverlay == null || pickerNotification == null) {
            return;
        }

        Log.i(TAG, "Stopping picker mode");
        pickerOverlay.hide();
        pickerNotification.showNotification(false);
        updateRules();
    }

    private void saveAndApplyPickerRule(String ruleString) {
        config.addCustomRule(ruleString);

        FilterRuleParser parser = new FilterRuleParser();
        List<FilterRule> parsed = parser.parseRules(new String[]{ruleString});
        if (!parsed.isEmpty()) {
            FilterRule rule = parsed.get(0);
            config.setRuleEnabled(rule, true);
            config.setPackageDisabled(rule.packageName, false);
        }

        updateRules();
    }

    /**
     * Stores a picker-built navigation rule and switches it on, replacing whatever the app
     * opened on before -- only one navigation rule per app can run.
     */
    private void saveAndApplyPickerNavigationRule(String ruleString) {
        FilterRuleParser parser = new FilterRuleParser();
        List<FilterRule> parsed = parser.parseRules(new String[]{ruleString});
        if (parsed.isEmpty()) {
            return;
        }
        FilterRule rule = parsed.get(0);

        // Picking the same element twice would otherwise append a second copy that shares the
        // first one's preference key -- two rows in the list driven by a single switch.
        if (!config.hasNavigationRuleLike(rule)) {
            config.addCustomNavigationRule(ruleString);
        }
        // Picking a new screen for an app replaces whatever it opened on before. Said out loud,
        // because otherwise the old rule dies quietly and reappears as "it stopped working".
        if (config.setNavigationRuleEnabled(rule, true)) {
            Toast.makeText(this, R.string.navigation_rule_replaced, Toast.LENGTH_LONG).show();
        }
        // Navigation rules obey the app switch, so turning one on has to turn that on as well
        // or the new rule would arrive already overridden.
        config.setPackageDisabled(rule.packageName, false);

        updateRules();
    }

    private void undoPickerNavigationRule(String ruleString) {
        Log.i(TAG, "Undoing picker navigation rule: " + ruleString);
        config.removeCustomNavigationRule(ruleString);

        FilterRuleParser parser = new FilterRuleParser();
        List<FilterRule> parsed = parser.parseRules(new String[]{ruleString});
        if (!parsed.isEmpty()) {
            config.setNavigationRuleEnabled(parsed.get(0), false);
        }

        updateRules();
    }

    private void undoPickerRule(String ruleString) {
        Log.i(TAG, "Undoing picker rule: " + ruleString);
        config.removeCustomRule(ruleString);

        FilterRuleParser parser = new FilterRuleParser();
        List<FilterRule> parsed = parser.parseRules(new String[]{ruleString});
        if (!parsed.isEmpty()) {
            FilterRule rule = parsed.get(0);
            config.setRuleEnabled(rule, false);
        }

        updateRules();
    }

    private void scheduleNextRuleUpdate() {
        long nextUpdate = -1;
        long currentTime = System.currentTimeMillis();

        for (FilterRule rule : getRulesSnapshot()) {
            if (rule.isPaused && rule.pausedUntil > currentTime) {
                if (nextUpdate == -1 || rule.pausedUntil < nextUpdate) {
                    nextUpdate = rule.pausedUntil;
                }
            }
        }

        if (nextUpdate != -1) {
            long delay = Math.max(0, nextUpdate - currentTime);
            Log.d(TAG, "Scheduling rules update in " + (delay / 1000) + " seconds");
            getUiHandler().postDelayed(updateRulesRunnable, delay);
        }
    }

    private String getAppLabel(String packageName) {
        try {
            PackageManager packageManager = getPackageManager();
            ApplicationInfo appInfo = packageManager.getApplicationInfo(packageName, 0);
            return packageManager.getApplicationLabel(appInfo).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return packageName;
        }
    }
}
