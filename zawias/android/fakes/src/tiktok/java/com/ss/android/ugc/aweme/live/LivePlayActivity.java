package com.ss.android.ugc.aweme.live;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class LivePlayActivity extends Activity {
    @Override public void onCreate(Bundle b) { super.onCreate(b); TextView t = new TextView(this); t.setText("Transmisja na żywo"); t.setTextSize(40); t.setFitsSystemWindows(true); setContentView(t); }
}
