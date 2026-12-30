package com.ss.android.ugc.aweme.search.pages.core.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import com.ss.android.ugc.aweme.detail.ui.DetailActivity;

public class SearchResultActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setFitsSystemWindows(true);
        EditText e = new EditText(this); String q = getIntent().getStringExtra("q"); e.setText(q == null ? "" : q); l.addView(e);
        Button f = new Button(this); f.setText("Wynik: film"); f.setOnClickListener(v -> startActivity(new Intent(this, DetailActivity.class))); l.addView(f);
        setContentView(l);
    }
}
