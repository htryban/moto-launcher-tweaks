package com.trydent.launchertweaks;

import android.app.Activity;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Bundle;

public class TestActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new SelectDialog(this, BitmapFactory.decodeFile(getFilesDir() + "/test.png"), new Rect(300, 300, 900, 1000),
                getPackageName() + ".text").show();
    }
}
