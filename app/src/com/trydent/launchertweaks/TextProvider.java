package com.trydent.launchertweaks;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.concurrent.TimeUnit;

/**
 * Runs in this app's own process, so the recognizer and its native library stay out of the launcher.
 * call("read", image) returns a {@link TextMap} as a Bundle. Nothing is stored.
 */
public class TextProvider extends ContentProvider {
    private TextRecognizer recognizer;

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != Process.myUid() && !Hook.LAUNCHER.equals(getCallingPackage())) {
            throw new SecurityException("launcher only");
        }
        if (!"read".equals(method) || extras == null) return null;
        Bitmap image = extras.getParcelable("image", Bitmap.class);
        if (image == null) return null;
        try {
            Text text = Tasks.await(recognizer().process(InputImage.fromBitmap(image, 0)), 20, TimeUnit.SECONDS);
            return TextMap.from(text).toBundle();
        } catch (Exception e) {
            Log.w(Hook.TAG, "reading text failed", e);
            return null;
        } finally {
            if (Binder.getCallingUid() != Process.myUid()) image.recycle(); // the launcher sent a copy
        }
    }

    private synchronized TextRecognizer recognizer() {
        if (recognizer == null) recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        return recognizer;
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
