package com.example.ps4secondscreen;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * PS4 Second Screen (локальная сеть): находит PS4 в Wi-Fi, показывает, что на ней запущено,
 * будит из режима покоя и открывает приложение-компаньон Tearaway Unfolded.
 * Интерфейс собран кодом, чтобы проект не зависел от XML-разметки.
 */
public class MainActivity extends Activity {
    private static final int BG = Color.parseColor("#0B1020");
    private static final int CARD = Color.parseColor("#151C33");
    private static final int PS_BLUE = Color.parseColor("#0070D1");
    private static final int GREEN = Color.parseColor("#3DDC84");
    private static final int ORANGE = Color.parseColor("#FFB020");
    private static final int GREY = Color.parseColor("#8A93B2");
    private static final int REFRESH_MS = 3000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private WifiManager.MulticastLock lock;

    private TextView stateView, nameView, detailView, appView, hintView;
    private EditText ipEdit, credEdit;
    private Button tearawayBtn;
    private LinearLayout listBox;

    private Ps4Client.Info current;    // выбранная консоль
    private boolean scanning;
    private boolean running;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            final Ps4Client.Info c = current;
            if (c != null) {
                final String ip = c.address;
                io.execute(new Runnable() {
                    @Override
                    public void run() {
                        final Ps4Client.Info n = Ps4Client.status(ip, Ps4Client.PS4_PORT, Ps4Client.LOCAL_PORT, 1200);
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                if (current != null && current.address.equals(ip)) {
                                    if (n != null) current = n;
                                    showState(n);
                                }
                            }
                        });
                    }
                });
            }
            ui.postDelayed(this, REFRESH_MS);
        }
    };

    // ------------------------------------------------------------------ жизненный цикл

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("ps4", MODE_PRIVATE);
        buildUi();
        ipEdit.setText(prefs.getString("ip", ""));
        credEdit.setText(prefs.getString("cred", ""));
        showState(null);
        scan();
    }

    @Override
    protected void onResume() {
        super.onResume();
        running = true;
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                lock = wm.createMulticastLock("ps4-second-screen");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (RuntimeException ignored) {
        }
        ui.postDelayed(poll, REFRESH_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        running = false;
        ui.removeCallbacks(poll);
        if (lock != null && lock.isHeld()) lock.release();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    // ------------------------------------------------------------------ интерфейс

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(String label, int color, View.OnClickListener l) {
        Button bt = new Button(this);
        bt.setText(label);
        bt.setTextColor(Color.WHITE);
        bt.setTypeface(Typeface.DEFAULT_BOLD);
        bt.setAllCaps(false);
        bt.setBackground(round(color, 12));
        bt.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(8);
        bt.setLayoutParams(lp);
        return bt;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 16));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    private EditText edit(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(GREY);
        e.setTextColor(Color.WHITE);
        e.setInputType(inputType);
        e.setSingleLine(true);
        return e;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(28), dp(16), dp(24));
        sv.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(text("PS4 Second Screen", 26, Color.WHITE, true));
        root.addView(text("Локально, по твоей Wi-Fi сети", 14, GREY, false));

        // --- состояние консоли ---
        LinearLayout status = card();
        stateView = text("", 14, GREY, true);
        nameView = text("", 24, Color.WHITE, true);
        detailView = text("", 14, GREY, false);
        appView = text("", 18, Color.WHITE, true);
        appView.setPadding(0, dp(12), 0, 0);
        status.addView(stateView);
        status.addView(nameView);
        status.addView(detailView);
        status.addView(appView);
        root.addView(status);

        // --- компаньон ---
        tearawayBtn = button("Tearaway Unfolded: открыть компаньон", PS_BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCompanion();
            }
        });
        root.addView(tearawayBtn);

        // --- найденные консоли ---
        root.addView(button("Найти PS4 в сети", PS_BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scan();
            }
        }));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        // --- подключение по IP ---
        LinearLayout ipCard = card();
        ipCard.addView(text("Подключиться по IP", 16, Color.WHITE, true));
        ipEdit = edit("например 192.168.1.50", InputType.TYPE_CLASS_TEXT);
        ipCard.addView(ipEdit);
        ipCard.addView(button("Подключить", Color.parseColor("#2A3560"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                connectIp();
            }
        }));
        root.addView(ipCard);

        // --- пробуждение ---
        LinearLayout wakeCard = card();
        wakeCard.addView(text("Разбудить PS4", 16, Color.WHITE, true));
        hintView = text("Нужен user-credential твоей учётной записи (получается при привязке приложения к PS4). "
                + "В настройках PS4 включи «Включать PS4 из сети» и режим покоя с подключением к сети.", 12, GREY, false);
        wakeCard.addView(hintView);
        credEdit = edit("user-credential", InputType.TYPE_CLASS_TEXT);
        wakeCard.addView(credEdit);
        wakeCard.addView(button("Разбудить", Color.parseColor("#2A3560"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                wake();
            }
        }));
        root.addView(wakeCard);

        setContentView(sv);
    }

    // ------------------------------------------------------------------ действия

    private void scan() {
        if (scanning) return;
        scanning = true;
        stateView.setText("Ищу PS4 в сети...");
        stateView.setTextColor(ORANGE);
        io.execute(new Runnable() {
            @Override
            public void run() {
                final List<Ps4Client.Info> found = Ps4Client.search("255.255.255.255", Ps4Client.PS4_PORT, Ps4Client.LOCAL_PORT, 2500);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        scanning = false;
                        showList(found);
                        if (!found.isEmpty() && current == null) select(found.get(0));
                        else showState(current);
                        if (found.isEmpty() && current == null) {
                            Toast.makeText(MainActivity.this, "PS4 не найдена. Проверь Wi-Fi или введи IP.", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        });
    }

    private void showList(List<Ps4Client.Info> found) {
        listBox.removeAllViews();
        for (final Ps4Client.Info i : found) {
            Button bt = button(i.hostName + "  •  " + i.address, Color.parseColor("#2A3560"), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    select(i);
                }
            });
            listBox.addView(bt);
        }
    }

    private void select(Ps4Client.Info i) {
        current = i;
        prefs.edit().putString("ip", i.address).apply();
        ipEdit.setText(i.address);
        showState(i);
    }

    private void connectIp() {
        final String ip = ipEdit.getText().toString().trim();
        if (ip.isEmpty()) {
            Toast.makeText(this, "Введи IP-адрес PS4", Toast.LENGTH_SHORT).show();
            return;
        }
        stateView.setText("Подключаюсь к " + ip + "...");
        stateView.setTextColor(ORANGE);
        io.execute(new Runnable() {
            @Override
            public void run() {
                final Ps4Client.Info n = Ps4Client.status(ip, Ps4Client.PS4_PORT, Ps4Client.LOCAL_PORT, 2000);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (n == null) {
                            Toast.makeText(MainActivity.this, "PS4 по адресу " + ip + " не отвечает", Toast.LENGTH_LONG).show();
                            showState(current);
                        } else {
                            select(n);
                        }
                    }
                });
            }
        });
    }

    private void wake() {
        final String ip = ipEdit.getText().toString().trim();
        final String cred = credEdit.getText().toString().trim();
        if (ip.isEmpty()) {
            Toast.makeText(this, "Сначала найди PS4 или введи IP", Toast.LENGTH_SHORT).show();
            return;
        }
        prefs.edit().putString("cred", cred).apply();
        io.execute(new Runnable() {
            @Override
            public void run() {
                final boolean ok = Ps4Client.wake(ip, Ps4Client.PS4_PORT, Ps4Client.LOCAL_PORT, cred);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this,
                                ok ? "Сигнал пробуждения отправлен" : "Проверь user-credential и сеть",
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    /**
     * Компаньон Tearaway Unfolded — это не отдельное приложение, а экран «Второй экран» (Second Screen)
     * внутри официального PlayStation App. Поэтому просто запускаем PlayStation App.
     */
    private static final String PS_APP_PACKAGE = "com.scee.psxandroid";

    private void openCompanion() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(PS_APP_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(launch);
                Toast.makeText(this, "Открой в PlayStation App «Второй экран»: там компаньон Tearaway", Toast.LENGTH_LONG).show();
                return;
            } catch (ActivityNotFoundException ignored) {
                // падаем ниже на запасной вариант
            }
        }
        Toast.makeText(this, "Не найден PlayStation App: компаньон Tearaway работает внутри него", Toast.LENGTH_LONG).show();
        Intent play = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + PS_APP_PACKAGE));
        play.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(play);
        } catch (ActivityNotFoundException e) {
            Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + PS_APP_PACKAGE));
            web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(web);
            } catch (ActivityNotFoundException e2) {
                Toast.makeText(this, "Не удалось открыть магазин приложений", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ------------------------------------------------------------------ отображение

    private static boolean isTearaway(Ps4Client.Info i) {
        return i != null && i.appName != null && i.appName.toLowerCase(Locale.ROOT).contains("tearaway");
    }

    private void showState(Ps4Client.Info i) {
        if (i == null) {
            if (current == null) {
                stateView.setText("PS4 не выбрана");
                stateView.setTextColor(GREY);
                nameView.setText("—");
                detailView.setText("Нажми «Найти PS4 в сети» или введи IP.");
                appView.setText("");
            } else {
                stateView.setText("НЕТ ОТВЕТА");
                stateView.setTextColor(Color.parseColor("#FF5C5C"));
                detailView.setText(current.address + " не отвечает. Выключена или другая сеть.");
            }
            return;
        }
        if (i.isOn()) {
            stateView.setText("● ВКЛЮЧЕНА");
            stateView.setTextColor(GREEN);
        } else if (i.isStandby()) {
            stateView.setText("● РЕЖИМ ПОКОЯ");
            stateView.setTextColor(ORANGE);
        } else {
            stateView.setText("● " + i.statusCode + " " + i.statusText);
            stateView.setTextColor(GREY);
        }
        nameView.setText(i.hostName);
        String d = i.address + "  •  " + i.hostType;
        if (!i.systemVersion.isEmpty()) d += "  •  прошивка " + i.systemVersion;
        detailView.setText(d);
        if (i.hasApp()) {
            String a = "Сейчас: " + i.appName;
            if (!i.titleId.isEmpty()) a += "  (" + i.titleId + ")";
            appView.setText(a);
        } else {
            appView.setText(i.isOn() ? "Сейчас: главный экран" : "");
        }
        if (isTearaway(i)) {
            tearawayBtn.setText("Tearaway Unfolded запущена — открыть компаньон");
            tearawayBtn.setBackground(round(GREEN, 12));
            tearawayBtn.setTextColor(Color.BLACK);
        } else {
            tearawayBtn.setText("Tearaway Unfolded: открыть компаньон");
            tearawayBtn.setBackground(round(PS_BLUE, 12));
            tearawayBtn.setTextColor(Color.WHITE);
        }
    }
}
