package com.ss.android.ugc.aweme.im.sdk.chat;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;

public class ChatRoomActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setFitsSystemWindows(true);
        TextView t = new TextView(this); t.setText("Rozmowa ze znajomym"); t.setTextSize(24); l.addView(t);
        EditText e = new EditText(this); e.setHint("Wiadomość"); l.addView(e);
        setContentView(l);
    }
}
