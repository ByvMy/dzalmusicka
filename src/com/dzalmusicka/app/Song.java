package com.dzalmusicka.app;

import android.content.ContentUris;
import android.net.Uri;
import android.provider.MediaStore;

/**
 * Satu lagu. Bisa berasal dari MediaStore (id >= 0) atau dari folder pilihan
 * pengguna lewat Storage Access Framework (uriString dokumen, id == -1).
 * key adalah identitas unik yang stabil untuk favorit/riwayat.
 */
public class Song {
    public final long id;
    public final String key;
    public final String uriString;
    public final String title;
    public final String artist;
    public final String album;
    public final long durationMs;
    public final String folder;    // relative path / nama folder asal
    public final long dateAdded;   // epoch detik (MediaStore) atau millis (SAF)

    public Song(long id, String title, String artist, String album, long durationMs) {
        this(id, null, title, artist, album, durationMs, "", 0);
    }

    public Song(long id, String uriString, String title, String artist, String album,
                long durationMs, String folder, long dateAdded) {
        this.id = id;
        this.uriString = uriString;
        this.key = uriString != null ? "doc:" + uriString : "ms:" + id;
        this.title = (title == null || title.trim().isEmpty()) ? "Tanpa judul" : title.trim();
        this.artist = (artist == null || artist.trim().isEmpty() || "<unknown>".equals(artist))
                ? "Artis tidak dikenal" : artist.trim();
        this.album = album == null ? "" : album;
        this.durationMs = durationMs;
        this.folder = folder == null ? "" : folder;
        this.dateAdded = dateAdded;
    }

    public boolean isDocument() {
        return uriString != null;
    }

    public Uri uri() {
        if (uriString != null) return Uri.parse(uriString);
        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
    }
}
