package com.trydent.launchertweaks;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Bundle;

import java.util.List;

public class TestActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Bitmap image = BitmapFactory.decodeFile(getFilesDir() + "/test.png");
        int split = getIntent().getIntExtra("split", 0); // where the second app of a pair begins
        List<Rect> apps = split == 0 ? null : List.of(new Rect(0, 0, split, image.getHeight()),
                new Rect(split, 0, image.getWidth(), image.getHeight()));
        new SelectDialog(this, image, apps, new Rect(300, 300, 900, 1000),
                getPackageName() + ".text").show();
    }
}
