package com.dzalmusicka.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.widget.RemoteViews;

/** Widget layar utama: judul lagu, artis, dan kontrol prev/play-pause/next. */
public class MusicWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_music);
        SharedPreferences p = context.getSharedPreferences("dzalmusicka", Context.MODE_PRIVATE);
        String title = p.getString("widget_title", "dzalmusicka ♥");
        String artist = p.getString("widget_artist", "Ketuk untuk membuka");
        boolean playing = p.getBoolean("widget_playing", false);
        views.setTextViewText(R.id.widget_title, title);
        views.setTextViewText(R.id.widget_artist, artist);
        views.setImageViewResource(R.id.widget_play,
                playing ? R.drawable.ic_pause : R.drawable.ic_play);

        Intent open = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        views.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(context, 10, open, pendingFlags()));
        views.setOnClickPendingIntent(R.id.widget_prev,
                serviceIntent(context, MusicService.ACTION_PREV, 11));
        views.setOnClickPendingIntent(R.id.widget_play,
                serviceIntent(context, MusicService.ACTION_TOGGLE, 12));
        views.setOnClickPendingIntent(R.id.widget_next,
                serviceIntent(context, MusicService.ACTION_NEXT, 13));
        return views;
    }

    private static PendingIntent serviceIntent(Context context, String action, int code) {
        Intent i = new Intent(context, MusicService.class).setAction(action);
        return PendingIntent.getService(context, code, i, pendingFlags());
    }

    private static int pendingFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return flags;
    }
}
