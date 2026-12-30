package com.ss.android.ugc.aweme.splash;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;

public class SplashActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout all = new LinearLayout(this); all.setOrientation(LinearLayout.VERTICAL); all.setFitsSystemWindows(true);
        TextView v = new TextView(this); v.setText("KARTA GŁÓWNA\n(przewijaj bez końca)"); v.setGravity(Gravity.CENTER); v.setTextColor(-1); v.setBackgroundColor(0xFF880088);
        all.addView(v, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout nav = new LinearLayout(this);
        for (String s : new String[]{"Główna", "Znajomi", "Skrzynka", "Profil"}) { TextView t = new TextView(this); t.setText(s); t.setPadding(10, 40, 10, 40); t.setGravity(Gravity.CENTER); nav.addView(t, new LinearLayout.LayoutParams(0, -2, 1)); }
        all.addView(nav); setContentView(all);
    }
}
