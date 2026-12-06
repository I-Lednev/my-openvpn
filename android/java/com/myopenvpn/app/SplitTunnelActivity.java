package com.myopenvpn.app;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Global per-app split tunneling. Stored in AppRules, shared by every profile,
 * including profiles imported or deleted later.
 */
public class SplitTunnelActivity extends Activity {
    private static final class AppRow {
        final String packageName;
        final String label;
        final Drawable icon;

        AppRow(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private final List<AppRow> all = new ArrayList<>();
    private final List<AppRow> visible = new ArrayList<>();
    private Set<String> selectedNow = new HashSet<>();
    private AppAdapter adapter;
    private EditText search;
    private TextView countView;
    private TextView modeNote;
    private TextView emptyView;
    private ProgressBar progress;
    private ListView list;
    private RadioButton allowRadio;
    private RadioButton denyRadio;
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        buildUi();
        loadApps();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 12));
        setContentView(root);

        TextView back = Ui.action(this, "‹ Назад");
        back.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(back);

        TextView title = Ui.text(this, "Раздельное туннелирование", 24, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        Ui.margins(title, 0, Ui.dp(this, 4), 0, 0);

        TextView info = Ui.text(this,
                "Эти правила общие для всех профилей: старых, новых и будущих. "
                        + "Импорт, переименование или удаление профиля их не сбрасывает.",
                13, Ui.MUTED);
        info.setLineSpacing(0, 1.08f);
        root.addView(info);
        Ui.margins(info, 0, Ui.dp(this, 4), 0, 0);

        TextView honest = Ui.text(this,
                "Правила реально передаются в VpnService.Builder через addAllowedApplication / "
                        + "addDisallowedApplication, но зашифрованного туннеля нет, поэтому на реальный "
                        + "интернет-трафик они сейчас не влияют.",
                12, Ui.ORANGE);
        honest.setLineSpacing(0, 1.06f);
        root.addView(honest);
        Ui.margins(honest, 0, Ui.dp(this, 8), 0, 0);

        LinearLayout modeCard = Ui.card(this);
        modeCard.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        allowRadio = new RadioButton(this);
        allowRadio.setId(View.generateViewId());
        allowRadio.setText("Только выбранные приложения используют VPN");
        allowRadio.setTextSize(14);
        allowRadio.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        denyRadio = new RadioButton(this);
        denyRadio.setId(View.generateViewId());
        denyRadio.setText("Все приложения, кроме выбранных");
        denyRadio.setTextSize(14);
        denyRadio.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        group.addView(allowRadio);
        group.addView(denyRadio);
        modeCard.addView(group);

        modeNote = Ui.text(this, "", 12, Ui.MUTED);
        modeNote.setLineSpacing(0, 1.06f);
        modeCard.addView(modeNote);
        Ui.margins(modeNote, 0, Ui.dp(this, 6), 0, 0);
        root.addView(modeCard);
        Ui.margins(modeCard, 0, Ui.dp(this, 12), 0, 0);

        boolean allow = AppRules.MODE_ALLOW.equals(AppRules.mode(this));
        if (allow) {
            allowRadio.setChecked(true);
        } else {
            denyRadio.setChecked(true);
        }
        updateModeNote();
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup g, int checkedId) {
                AppRules.setMode(SplitTunnelActivity.this,
                        checkedId == denyRadio.getId() ? AppRules.MODE_DENY : AppRules.MODE_ALLOW);
                updateModeNote();
            }
        });

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Поиск приложения или пакета");
        search.setTextSize(14);
        search.setBackground(Ui.rounded(android.graphics.Color.WHITE, 12, this));
        search.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        root.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(search, 0, Ui.dp(this, 12), 0, 0);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                applyFilter();
            }
        });

        LinearLayout tools = Ui.row(this);
        countView = Ui.text(this, "Загрузка приложений…", 12, Ui.MUTED);
        tools.addView(countView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView selectAll = Ui.action(this, "Выбрать");
        TextView clearVisible = Ui.action(this, "Снять");
        selectAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectVisible(true);
            }
        });
        clearVisible.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectVisible(false);
            }
        });
        tools.addView(selectAll);
        tools.addView(clearVisible);
        root.addView(tools);
        Ui.margins(tools, 0, Ui.dp(this, 4), 0, 0);

        TextView hint = Ui.text(this,
                "«Выбрать» и «Снять» действуют на видимый список с учётом поиска.", 11, Ui.MUTED);
        root.addView(hint);

        FrameLayout listHolder = new FrameLayout(this);
        root.addView(listHolder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        Ui.margins(listHolder, 0, Ui.dp(this, 6), 0, 0);

        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        listHolder.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this);
        FrameLayout.LayoutParams progressLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressLp.gravity = Gravity.CENTER;
        listHolder.addView(progress, progressLp);

        emptyView = Ui.text(this, "Ничего не найдено", 13, Ui.MUTED);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        FrameLayout.LayoutParams emptyLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyLp.gravity = Gravity.CENTER;
        listHolder.addView(emptyView, emptyLp);

        adapter = new AppAdapter();
        list.setAdapter(adapter);

        TextView resetAll = Ui.text(this, "Сбросить весь выбор", 12, Ui.RED);
        resetAll.setGravity(Gravity.CENTER);
        resetAll.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        root.addView(resetAll);
        resetAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRules.clear(SplitTunnelActivity.this);
                selectedNow.clear();
                adapter.notifyDataSetChanged();
                updateCount();
                Toast.makeText(SplitTunnelActivity.this, "Выбор очищен", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void updateModeNote() {
        if (modeNote == null) {
            return;
        }
        if (denyRadio.isChecked()) {
            modeNote.setText("VPN применяется ко всем приложениям, кроме отмеченных. "
                    + "Отметьте те, которые должны ходить напрямую.");
        } else {
            modeNote.setText("VPN применяется только к отмеченным приложениям. "
                    + "Нужно отметить хотя бы одно, иначе подключение будет отменено.");
        }
    }

    private void loadApps() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<InstalledApps.App> loadedApps = InstalledApps.load(SplitTunnelActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        all.clear();
                        for (InstalledApps.App a : loadedApps) {
                            all.add(new AppRow(a.packageName, a.label, a.icon));
                        }
                        loaded = true;
                        progress.setVisibility(View.GONE);
                        applyFilter();
                    }
                });
            }
        }, "apps-load").start();
    }

    private void applyFilter() {
        if (!loaded || adapter == null) {
            return;
        }
        selectedNow = AppRules.selected(this);
        String q = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        visible.clear();
        for (AppRow row : all) {
            if (q.isEmpty()
                    || row.label.toLowerCase(Locale.ROOT).contains(q)
                    || row.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                visible.add(row);
            }
        }
        adapter.notifyDataSetChanged();
        updateCount();
        emptyView.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void updateCount() {
        if (countView == null) {
            return;
        }
        selectedNow = AppRules.selected(this);
        int selected = selectedNow.size();
        String text = "Выбрано: " + selected + " из " + all.size();
        if (visible.size() != all.size()) {
            text += " · видно " + visible.size();
        }
        countView.setText(text);
    }

    private void selectVisible(boolean select) {
        Set<String> packages = new HashSet<>();
        for (AppRow row : visible) {
            packages.add(row.packageName);
        }
        if (select) {
            AppRules.addAll(this, packages);
        } else {
            AppRules.removeAll(this, packages);
        }
        selectedNow = AppRules.selected(this);
        adapter.notifyDataSetChanged();
        updateCount();
    }

    private final class AppAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return visible.size();
        }

        @Override
        public Object getItem(int position) {
            return visible.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            Holder holder;
            if (convertView == null) {
                row = new LinearLayout(SplitTunnelActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(SplitTunnelActivity.this, 12),
                        Ui.dp(SplitTunnelActivity.this, 8),
                        Ui.dp(SplitTunnelActivity.this, 8),
                        Ui.dp(SplitTunnelActivity.this, 8));
                row.setBackgroundColor(android.graphics.Color.WHITE);
                row.setMinimumHeight(Ui.dp(SplitTunnelActivity.this, 62));

                holder = new Holder();
                holder.icon = new ImageView(SplitTunnelActivity.this);
                holder.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(holder.icon, new LinearLayout.LayoutParams(
                        Ui.dp(SplitTunnelActivity.this, 40), Ui.dp(SplitTunnelActivity.this, 40)));

                LinearLayout texts = Ui.column(SplitTunnelActivity.this);
                texts.setPadding(Ui.dp(SplitTunnelActivity.this, 12), 0, Ui.dp(SplitTunnelActivity.this, 8), 0);
                holder.label = Ui.text(SplitTunnelActivity.this, "", 14, Ui.TEXT);
                holder.pkg = Ui.text(SplitTunnelActivity.this, "", 10, Ui.MUTED);
                texts.addView(holder.label);
                texts.addView(holder.pkg);
                row.addView(texts, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                holder.check = new CheckBox(SplitTunnelActivity.this);
                holder.check.setClickable(false);
                holder.check.setFocusable(false);
                holder.check.setPadding(0, 0, 0, 0);
                row.addView(holder.check);
                row.setTag(holder);
            } else {
                row = (LinearLayout) convertView;
                holder = (Holder) row.getTag();
            }

            final AppRow item = visible.get(position);
            holder.label.setText(item.label);
            holder.pkg.setText(item.packageName);
            if (item.icon != null) {
                holder.icon.setImageDrawable(item.icon);
            } else {
                holder.icon.setImageResource(android.R.drawable.sym_def_app_icon);
            }
            holder.check.setChecked(selectedNow.contains(item.packageName));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean now = !AppRules.isSelected(SplitTunnelActivity.this, item.packageName);
                    AppRules.setSelected(SplitTunnelActivity.this, item.packageName, now);
                    if (now) {
                        selectedNow.add(item.packageName);
                    } else {
                        selectedNow.remove(item.packageName);
                    }
                    LinearLayout parentRow = (LinearLayout) v;
                    Holder h = (Holder) parentRow.getTag();
                    h.check.setChecked(now);
                    updateCount();
                }
            });
            return row;
        }
    }

    private static final class Holder {
        ImageView icon;
        TextView label;
        TextView pkg;
        CheckBox check;
    }
}
