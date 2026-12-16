package com.dzalmusicka.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public final class YtDownloader {

    private static final String UA = "com.google.android.youtube/19.09.37 (Linux; U; Android 11) gzip";
    private YtDownloader() {}

    public interface Progress {
        void onProgress(int percent);
    }

    public static File downloadToCache(String url, File cacheDir, long expectedLen, Progress cb) throws Exception {
        File tmp = new File(cacheDir, "yt_" + System.currentTimeMillis() + ".bin");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Range", "bytes=0-");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);

        int code = conn.getResponseCode();
        if (code != 200 && code != 206) {
            conn.disconnect();
            throw new IOException("HTTP " + code);
        }

        long total = conn.getContentLengthLong();
        if (total <= 0) total = expectedLen;

        InputStream in = conn.getInputStream();
        FileOutputStream fos = new FileOutputStream(tmp);

        byte[] buf = new byte[16 * 1024];
        long read = 0;
        int last = -1;
        int n;

        while ((n = in.read(buf)) > 0) {
            fos.write(buf, 0, n);
            read += n;
            if (total > 0) {
                int p = (int) ((read * 100) / total);
                if (p != last) {
                    last = p;
                    if (cb != null) cb.onProgress(p);
                }
            }
        }

        fos.flush();
        fos.close();
        in.close();
        conn.disconnect();
        return tmp;
    }

    public static void saveAudio(Context ctx, File source, String displayName, String ext) throws Exception {
        String mime;
        if (ext.equals(".webm")) mime = "audio/webm";
        else if (ext.equals(".opus")) mime = "audio/opus";
        else mime = "audio/mp4";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver res = ctx.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, displayName);
            v.put(MediaStore.Audio.Media.TITLE, displayName);
            v.put(MediaStore.Audio.Media.MIME_TYPE, mime);
            v.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Dzalmusicka");
            v.put(MediaStore.Audio.Media.IS_PENDING, 1);

            Uri uri = res.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("MediaStore insert gagal");

            OutputStream os = res.openOutputStream(uri);
            if (os == null) throw new IOException("OutputStream null");
            copy(source, os);

            ContentValues done = new ContentValues();
            done.put(MediaStore.Audio.Media.IS_PENDING, 0);
            res.update(uri, done, null, null);
        } else {
            File dir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "Dzalmusicka");
            if (!dir.exists()) dir.mkdirs();

            File dst = new File(dir, displayName);
            copy(source, new FileOutputStream(dst));
            MediaScannerConnection.scanFile(ctx, new String[]{dst.getAbsolutePath()}, new String[]{mime}, null);
        }
    }

    private static void copy(File src, OutputStream os) throws Exception {
        InputStream in = new FileInputStream(src);
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        in.close();
        os.flush();
        os.close();
    }
}
