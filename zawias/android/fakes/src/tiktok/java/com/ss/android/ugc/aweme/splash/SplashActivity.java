package com.ss.android.ugc.aweme.splash;

import android.app.*;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.ss.android.ugc.aweme.im.sdk.chat.ChatRoomActivity;
import com.ss.android.ugc.aweme.search.pages.core.ui.activity.SearchResultActivity;

/** Zakładki u góry i pasek na dole mają stan „wybrane”, tak jak w prawdziwym TikToku. */
public class SplashActivity extends Activity {
    private final TextView[] top = new TextView[3], nav = new TextView[4];
    private LinearLayout tabs;
    private TextView page;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout all = new FrameLayout(this);
        page = new TextView(this); page.setGravity(Gravity.CENTER); page.setTextColor(-1); page.setTextSize(24);
        page.setOnClickListener(v -> { if (nav[2].isSelected()) startActivity(new Intent(this, ChatRoomActivity.class)); else page.append("\nDOTKNIĘTY"); });
        all.addView(page, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bars = new LinearLayout(this); bars.setOrientation(LinearLayout.VERTICAL); bars.setFitsSystemWindows(true);
        tabs = new LinearLayout(this);
        for (int i = 0; i < 3; i++) { int n = i; top[i] = text(new String[]{"Odkrywaj", "Obserwowani", "Dla Ciebie"}[i]); top[i].setOnClickListener(v -> pickTop(n)); tabs.addView(top[i], new LinearLayout.LayoutParams(0, dp(44), 1)); }
        TextView search = text("⌕"); search.setContentDescription("Szukaj"); search.setOnClickListener(v -> startActivity(new Intent(this, SearchResultActivity.class)));
        tabs.addView(search, new LinearLayout.LayoutParams(dp(48), dp(44)));
        bars.addView(tabs); bars.addView(new Space(this), new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout low = new LinearLayout(this); low.setBackgroundColor(0xFF000000);
        for (int i = 0; i < 4; i++) { int n = i; nav[i] = text(new String[]{"Strona główna", "Znajomi", "Skrzynka", "Profil"}[i]); nav[i].setOnClickListener(v -> pickNav(n)); low.addView(nav[i], new LinearLayout.LayoutParams(0, dp(49), 1)); }
        nav[2].setContentDescription("Skrzynka odbiorcza, 4 nieprzeczytane");
        bars.addView(low); all.addView(bars); setContentView(all);
        pickTop(2); pickNav(0);
        if (getIntent().getBooleanExtra("okienko", false)) new AlertDialog.Builder(this).setMessage("Włączyć powiadomienia?").setPositiveButton("Tak", null).show();
        if (getIntent().getBooleanExtra("panel", false)) page.postDelayed(this::panel, 9000);
    }

    /** Pełnoekranowe okno z treścią na dole, jak panele wysuwane w TikToku. */
    private void panel() {
        Dialog d = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        TextView t = text("PANEL: dotknij, żeby zamknąć"); t.setTextSize(20); t.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); t.setPadding(0, 0, 0, dp(200)); t.setOnClickListener(v -> d.dismiss());
        d.setContentView(t); d.show();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private TextView text(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(12); t.setTextColor(0xFFAAAAAA); t.setGravity(Gravity.CENTER); return t; }
    private void pickTop(int n) { for (int i = 0; i < 3; i++) mark(top[i], i == n); show(); }
    private void pickNav(int n) { for (int i = 0; i < 4; i++) mark(nav[i], i == n); tabs.setVisibility(n == 0 ? View.VISIBLE : View.INVISIBLE); show(); }
    private void mark(TextView t, boolean on) { t.setSelected(on); t.setTextColor(on ? -1 : 0xFFAAAAAA); }
    private void show() {
        String s = "";
        if (nav[0].isSelected()) for (TextView t : top) { if (t.isSelected()) s = "FILMY: " + t.getText(); }
        else for (TextView t : nav) if (t.isSelected()) s = "" + t.getText();
        page.setText(s); page.setBackgroundColor(nav[0].isSelected() ? 0xFF880088 : 0xFF333333);
    }
}
