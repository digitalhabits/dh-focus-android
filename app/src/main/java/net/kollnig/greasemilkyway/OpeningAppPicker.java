package net.kollnig.greasemilkyway;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.SearchView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class OpeningAppPicker extends RecyclerView.Adapter<OpeningAppPicker.AppHolder> {
    private final MainActivity activity;
    private final OpeningPause pause;
    private final Runnable changed;
    private final Map<String, String> labels = new HashMap<>();
    private final List<String> visible = new ArrayList<>();

    OpeningAppPicker(MainActivity activity, Runnable changed) {
        this.activity = activity;
        this.changed = changed;
        pause = new OpeningPause(activity);
    }

    void show() {
        View content = activity.getLayoutInflater().inflate(R.layout.opening_picker, null);
        RecyclerView apps = content.findViewById(R.id.opening_apps);
        apps.setLayoutManager(new LinearLayoutManager(activity));
        apps.setAdapter(this);
        TextView stats = content.findViewById(R.id.opening_stats);
        stats.setText(activity.getString(R.string.opening_stats,
                pause.prompts(), pause.declined(), pause.completed()));
        SearchView search = content.findViewById(R.id.opening_search);
        search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextSubmit(String query) { return false; }
            @Override public boolean onQueryTextChange(String query) {
                filter(query);
                return true;
            }
        });
        new MaterialAlertDialogBuilder(activity).setTitle(R.string.opening_pause)
                .setView(content).setPositiveButton(R.string.opening_done, null).show();
        search.clearFocus();
        new Thread(() -> {
            Map<String, String> installed = loadApps();
            activity.runOnUiThread(() -> {
                if (!content.isAttachedToWindow()) return;
                labels.putAll(installed);
                filter(search.getQuery().toString());
            });
        }).start();
    }

    private Map<String, String> loadApps() {
        PackageManager pm = activity.getPackageManager();
        Map<String, String> apps = new HashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            String pkg = info.activityInfo.packageName;
            if (!pkg.equals(activity.getPackageName())) {
                apps.put(pkg, info.activityInfo.applicationInfo.loadLabel(pm).toString());
            }
        }
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo info : pm.queryIntentActivities(home, 0)) {
            apps.remove(info.activityInfo.packageName);
        }
        return apps;
    }

    private void filter(String query) {
        String needle = query.trim().toLowerCase(Locale.getDefault());
        visible.clear();
        for (String pkg : labels.keySet()) {
            if (labels.get(pkg).toLowerCase(Locale.getDefault()).contains(needle)) visible.add(pkg);
        }
        Collator order = Collator.getInstance();
        visible.sort((a, b) -> order.compare(labels.get(a), labels.get(b)));
        notifyDataSetChanged();
    }

    @Override public int getItemCount() { return visible.size(); }

    @NonNull @Override
    public AppHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        View row = activity.getLayoutInflater().inflate(R.layout.item_opening_app, parent, false);
        return new AppHolder(row);
    }

    @Override public void onBindViewHolder(@NonNull AppHolder row, int position) {
        String pkg = visible.get(position);
        String label = labels.get(pkg);
        row.switchView.setText(label);
        row.icon.setImageDrawable(AppCatalog.getIcon(activity, pkg));
        row.switchView.setChecked(pause.selected().contains(pkg));
        row.itemView.setOnClickListener(v -> row.switchView.performClick());
        row.switchView.setOnClickListener(v -> {
            boolean enable = row.switchView.isChecked();
            Runnable save = () -> {
                pause.select(pkg, enable);
                int index = visible.indexOf(pkg);
                if (index >= 0) notifyItemChanged(index);
                changed.run();
            };
            if (enable) save.run();
            else {
                row.switchView.setChecked(true);
                activity.runWithFrictionGate(activity.getString(R.string.opening_disable, label), save);
            }
        });
    }

    static final class AppHolder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final MaterialSwitch switchView;

        AppHolder(View view) {
            super(view);
            icon = view.findViewById(R.id.app_icon);
            switchView = view.findViewById(R.id.package_switch);
        }
    }
}
