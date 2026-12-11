package com.sparrow.vpn;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int REQ_VPN = 1;

    private SharedPreferences prefs;
    private EditText subEdit;
    private TextView status, info;
    private Button connectBtn;
    private ListView list;
    private ArrayAdapter<String> adapter;
    private final List<Server> servers = new ArrayList<Server>();
    private final Map<String, Long> pings = new ConcurrentHashMap<String, Long>(); // raw link -> ms, -1 = no answer
    private final Handler ui = new Handler();
    private String pendingLink;
    private volatile boolean autotestRunning;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("main", MODE_PRIVATE);
        buildUi();
        subEdit.setText(prefs.getString("sub", ""));
        servers.addAll(LinkParser.parseSubscription(prefs.getString("links", "")));
        render();
        int sel = prefs.getInt("sel", -1);
        if (sel >= 0 && sel < servers.size()) list.setItemChecked(sel, true);
        ui.post(poll);
        showCoreVersion();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i == null || !i.getBooleanExtra("autotest", false)) return;
        final String sub = i.getStringExtra("sub");
        if (sub == null || sub.isEmpty() || autotestRunning) return;
        autotestRunning = true;
        new Thread(new Runnable() {
            public void run() { autotest(sub); }
        }).start();
    }

    // ---------------- UI ----------------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private Button button(String text) {
        Button bt = new Button(this);
        bt.setText(text);
        return bt;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(8));

        TextView title = new TextView(this);
        title.setText("Sparrow VPN");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        subEdit = new EditText(this);
        subEdit.setHint("https://… ссылка подписки");
        subEdit.setSingleLine(true);
        subEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(subEdit);

        LinearLayout row = new LinearLayout(this);
        Button load = button("Загрузить");
        Button ping = button("Пинг");
        Button net = button("Интернет?");
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        row.addView(load, w);
        row.addView(ping, new LinearLayout.LayoutParams(w));
        row.addView(net, new LinearLayout.LayoutParams(w));
        root.addView(row);

        connectBtn = button("Подключить");
        connectBtn.setTextSize(20);
        connectBtn.setMinHeight(dp(64));
        root.addView(connectBtn);

        status = new TextView(this);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        status.setPadding(0, dp(4), 0, dp(4));
        root.addView(status);

        list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_single_choice, new ArrayList<String>());
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        info = new TextView(this);
        info.setTextSize(12);
        info.setTextColor(Color.GRAY);
        info.setMaxLines(6);
        root.addView(info);

        setContentView(root);

        load.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { loadClicked(); }
        });
        ping.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { bg(new Runnable() { public void run() { pingAll(); } }); }
        });
        net.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { bg(new Runnable() { public void run() { internetCheck(); } }); }
        });
        connectBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggle(); }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                prefs.edit().putInt("sel", pos).apply();
            }
        });
    }

    private void bg(Runnable r) {
        new Thread(r).start();
    }

    private void say(final String text) {
        ui.post(new Runnable() {
            public void run() { info.setText(text); }
        });
    }

    private void render() {
        List<String> rows = new ArrayList<String>();
        for (Server s : servers) {
            String line = s.name;
            if (!s.supported) {
                line += "\n   не поддерживается: " + s.why;
            } else {
                Long p = pings.get(s.raw);
                if (p != null) line += p < 0 ? "   — нет ответа" : "   " + p + " мс";
            }
            rows.add(line);
        }
        adapter.clear();
        adapter.addAll(rows);
        adapter.notifyDataSetChanged();
    }

    private final Runnable poll = new Runnable() {
        public void run() {
            String st = SprVpnService.state;
            if (st.equals("on")) {
                status.setText("Подключено: " + SprVpnService.serverName);
                status.setTextColor(Color.rgb(40, 160, 60));
                connectBtn.setText("Отключить");
            } else if (st.equals("connecting")) {
                status.setText("Подключение…");
                status.setTextColor(Color.rgb(200, 140, 0));
                connectBtn.setText("Отключить");
            } else if (st.equals("error")) {
                status.setText("Ошибка: " + SprVpnService.error);
                status.setTextColor(Color.rgb(200, 40, 40));
                connectBtn.setText("Подключить");
            } else {
                status.setText("Отключено");
                status.setTextColor(Color.GRAY);
                connectBtn.setText("Подключить");
            }
            ui.postDelayed(this, 700);
        }
    };

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(poll);
        super.onDestroy();
    }

    // ---------------- actions ----------------

    private void showCoreVersion() {
        bg(new Runnable() {
            public void run() {
                StringBuilder sb = new StringBuilder();
                sb.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT)
                        .append("), ").append(Build.CPU_ABI).append('\n');
                try {
                    String v = Core.run(MainActivity.this, Core.SINGBOX, 4096, "version");
                    sb.append("ядро: ").append(v.split("\n")[0].trim()).append('\n');
                } catch (Exception e) {
                    sb.append("ядро: ошибка ").append(e.getMessage()).append('\n');
                }
                try {
                    String v = Core.run(MainActivity.this, Core.HELPER, 4096, "version");
                    sb.append("помощник: ").append(v.trim());
                } catch (Exception e) {
                    sb.append("помощник: ошибка ").append(e.getMessage());
                }
                writeFile("env.txt", sb.toString() + "\n");
                say(sb.toString());
            }
        });
    }

    private void loadClicked() {
        final String url = subEdit.getText().toString().trim();
        if (!url.startsWith("http")) {
            say("Вставьте ссылку подписки, которая начинается с https://");
            return;
        }
        bg(new Runnable() {
            public void run() {
                try {
                    load(url);
                    pingAll();
                } catch (Exception e) {
                    say("Ошибка подписки: " + e.getMessage());
                }
            }
        });
    }

    /** Downloads and parses the subscription; blocks until the list on screen is updated. */
    private List<Server> load(String url) throws Exception {
        say("Загружаю подписку…");
        String body = Net.fetch(this, url);
        final List<Server> res = LinkParser.parseSubscription(body);
        if (res.isEmpty()) throw new Exception("в подписке не найдено серверов");
        StringBuilder sb = new StringBuilder();
        for (Server s : res) sb.append(s.raw).append('\n');
        prefs.edit().putString("sub", url).putString("links", sb.toString()).putInt("sel", 0).apply();
        final CountDownLatch done = new CountDownLatch(1);
        ui.post(new Runnable() {
            public void run() {
                servers.clear();
                servers.addAll(res);
                pings.clear();
                render();
                list.setItemChecked(0, true);
                done.countDown();
            }
        });
        done.await();
        int ok = 0;
        for (Server s : res) if (s.supported) ok++;
        say("Серверов: " + res.size() + ", поддерживается: " + ok);
        return res;
    }

    /** TCP ping of every server, 8 at a time. */
    private void pingAll() {
        final List<Server> copy = new ArrayList<Server>();
        final CountDownLatch got = new CountDownLatch(1);
        ui.post(new Runnable() {
            public void run() { copy.addAll(servers); got.countDown(); }
        });
        try { got.await(); } catch (InterruptedException e) { return; }
        say("Проверяю пинг…");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<Void>> jobs = new ArrayList<Callable<Void>>();
        for (final Server s : copy) {
            if (!s.supported) continue;
            jobs.add(new Callable<Void>() {
                public Void call() {
                    pings.put(s.raw, Net.tcpPing(s.host, s.port, 4000));
                    ui.post(new Runnable() { public void run() { render(); } });
                    return null;
                }
            });
        }
        try { pool.invokeAll(jobs); } catch (InterruptedException ignored) { }
        pool.shutdown();
        int ok = 0;
        for (Long v : pings.values()) if (v != null && v > 0) ok++;
        say("Пинг готов: отвечают " + ok + " из " + jobs.size());
    }

    private long internetCheck() {
        say("Проверяю интернет…");
        long ms = Net.checkInternet();
        say(ms > 0 ? "Интернет есть: " + ms + " мс" : "Интернета нет");
        return ms;
    }

    private void toggle() {
        String st = SprVpnService.state;
        if (st.equals("on") || st.equals("connecting")) {
            startService(new Intent(this, SprVpnService.class).setAction(SprVpnService.ACTION_STOP));
            return;
        }
        int pos = list.getCheckedItemPosition();
        if (pos < 0 || pos >= servers.size()) {
            say("Выберите сервер в списке");
            return;
        }
        Server s = servers.get(pos);
        if (!s.supported) {
            say("Этот сервер не поддерживается: " + s.why);
            return;
        }
        pendingLink = s.raw;
        Intent p = VpnService.prepare(this);
        if (p != null) startActivityForResult(p, REQ_VPN);
        else onActivityResult(REQ_VPN, RESULT_OK, null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_VPN) return;
        if (res == RESULT_OK && pendingLink != null) {
            SprVpnService.state = "connecting";
            startService(new Intent(this, SprVpnService.class)
                    .setAction(SprVpnService.ACTION_START).putExtra("link", pendingLink));
        } else {
            say("Разрешение на VPN не дано");
        }
    }

    // ---------------- automatic test (GitHub Actions) ----------------

    private void writeFile(String name, String text) {
        try {
            FileOutputStream o = new FileOutputStream(new File(getFilesDir(), name));
            o.write(text.getBytes("UTF-8"));
            o.close();
        } catch (Exception ignored) {
        }
    }

    /** Load, ping, connect to the fastest server, check the internet. Results go to files/autotest.txt. */
    private void autotest(String url) {
        StringBuilder r = new StringBuilder();
        String nServers = "0", vpn = "SKIP", internet = "SKIP";
        int pinged = 0;
        try {
            List<Server> res = load(url);
            nServers = String.valueOf(res.size());
            r.append("servers=").append(res.size()).append('\n');
            pingAll();
            Server best = null;
            int bestIdx = -1;
            for (int i = 0; i < res.size(); i++) {
                Server s = res.get(i);
                Long p = pings.get(s.raw);
                r.append("ping: ").append(s.name).append(" = ")
                        .append(!s.supported ? "не поддерживается (" + s.why + ")" : p == null || p < 0 ? "нет ответа" : p + " мс")
                        .append('\n');
                if (s.supported && p != null && p > 0) {
                    pinged++;
                    if (best == null || p < pings.get(best.raw)) { best = s; bestIdx = i; }
                }
            }
            writeFile("autotest.txt", r.toString());
            if (best == null) throw new Exception("ни один сервер не ответил на пинг");
            r.append("chosen: ").append(best.name).append('\n');
            final int idx = bestIdx;
            ui.post(new Runnable() {
                public void run() {
                    list.setItemChecked(idx, true);
                    prefs.edit().putInt("sel", idx).apply();
                    toggle();
                }
            });
            long end = System.currentTimeMillis() + 120000;
            Thread.sleep(1500);
            while (System.currentTimeMillis() < end) {
                String st = SprVpnService.state;
                if (st.equals("on") || st.equals("error")) break;
                Thread.sleep(500);
            }
            String st = SprVpnService.state;
            vpn = st.equals("on") ? "ON" : st.equals("error") ? "ERROR" : "TIMEOUT";
            r.append("vpn: ").append(st).append(st.equals("error") ? " " + SprVpnService.error : "").append('\n');
            if (st.equals("on")) {
                Thread.sleep(3000);
                long ms = internetCheck();
                internet = ms > 0 ? "OK(" + ms + "ms)" : "FAIL";
                r.append("internet: ").append(internet).append('\n');
            }
        } catch (Exception e) {
            r.append("error: ").append(e.getMessage()).append('\n');
        }
        r.append("RESULT servers=").append(nServers).append(" pinged=").append(pinged)
                .append(" vpn=").append(vpn).append(" internet=").append(internet).append('\n');
        writeFile("autotest.txt", r.toString());
        autotestRunning = false;
    }
}
