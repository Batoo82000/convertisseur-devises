package fr.batoo.devises;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    // Ordre d'affichage : EUR, VND, THB
    private static final String[] CODES = {"eur", "vnd", "thb"};
    private static final String[] NAMES = {"Euro", "Dong vietnamien", "Baht thaïlandais"};
    private static final String[] SYMBOLS = {"€", "₫", "฿"};
    private static final int[] DECIMALS = {2, 0, 2};

    private static final long REFRESH_MS = 10 * 60 * 1000L; // toutes les 10 min tant que l'appli est ouverte

    private final EditText[] fields = new EditText[3];
    private TextView status;
    private TextView refreshBtn;

    // Taux : 1 EUR = rates[i] unités de la devise i
    private final double[] rates = {1, 0, 0};
    private boolean hasRates = false;
    private boolean updating = false;
    private int lastEdited = 0;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            fetchRates();
            main.postDelayed(this, REFRESH_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("taux", MODE_PRIVATE);
        setContentView(buildUi());
        loadCachedRates();
    }

    @Override protected void onResume() {
        super.onResume();
        main.removeCallbacks(periodic);
        main.post(periodic);
    }

    @Override protected void onPause() {
        super.onPause();
        main.removeCallbacks(periodic);
    }

    // ---------- Interface ----------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private View buildUi() {
        int ink = getColor(R.color.ink), muted = getColor(R.color.muted), accent = getColor(R.color.accent);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(36), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Convertisseur");
        title.setTextColor(ink);
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Tape un montant dans n'importe quel champ");
        sub.setTextColor(muted);
        sub.setTextSize(14);
        sub.setPadding(0, dp(2), 0, dp(20));
        root.addView(sub);

        for (int i = 0; i < 3; i++) {
            root.addView(buildRow(i, ink, muted, accent));
        }

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, dp(8), 0, 0);

        status = new TextView(this);
        status.setTextColor(muted);
        status.setTextSize(13);
        status.setText("Chargement des taux…");
        foot.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        refreshBtn = new TextView(this);
        refreshBtn.setText("Actualiser");
        refreshBtn.setTextColor(accent);
        refreshBtn.setTextSize(15);
        refreshBtn.setTypeface(Typeface.DEFAULT_BOLD);
        refreshBtn.setPadding(dp(14), dp(12), dp(4), dp(12));
        refreshBtn.setOnClickListener(v -> fetchRates());
        foot.addView(refreshBtn);

        root.addView(foot);
        return root;
    }

    private View buildRow(int i, int ink, int muted, int accent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(14), dp(18), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.card));
        bg.setCornerRadius(dp(18));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);

        TextView label = new TextView(this);
        label.setText(CODES[i].toUpperCase(Locale.ROOT) + "  ·  " + NAMES[i]);
        label.setTextColor(muted);
        label.setTextSize(13);
        card.addView(label);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setTextColor(ink);
        et.setHintTextColor(0x55F2F4F6);
        et.setHint("0");
        et.setTextSize(30);
        et.setTypeface(Typeface.DEFAULT_BOLD);
        et.setBackground(null);
        et.setPadding(0, dp(4), 0, dp(4));
        et.setSingleLine(true);
        et.setSelectAllOnFocus(true);
        final int idx = i;
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (updating) return;
                lastEdited = idx;
                recompute();
            }
        });
        fields[i] = et;
        line.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView sym = new TextView(this);
        sym.setText(SYMBOLS[i]);
        sym.setTextColor(accent);
        sym.setTextSize(26);
        sym.setPadding(dp(10), 0, 0, 0);
        line.addView(sym);

        card.addView(line);
        return card;
    }

    // ---------- Conversion ----------

    private static double parse(String s) {
        String t = s.replaceAll("[\\s\\u00A0\\u202F]", "").replace(',', '.');
        // garde uniquement le dernier point comme séparateur décimal
        int last = t.lastIndexOf('.');
        if (last >= 0) t = t.substring(0, last).replace(".", "") + t.substring(last);
        if (t.isEmpty() || t.equals(".")) return Double.NaN;
        try { return Double.parseDouble(t); } catch (NumberFormatException e) { return Double.NaN; }
    }

    private static String format(double v, int decimals) {
        DecimalFormatSymbols sy = DecimalFormatSymbols.getInstance(Locale.FRANCE);
        sy.setGroupingSeparator(' ');
        sy.setDecimalSeparator(',');
        StringBuilder p = new StringBuilder("#,##0");
        if (decimals > 0) { p.append('.'); for (int i = 0; i < decimals; i++) p.append('0'); }
        DecimalFormat df = new DecimalFormat(p.toString(), sy);
        return df.format(v);
    }

    private void recompute() {
        if (!hasRates) return;
        double v = parse(fields[lastEdited].getText().toString());
        updating = true;
        for (int j = 0; j < 3; j++) {
            if (j == lastEdited) continue;
            if (Double.isNaN(v)) {
                fields[j].setText("");
            } else {
                double eur = v / rates[lastEdited];
                fields[j].setText(format(eur * rates[j], DECIMALS[j]));
            }
        }
        updating = false;
    }

    // ---------- Taux de change ----------

    private void loadCachedRates() {
        float vnd = prefs.getFloat("vnd", 0), thb = prefs.getFloat("thb", 0);
        if (vnd > 0 && thb > 0) {
            rates[1] = vnd; rates[2] = thb; hasRates = true;
            showStatus(prefs.getString("date", "?"), true);
        }
    }

    private void fetchRates() {
        refreshBtn.setEnabled(false);
        refreshBtn.setAlpha(0.4f);
        io.execute(() -> {
            double[] r = null; String date = null;
            // 1) currency-api (jsDelivr)  2) miroir Cloudflare  3) open.er-api.com — tous gratuits, sans clé
            String[] urls = {
                "https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/eur.min.json",
                "https://latest.currency-api.pages.dev/v1/currencies/eur.min.json"
            };
            for (String u : urls) {
                try {
                    JSONObject o = new JSONObject(get(u));
                    JSONObject e = o.getJSONObject("eur");
                    r = new double[]{e.getDouble("vnd"), e.getDouble("thb")};
                    date = frenchDate(o.optString("date", ""));
                    break;
                } catch (Exception ignored) {}
            }
            if (r == null) {
                try {
                    JSONObject o = new JSONObject(get("https://open.er-api.com/v6/latest/EUR"));
                    JSONObject e = o.getJSONObject("rates");
                    r = new double[]{e.getDouble("VND"), e.getDouble("THB")};
                    date = new SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE)
                            .format(new Date(o.getLong("time_last_update_unix") * 1000L));
                } catch (Exception ignored) {}
            }
            final double[] fr = r; final String fd = date;
            main.post(() -> {
                refreshBtn.setEnabled(true);
                refreshBtn.setAlpha(1f);
                if (fr == null) {
                    status.setText(hasRates
                            ? "Hors ligne · derniers taux du " + prefs.getString("date", "?")
                            : "Pas de connexion — réessaie avec Actualiser");
                    return;
                }
                rates[1] = fr[0]; rates[2] = fr[1]; hasRates = true;
                prefs.edit().putFloat("vnd", (float) fr[0]).putFloat("thb", (float) fr[1])
                        .putString("date", fd).apply();
                showStatus(fd, false);
                recompute();
            });
        });
    }

    private static String frenchDate(String iso) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(iso);
            return new SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).format(d);
        } catch (Exception e) { return iso; }
    }

    private void showStatus(String date, boolean cached) {
        status.setText((cached ? "Taux enregistrés du " : "Taux du ") + date
                + "\n1 € = " + format(rates[1], 0) + " ₫ · " + format(rates[2], 2) + " ฿");
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = br.readLine()) != null) sb.append(l);
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }
}
