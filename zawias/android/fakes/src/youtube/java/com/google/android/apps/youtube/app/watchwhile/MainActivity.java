package com.google.android.apps.youtube.app.watchwhile;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Atrapa: karta główna z półką Shorts, zwykły film i odtwarzacz Shorts, wszystko w jednej aktywności jak w YouTubie. */
public class MainActivity extends Activity {
    private FrameLayout page;
    private boolean home = true;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout all = new LinearLayout(this); all.setOrientation(LinearLayout.VERTICAL); all.setFitsSystemWindows(true);
        page = new FrameLayout(this);
        all.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout nav = new LinearLayout(this);
        for (String s : new String[]{"Główna", "Shorts", "Subskrypcje"}) {
            Button t = new Button(this); t.setText(s);
            t.setOnClickListener(v -> { if (s.equals("Shorts")) shorts(); else home(); });
            nav.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        }
        all.addView(nav); setContentView(all); route(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { route(i); }
    private void route(Intent i) {
        String s = i.getStringExtra("strona");
        if ("shorts".equals(s)) shorts(); else if ("film".equals(s)) watch(); else home();
    }
    private TextView box(String s, int color, int h) {
        TextView t = new TextView(this); t.setText(s); t.setGravity(Gravity.CENTER); t.setBackgroundColor(color); t.setTextColor(Color.WHITE); t.setHeight(h); return t;
    }
    private void home() {
        home = true; page.removeAllViews();
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        TextView film = box("Długi film", 0xFF335577, 400); film.setOnClickListener(v -> watch()); l.addView(film);
        LinearLayout shelf = new LinearLayout(this);
        for (int k = 0; k < 3; k++) { TextView s = box("Short " + k, 0xFF775533, 420); s.setId(atrapa.R.id.reel_item_thumbnail); s.setOnClickListener(v -> shorts()); shelf.addView(s, new LinearLayout.LayoutParams(0, -2, 1)); }
        l.addView(shelf); page.addView(l);
    }
    private void watch() {
        home = false; page.removeAllViews(); TextView t = box("Odtwarzam długi film", 0xFF000000, 420); t.setId(atrapa.R.id.watch_player); page.addView(t, new FrameLayout.LayoutParams(-1, 420));
    }
    private void shorts() {
        home = false; page.removeAllViews();
        ScrollView r = new ScrollView(this); r.setId(atrapa.R.id.reel_recycler);
        TextView t = box("SHORTS\n(przewijaj)", 0xFFCC0000, 4000); r.addView(t); page.addView(r, new FrameLayout.LayoutParams(-1, -1));
    }
    @Override public void onBackPressed() { if (home) super.onBackPressed(); else home(); }
}
