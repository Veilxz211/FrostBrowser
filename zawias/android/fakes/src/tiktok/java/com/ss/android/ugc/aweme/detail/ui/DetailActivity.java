package com.ss.android.ugc.aweme.detail.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class DetailActivity extends Activity {
    @Override public void onCreate(Bundle b) { super.onCreate(b); TextView t = new TextView(this); t.setText("Film z wyników"); t.setTextSize(40); t.setFitsSystemWindows(true); setContentView(t); }
}
