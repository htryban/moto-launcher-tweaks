package com.trydent.launchertweaks;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Environment;
import android.os.Process;
import android.provider.MediaStore.Files.FileColumns;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The files of the last 30 days for the dock's "Recent files" panel. The launcher has no access to files; this app has
 * it once the user turns on "All files access". Only the launcher may call, and nothing is stored or changed.
 */
public class FilesProvider extends ContentProvider {
    static final int IMAGES = 0, DOCUMENTS = 1, OTHER = 2;
    private static final int LIMIT = 200;
    private static final long MONTH = 30L * 24 * 3600;
    private static final String[] DOCUMENT_TYPES = {"pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
            "txt", "md", "csv", "rtf", "epub", "json", "xml", "html", "log", "key", "pages", "numbers", "dwg", "dxf", "psd", "ai",
            "zip", "rar", "7z", "jar", "tar", "gz"};
    private static final String[] IMAGE_TYPES = {"svg", "dng"};

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != Process.myUid() && !Hook.LAUNCHER.equals(getCallingPackage())) {
            throw new SecurityException("launcher only");
        }
        long caller = Binder.clearCallingIdentity();
        try {
            switch (method) {
                case "list": return list(extras.getInt("kind"));
                case "thumb": return thumb(media(arg), extras.getInt("w"), extras.getInt("h"));
                case "grant":
                    getContext().grantUriPermission(Hook.LAUNCHER, media(arg), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    return new Bundle();
                default: return null;
            }
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
    }

    private static Uri media(String text) {
        Uri u = Uri.parse(text);
        if (!ContentResolver.SCHEME_CONTENT.equals(u.getScheme()) || !MediaStore.AUTHORITY.equals(u.getAuthority())) {
            throw new IllegalArgumentException("not a media file");
        }
        return u;
    }

    private Bundle list(int kind) {
        Bundle out = new Bundle();
        out.putBoolean("allowed", Environment.isExternalStorageManager());
        if (!Environment.isExternalStorageManager()) return out;
        String type = FileColumns.MEDIA_TYPE, which;
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(System.currentTimeMillis() / 1000 - MONTH));
        if (kind == IMAGES) which = type + "=1 OR " + endings(IMAGE_TYPES, args);
        else if (kind == DOCUMENTS) which = endings(DOCUMENT_TYPES, args);
        else which = type + " IN (2,3) OR " + endings(new String[] {"apk", "apks", "xapk"}, args);
        Bundle query = new Bundle();
        query.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, FileColumns.SIZE + ">0 AND " + FileColumns.DATE_MODIFIED
                + ">? AND " + FileColumns.DATA + " NOT LIKE '%/.%' AND (" + which + ")");
        query.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args.toArray(new String[0]));
        query.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, FileColumns.DATE_MODIFIED + " DESC");
        query.putInt(ContentResolver.QUERY_ARG_LIMIT, LIMIT);
        ArrayList<String> uris = new ArrayList<>(), names = new ArrayList<>(), types = new ArrayList<>();
        List<Long> dates = new ArrayList<>(), lengths = new ArrayList<>();
        String[] columns = {FileColumns._ID, FileColumns.DISPLAY_NAME, FileColumns.MIME_TYPE, FileColumns.DATE_MODIFIED,
                FileColumns.DURATION, type};
        try (Cursor c = getContext().getContentResolver().query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, query, null)) {
            while (c != null && c.moveToNext()) {
                int t = c.getInt(5);
                Uri base = t == 1 ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        : t == 2 ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        : t == 3 ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
                uris.add(ContentUris.withAppendedId(base, c.getLong(0)).toString());
                names.add(c.getString(1));
                types.add(c.getString(2) == null ? "application/octet-stream" : c.getString(2));
                dates.add(c.getLong(3) * 1000);
                lengths.add(t == 3 ? c.getLong(4) : 0L);
            }
        }
        out.putStringArrayList("uris", uris);
        out.putStringArrayList("names", names);
        out.putStringArrayList("types", types);
        out.putLongArray("dates", dates.stream().mapToLong(l -> l).toArray());
        out.putLongArray("lengths", lengths.stream().mapToLong(l -> l).toArray());
        return out;
    }

    private static String endings(String[] endings, List<String> args) {
        StringBuilder s = new StringBuilder("(");
        for (String e : endings) {
            if (s.length() > 1) s.append(" OR ");
            s.append(FileColumns.DISPLAY_NAME).append(" LIKE ?");
            args.add("%." + e);
        }
        return s.append(')').toString();
    }

    private Bundle thumb(Uri uri, int w, int h) {
        Bundle out = new Bundle();
        try {
            Bitmap b = getContext().getContentResolver().loadThumbnail(uri, new Size(w, h), null);
            out.putParcelable("image", b);
        } catch (IOException | RuntimeException e) {
            Log.d(Hook.TAG, "no thumbnail: " + e.getClass().getSimpleName());
        }
        return out;
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
