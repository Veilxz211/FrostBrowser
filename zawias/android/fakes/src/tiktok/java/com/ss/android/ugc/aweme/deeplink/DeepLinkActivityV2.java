package com.ss.android.ugc.aweme.deeplink;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import com.ss.android.ugc.aweme.search.pages.core.ui.activity.SearchResultActivity;
import com.ss.android.ugc.aweme.splash.SplashActivity;

/** Hasło „zepsute” udaje TikToka, który po aktualizacji przestał rozumieć link. */
public class DeepLinkActivityV2 extends Activity {
    @Override public void onCreate(Bundle b) { super.onCreate(b); go(getIntent()); }
    @Override protected void onNewIntent(Intent i) { go(i); }
    private void go(Intent i) {
        Uri u = i.getData(); String q = u == null ? null : u.getQueryParameter("keyword");
        if ("zepsute".equals(q)) startActivity(new Intent(this, SplashActivity.class));
        else getWindow().getDecorView().postDelayed(() -> startActivity(new Intent(this, SearchResultActivity.class).putExtra("q", q)), 700);
        getWindow().getDecorView().postDelayed(this::finish, 900);
    }
}
