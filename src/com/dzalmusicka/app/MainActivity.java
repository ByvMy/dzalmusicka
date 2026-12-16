package com.dzalmusicka.app;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.Size;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_AUDIO = 10;
    private static final int REQ_NOTIF = 11;
    private static final int REQ_TREE = 12;
    private static final int WARM_WHITE = 0xFFFFF7F0;
    private static final int MUTED = 0xD9FFE3EC;
    private static final int[] BGS = {R.drawable.bg1, R.drawable.bg2, R.drawable.bg3};

    // Tema: nama, aksen, aksen dalam, overlay atas, overlay bawah, dasar
    private static final String[] THEME_NAMES =
            {"Rose Calm", "Teal Night", "Lavender Dream", "Sunset Love"};
    private static final int[][] THEMES = {
            {0xFFF48FB1, 0xFFEC407A, 0x07303E, 0x140B24, 0xFF0B2233},
            {0xFF4DD0E1, 0xFF00838F, 0x04252E, 0x06181F, 0xFF06222B},
            {0xFFCE93D8, 0xFFAB47BC, 0x2A1440, 0x170B2E, 0xFF1D1033},
            {0xFFFFAB91, 0xFFF06292, 0x3E1A2E, 0x24101F, 0xFF2B1420},
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Song> mediaSongs = new ArrayList<Song>();
    private final List<Song> allSongs = new ArrayList<Song>();
    private final List<Song> displayed = new ArrayList<Song>();
    private final Set<String> favorites = new HashSet<String>();
    private final LruCache<String, Bitmap> artCache = new LruCache<String, Bitmap>(64);

    private SharedPreferences prefs;
    private int accent = THEMES[0][0];
    private int accentDeep = THEMES[0][1];
    private int overlayTop = THEMES[0][2];
    private int overlayBottom = THEMES[0][3];

    private MusicService service;
    private boolean bound = false;
    private SongAdapter adapter;
    private ImageView bgA, bgB;
    private View overlayView;
    private HeartsView heartsView;
    private boolean bgAFront = true;
    private int bgIndex = 0;
    private EditText searchBox;
    private TextView countText, emptyText, folderLabel;
    private TextView[] filterChips = new TextView[4];
    private LinearLayout emptyBox;
    private TextView nowTitle, nowArtist, timeNow, timeTotal, repeatBadge;
    private ImageButton playBtn, favBtn, shuffleBtn, repeatBtn;
    private SeekBar seekBar;
    private boolean seeking = false;
    private int filterMode = 0; // 0 semua, 1 favorit, 2 terbaru, 3 sering diputar
    private String lastSongKey = null;
    private boolean songsLoaded = false;
    private boolean loading = false;

    // Layar Sedang Diputar
    private FrameLayout npRoot;
    private ImageView npBg;
    private View npOverlay;
    private DiscView discView;
    private BarsView barsView;
    private BurstView burstView;
    private TextView npTitle, npArtist, npTimeNow, npTimeTotal, npSpeed;
    private ImageButton npPlay, npFav, npShuffle, npRepeat;
    private SeekBar npSeek;
    private boolean npSeeking = false;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((MusicService.LocalBinder) binder).getService();
            bound = true;
            service.setListener(new MusicService.Listener() {
                @Override public void onStateChanged() { handler.post(new Runnable() {
                    @Override public void run() { updatePlayerUi(); }
                }); }
            });
            service.applySoundSettings();
            updatePlayerUi();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
        }
    };

    private final Runnable bgRunnable = new Runnable() {
        @Override public void run() {
            advanceBackground();
            scheduleBackground();
        }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            if (service != null) {
                int dur = service.getDuration();
                int pos = service.getPosition();
                if (!seeking) {
                    if (dur > 0) {
                        seekBar.setMax(dur);
                        seekBar.setProgress(pos);
                        timeTotal.setText(formatTime(dur));
                    }
                    timeNow.setText(formatTime(pos));
                }
                if (npRoot != null && npRoot.getVisibility() == View.VISIBLE && !npSeeking) {
                    if (dur > 0) {
                        npSeek.setMax(dur);
                        npSeek.setProgress(pos);
                        npTimeTotal.setText(formatTime(dur));
                    }
                    npTimeNow.setText(formatTime(pos));
                }
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("dzalmusicka", MODE_PRIVATE);
        int theme = prefs.getInt("theme", 0);
        if (theme < 0 || theme >= THEMES.length) theme = 0;
        accent = THEMES[theme][0];
        accentDeep = THEMES[theme][1];
        overlayTop = THEMES[theme][2];
        overlayBottom = THEMES[theme][3];
        favorites.addAll(prefs.getStringSet("favorites", new HashSet<String>()));

        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(overlayBottom | 0xFF000000);
        w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        setContentView(buildUi());
        applyDisplaySettings();
        if (savedInstanceState == null) showSplash();
        bindService(new Intent(this, MusicService.class), connection, Context.BIND_AUTO_CREATE);
        scheduleBackground();
        handler.post(tickRunnable);
        loadSongs();
        // Tombol Cari YouTube (PANN)
try {
    android.view.ViewGroup root = findViewById(android.R.id.content);
    if (root != null) {
        float d = getResources().getDisplayMetrics().density;
        android.widget.ImageButton ytBtn = new android.widget.ImageButton(this);
        ytBtn.setImageResource(R.drawable.ic_search);
        ytBtn.setBackgroundColor(0xCC1E1E24);
        ytBtn.setContentDescription("Cari YouTube");
        ytBtn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                startActivity(new android.content.Intent(
                        MainActivity.this, YtSearchActivity.class));
            }
        });

        android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(
                        (int) (46 * d), (int) (46 * d));
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
        lp.setMargins((int) (8 * d), (int) (56 * d), (int) (12 * d), (int) (8 * d));

        root.addView(ytBtn, lp);
    }
} catch (Exception ignored) {}
    }


    @Override
    protected void onDestroy() {
        handler.removeCallbacks(bgRunnable);
        handler.removeCallbacks(tickRunnable);
        if (bound) {
            if (service != null) service.setListener(null);
            unbindService(connection);
            bound = false;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (npRoot != null && npRoot.getVisibility() == View.VISIBLE) {
            hideNowPlaying();
        } else {
            super.onBackPressed();
        }
    }

    private void scheduleBackground() {
        handler.removeCallbacks(bgRunnable);
        int sec = prefs.getInt("photo_interval_sec", 12);
        if (sec > 0) handler.postDelayed(bgRunnable, sec * 1000L);
    }

    // ---------- Pembantu UI ----------
    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp((int) radiusDp));
        return d;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private ImageButton iconButton(int res, int sizeDp, int padDp, int tint) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(res);
        b.setColorFilter(tint);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return b;
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private TextView chip(String label) {
        TextView t = text(label, 13, WARM_WHITE, true);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        return t;
    }

    private void styleChip(TextView t, boolean active) {
        t.setBackground(rounded(active ? accentDeep : 0x33FFFFFF, 20));
        t.setTextColor(active ? Color.WHITE : WARM_WHITE);
    }

    private TextView pillButton(String label, boolean filled) {
        TextView t = text(label, 14, filled ? Color.WHITE : WARM_WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(11), dp(18), dp(11));
        GradientDrawable bg = rounded(filled ? accentDeep : 0x33FFFFFF, 22);
        if (!filled) bg.setStroke(dp(1), 0x55FFFFFF);
        t.setBackground(bg);
        return t;
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(THEMES[prefs.getInt("theme", 0)][4]);

        bgA = new ImageView(this);
        bgA.setImageResource(BGS[0]);
        bgA.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgB = new ImageView(this);
        bgB.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgB.setAlpha(0f);
        root.addView(bgA, matchParent());
        root.addView(bgB, matchParent());

        overlayView = new View(this);
        root.addView(overlayView, matchParent());

        heartsView = new HeartsView(this);
        heartsView.setHeartColor(accent);
        root.addView(heartsView, matchParent());

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(18), dp(44), dp(18), dp(14));
        root.addView(main, matchParent());

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView heart = new ImageView(this);
        heart.setImageResource(R.drawable.ic_heart);
        heart.setColorFilter(accent);
        header.addView(heart, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, 0, 0);
        titles.addView(text("dzalmusicka", 30, WARM_WHITE, true));
        titles.addView(text("lagu-lagu kesayangan, untuk yang tersayang ♥", 13, MUTED, false));
        header.addView(titles, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageButton eqBtn = iconButton(R.drawable.ic_equalizer, 46, 11, WARM_WHITE);
        eqBtn.setBackground(rounded(0x33FFFFFF, 16));
        eqBtn.setContentDescription("Equalizer");
        eqBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showEqualizer(); }
        });
        header.addView(eqBtn);
        ImageButton settingsBtn = iconButton(R.drawable.ic_settings, 46, 11, WARM_WHITE);
        settingsBtn.setBackground(rounded(0x33FFFFFF, 16));
        settingsBtn.setContentDescription("Pengaturan");
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        setLp.leftMargin = dp(8);
        settingsBtn.setLayoutParams(setLp);
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSettings(); }
        });
        header.addView(settingsBtn);
        main.addView(header);

        // Pencarian
        searchBox = new EditText(this);
        searchBox.setHint("Cari lagu kesayanganmu…");
        searchBox.setHintTextColor(0x99FFE3EC);
        searchBox.setTextColor(WARM_WHITE);
        searchBox.setTextSize(15);
        searchBox.setSingleLine(true);
        searchBox.setBackground(rounded(0x33FFFFFF, 22));
        searchBox.setPadding(dp(18), dp(12), dp(18), dp(12));
        android.graphics.drawable.Drawable searchIcon =
                getResources().getDrawable(R.drawable.ic_search, null).mutate();
        searchIcon.setTint(MUTED);
        searchBox.setCompoundDrawablesWithIntrinsicBounds(searchIcon, null, null, null);
        searchBox.setCompoundDrawablePadding(dp(8));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(16);
        main.addView(searchBox, searchLp);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter(); }
            @Override public void afterTextChanged(Editable s) { }
        });

        // Chip filter
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, dp(12), 0, dp(4));
        String[] chipLabels = {"Semua lagu", "♥ Favorit", "Terbaru diputar", "Sering diputar"};
        for (int i = 0; i < chipLabels.length; i++) {
            final int mode = i;
            filterChips[i] = chip(chipLabels[i]);
            filterChips[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { filterMode = mode; applyFilter(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            chipRow.addView(filterChips[i], lp);
        }
        chipScroll.addView(chipRow);
        main.addView(chipScroll);
        updateChips();

        // Bar folder + jumlah + urutkan
        LinearLayout folderBar = new LinearLayout(this);
        folderBar.setOrientation(LinearLayout.HORIZONTAL);
        folderBar.setGravity(Gravity.CENTER_VERTICAL);
        folderBar.setPadding(0, dp(6), 0, dp(6));
        LinearLayout folderPill = new LinearLayout(this);
        folderPill.setOrientation(LinearLayout.HORIZONTAL);
        folderPill.setGravity(Gravity.CENTER_VERTICAL);
        folderPill.setBackground(rounded(0x33FFFFFF, 20));
        folderPill.setPadding(dp(14), dp(8), dp(14), dp(8));
        ImageView folderIcon = new ImageView(this);
        folderIcon.setImageResource(R.drawable.ic_folder);
        folderIcon.setColorFilter(accent);
        folderPill.addView(folderIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        folderLabel = text("Semua folder", 13, WARM_WHITE, true);
        folderLabel.setSingleLine(true);
        folderLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        folderLabel.setPadding(dp(8), 0, dp(4), 0);
        folderPill.addView(folderLabel);
        folderPill.addView(text("▾", 13, MUTED, true));
        folderPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFolderPicker(); }
        });
        folderBar.addView(folderPill, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        countText = text("", 12, MUTED, false);
        countText.setPadding(dp(10), 0, dp(10), 0);
        folderBar.addView(countText);
        TextView sortBtn = text("Urut ▾", 13, WARM_WHITE, true);
        sortBtn.setBackground(rounded(0x33FFFFFF, 20));
        sortBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSortPicker(); }
        });
        folderBar.addView(sortBtn);
        main.addView(folderBar);
        updateFolderLabel();

        // Keadaan kosong / izin
        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        emptyBox.setPadding(dp(24), dp(28), dp(24), dp(28));
        emptyBox.setBackground(rounded(0x2EFFFFFF, 24));
        emptyText = text("", 15, WARM_WHITE, false);
        emptyText.setGravity(Gravity.CENTER);
        emptyBox.addView(emptyText);
        TextView grantBtn = pillButton("Izinkan akses musik ♥", true);
        LinearLayout.LayoutParams grantLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        grantLp.topMargin = dp(16);
        emptyBox.addView(grantBtn, grantLp);
        grantBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestAudioPermission(); }
        });
        emptyBox.setTag(grantBtn);
        emptyBox.setVisibility(View.GONE);
        main.addView(emptyBox);

        // Daftar lagu
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, dp(4), 0, dp(10));
        adapter = new SongAdapter();
        list.setAdapter(adapter);
        main.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        main.addView(buildPlayerCard());

        npRoot = buildNowPlaying();
        npRoot.setVisibility(View.GONE);
        root.addView(npRoot, matchParent());
        return root;
    }

    private void updateChips() {
        for (int i = 0; i < filterChips.length; i++) {
            if (filterChips[i] != null) styleChip(filterChips[i], filterMode == i);
        }
    }

    private String folderMode() {
        return prefs.getString("folder_mode", "all");
    }

    private void updateFolderLabel() {
        if (folderLabel == null) return;
        String mode = folderMode();
        if ("saf".equals(mode)) {
            folderLabel.setText(prefs.getString("saf_label", "Folder pilihan"));
        } else if ("bucket".equals(mode)) {
            folderLabel.setText(prettyFolder(prefs.getString("folder_bucket", "")));
        } else {
            folderLabel.setText("Semua folder");
        }
    }

    private String prettyFolder(String path) {
        if (path == null || path.isEmpty()) return "Memori perangkat";
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    private View buildPlayerCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = rounded(0xB31E1030, 28);
        bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x66000000);
        card.setBackground(bg);
        card.setPadding(dp(18), dp(14), dp(18), dp(12));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        ImageView noteBadge = new ImageView(this);
        noteBadge.setImageResource(R.drawable.ic_heart);
        noteBadge.setColorFilter(accent);
        noteBadge.setBackground(rounded((accentDeep & 0x00FFFFFF) | 0x40000000, 16));
        noteBadge.setPadding(dp(11), dp(11), dp(11), dp(11));
        info.addView(noteBadge, new LinearLayout.LayoutParams(dp(50), dp(50)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(6), 0);
        nowTitle = text("Pilih lagu kesayanganmu ♥", 16, WARM_WHITE, true);
        nowTitle.setSingleLine(true);
        nowTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowArtist = text("dzalmusicka siap menemani", 13, MUTED, false);
        nowArtist.setSingleLine(true);
        nowArtist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(nowTitle);
        texts.addView(nowArtist);
        info.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView expand = new ImageView(this);
        expand.setImageResource(R.drawable.ic_expand);
        expand.setColorFilter(MUTED);
        info.addView(expand, new LinearLayout.LayoutParams(dp(24), dp(24)));
        favBtn = iconButton(R.drawable.ic_heart, 46, 11, 0x88FFE3EC);
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getCurrentSong() != null)
                    toggleFavorite(service.getCurrentSong());
            }
        });
        info.addView(favBtn);
        info.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showNowPlaying(); }
        });
        card.addView(info);

        seekBar = new SeekBar(this);
        seekBar.setMax(100);
        seekBar.getProgressDrawable().setTint(accentDeep);
        seekBar.getThumb().setTint(accent);
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seekLp.topMargin = dp(6);
        card.addView(seekBar, seekLp);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) timeNow.setText(formatTime(p));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                if (service != null) service.seekTo(sb.getProgress());
            }
        });

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        timeNow = text("0:00", 12, MUTED, false);
        timeTotal = text("0:00", 12, MUTED, false);
        timeTotal.setGravity(Gravity.END);
        times.addView(timeNow, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(timeTotal, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(times);

        card.addView(buildControls(false));
        return card;
    }

    /** Baris kontrol utama; dipakai kartu player (kecil) dan Sedang Diputar (besar). */
    private View buildControls(final boolean big) {
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(big ? 10 : 4), 0, 0);
        int side = big ? 56 : 48;
        int nav = big ? 64 : 54;
        int playSize = big ? 88 : 72;

        ImageButton shuffle = iconButton(R.drawable.ic_shuffle, side, 13, 0x99FFE3EC);
        shuffle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.setShuffle(!service.isShuffle());
                    Toast.makeText(MainActivity.this,
                            service.isShuffle() ? "Acak nyala ♥" : "Acak mati",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        ImageButton prev = iconButton(R.drawable.ic_prev, nav, 12, WARM_WHITE);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (service != null) service.prev(); }
        });

        FrameLayout playWrap = new FrameLayout(this);
        ImageButton play = new ImageButton(this);
        play.setImageResource(R.drawable.ic_play);
        play.setColorFilter(Color.WHITE);
        GradientDrawable playBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{accent, accentDeep});
        playBg.setShape(GradientDrawable.OVAL);
        play.setBackground(playBg);
        play.setPadding(dp(18), dp(18), dp(18), dp(18));
        play.setScaleType(ImageView.ScaleType.FIT_CENTER);
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onPlayButton(); }
        });
        playWrap.addView(play, new FrameLayout.LayoutParams(dp(playSize), dp(playSize)));
        ImageView miniHeart = new ImageView(this);
        miniHeart.setImageResource(R.drawable.ic_heart);
        miniHeart.setColorFilter(0xFFFFCDD2);
        FrameLayout.LayoutParams mhLp = new FrameLayout.LayoutParams(dp(20), dp(20));
        mhLp.gravity = Gravity.TOP | Gravity.END;
        playWrap.addView(miniHeart, mhLp);
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(
                dp(playSize + 4), dp(playSize + 4));
        playLp.leftMargin = dp(10);
        playLp.rightMargin = dp(10);

        ImageButton next = iconButton(R.drawable.ic_next, nav, 12, WARM_WHITE);
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (service != null) service.next(true); }
        });

        FrameLayout repeatWrap = new FrameLayout(this);
        ImageButton repeat = iconButton(R.drawable.ic_repeat, side, 13, accent);
        repeat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.cycleRepeat();
                    String msg = service.getRepeatMode() == MusicService.REPEAT_ALL
                            ? "Ulangi semua lagu ♥"
                            : service.getRepeatMode() == MusicService.REPEAT_ONE
                            ? "Ulangi lagu ini terus ♥" : "Pengulangan mati";
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
        repeatWrap.addView(repeat, new FrameLayout.LayoutParams(dp(side), dp(side)));
        TextView badge = text("", 11, Color.WHITE, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(accentDeep, 9));
        badge.setVisibility(View.GONE);
        FrameLayout.LayoutParams rbLp = new FrameLayout.LayoutParams(dp(18), dp(18));
        rbLp.gravity = Gravity.TOP | Gravity.END;
        repeatWrap.addView(badge, rbLp);

        controls.addView(shuffle);
        controls.addView(prev);
        controls.addView(playWrap, playLp);
        controls.addView(next);
        controls.addView(repeatWrap, new LinearLayout.LayoutParams(dp(side), dp(side)));

        if (big) {
            npShuffle = shuffle;
            npPlay = play;
            npRepeat = repeat;
        } else {
            shuffleBtn = shuffle;
            playBtn = play;
            repeatBtn = repeat;
            repeatBadge = badge;
        }
        return controls;
    }

    private void onPlayButton() {
        if (service == null) return;
        if (service.getCurrentSong() == null) {
            if (!displayed.isEmpty()) playAt(0);
            else Toast.makeText(this, "Belum ada lagu yang bisa diputar",
                    Toast.LENGTH_SHORT).show();
        } else {
            startService(new Intent(this, MusicService.class));
            service.toggle();
        }
    }

    // ---------- Layar Sedang Diputar ----------
    private FrameLayout buildNowPlaying() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF140B24);
        npBg = new ImageView(this);
        npBg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        npBg.setImageResource(BGS[0]);
        root.addView(npBg, matchParent());
        npOverlay = new View(this);
        root.addView(npOverlay, matchParent());

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(22), dp(44), dp(22), dp(20));
        root.addView(main, matchParent());

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton close = iconButton(R.drawable.ic_close, 46, 11, WARM_WHITE);
        close.setBackground(rounded(0x33FFFFFF, 16));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideNowPlaying(); }
        });
        top.addView(close);
        TextView label = text("Sedang Diputar ♥", 14, MUTED, true);
        label.setGravity(Gravity.CENTER);
        top.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        npFav = iconButton(R.drawable.ic_heart, 46, 11, 0x88FFE3EC);
        npFav.setBackground(rounded(0x33FFFFFF, 16));
        npFav.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getCurrentSong() != null)
                    toggleFavorite(service.getCurrentSong());
            }
        });
        top.addView(npFav);
        main.addView(top);

        discView = new DiscView(this);
        discView.setColors(accent, accentDeep);
        LinearLayout.LayoutParams discLp = new LinearLayout.LayoutParams(dp(272), dp(272));
        discLp.gravity = Gravity.CENTER_HORIZONTAL;
        discLp.topMargin = dp(18);
        main.addView(discView, discLp);

        barsView = new BarsView(this);
        barsView.setColor(accent);
        LinearLayout.LayoutParams barsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        barsLp.topMargin = dp(14);
        barsLp.leftMargin = dp(10);
        barsLp.rightMargin = dp(10);
        main.addView(barsView, barsLp);

        npTitle = text("Pilih lagu kesayanganmu ♥", 22, WARM_WHITE, true);
        npTitle.setGravity(Gravity.CENTER);
        npTitle.setSingleLine(true);
        npTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(14);
        main.addView(npTitle, titleLp);
        npArtist = text("dzalmusicka", 15, MUTED, false);
        npArtist.setGravity(Gravity.CENTER);
        npArtist.setSingleLine(true);
        npArtist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        main.addView(npArtist);

        npSeek = new SeekBar(this);
        npSeek.setMax(100);
        npSeek.getProgressDrawable().setTint(accentDeep);
        npSeek.getThumb().setTint(accent);
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seekLp.topMargin = dp(12);
        main.addView(npSeek, seekLp);
        npSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) npTimeNow.setText(formatTime(p));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { npSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                npSeeking = false;
                if (service != null) service.seekTo(sb.getProgress());
            }
        });
        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        npTimeNow = text("0:00", 12, MUTED, false);
        npTimeTotal = text("0:00", 12, MUTED, false);
        npTimeTotal.setGravity(Gravity.END);
        times.addView(npTimeNow, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(npTimeTotal, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        main.addView(times);

        main.addView(buildControls(true));

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quick.setGravity(Gravity.CENTER);
        quick.setPadding(0, dp(14), 0, 0);
        npSpeed = pillButton("Kecepatan 1.00x", false);
        npSpeed.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleSpeed(); }
        });
        quick.addView(npSpeed);
        TextView eqQuick = pillButton("Equalizer", false);
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eqLp.leftMargin = dp(10);
        quick.addView(eqQuick, eqLp);
        eqQuick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showEqualizer(); }
        });
        main.addView(quick);
        main.addView(text("Geser untuk ganti lagu • ketuk dua kali untuk hati ♥",
                12, MUTED, false), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) {{
            topMargin = dp(12);
        }});

        burstView = new BurstView(this);
        burstView.setColor(accent);
        root.addView(burstView, matchParent());

        final GestureDetector gestures = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(MotionEvent e) { return true; }
                    @Override public boolean onDoubleTap(MotionEvent e) {
                        burstView.burst(e.getX(), e.getY());
                        return true;
                    }
                    @Override public boolean onFling(MotionEvent e1, MotionEvent e2,
                                                     float vx, float vy) {
                        if (e1 == null || e2 == null || service == null) return false;
                        float dx = e2.getX() - e1.getX();
                        if (Math.abs(dx) > dp(70) && Math.abs(vx) > 500) {
                            if (dx < 0) service.next(true); else service.prev();
                            return true;
                        }
                        return false;
                    }
                });
        View.OnTouchListener touch = new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                return gestures.onTouchEvent(e);
            }
        };
        discView.setOnTouchListener(touch);
        npBg.setOnTouchListener(touch);
        main.setOnTouchListener(touch);
        return root;
    }

    private void showNowPlaying() {
        npBg.setImageResource(BGS[bgIndex]);
        npRoot.setAlpha(0f);
        npRoot.setVisibility(View.VISIBLE);
        npRoot.animate().alpha(1f).setDuration(280).start();
        updatePlayerUi();
    }

    private void hideNowPlaying() {
        npRoot.animate().alpha(0f).setDuration(220).withEndAction(new Runnable() {
            @Override public void run() { npRoot.setVisibility(View.GONE); }
        }).start();
    }

    private void cycleSpeed() {
        if (service == null) return;
        float[] steps = {0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f};
        float cur = service.getSpeed();
        float nextSpeed = steps[0];
        for (float s : steps) {
            if (s > cur + 0.01f) { nextSpeed = s; break; }
        }
        service.setSpeed(nextSpeed);
        Toast.makeText(this, "Kecepatan " + formatSpeed(nextSpeed), Toast.LENGTH_SHORT).show();
    }

    private String formatSpeed(float s) {
        return String.format(Locale.getDefault(), "%.2fx", s);
    }

    // ---------- Splash, latar, tampilan ----------
    private void showSplash() {
        final FrameLayout splash = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{overlayTop | 0xFF000000, overlayBottom | 0xFF000000});
        splash.setBackground(bg);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        ImageView heart = new ImageView(this);
        heart.setImageResource(R.drawable.ic_heart);
        heart.setColorFilter(accent);
        LinearLayout.LayoutParams heartLp = new LinearLayout.LayoutParams(dp(96), dp(96));
        heartLp.gravity = Gravity.CENTER_HORIZONTAL;
        center.addView(heart, heartLp);
        TextView name = text("dzalmusicka", 34, WARM_WHITE, true);
        name.setGravity(Gravity.CENTER);
        center.addView(name);
        TextView sub = text("untuk yang tersayang ♥", 14, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        center.addView(sub);
        FrameLayout.LayoutParams centerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        centerLp.gravity = Gravity.CENTER;
        splash.addView(center, centerLp);
        final ViewGroup root = (ViewGroup) findViewById(android.R.id.content);
        root.addView(splash, matchParent());
        heart.setScaleX(0.6f);
        heart.setScaleY(0.6f);
        heart.animate().scaleX(1.15f).scaleY(1.15f).setDuration(450)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        heart.animate().scaleX(1f).scaleY(1f).setDuration(300).start();
                    }
                }).start();
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                splash.animate().alpha(0f).setDuration(420).withEndAction(new Runnable() {
                    @Override public void run() { root.removeView(splash); }
                }).start();
            }
        }, 1050);
    }

    private void applyDisplaySettings() {
        int dark = prefs.getInt("bg_dark", 55);
        float scale = 0.35f + (dark / 100f) * 0.95f;
        int[] alphas = {0x8C, 0x2E, 0x73, 0xE6};
        int[] colors = new int[4];
        int[] bases = {overlayTop, overlayBottom, overlayBottom, overlayBottom};
        for (int i = 0; i < 4; i++) {
            int a = Math.min(255, Math.round(alphas[i] * scale));
            colors[i] = (a << 24) | bases[i];
        }
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, colors);
        if (overlayView != null) overlayView.setBackground(grad);
        if (npOverlay != null) {
            int[] npColors = new int[4];
            for (int i = 0; i < 4; i++) {
                int a = Math.min(255, Math.round(alphas[i] * Math.max(scale, 0.75f)));
                npColors[i] = (a << 24) | bases[i];
            }
            npOverlay.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, npColors));
        }
        if (heartsView != null) heartsView.setDensityLevel(prefs.getInt("hearts_level", 2));
        int blur = prefs.getInt("bg_blur", 0);
        if (Build.VERSION.SDK_INT >= 31) {
            RenderEffect effect = blur > 0
                    ? RenderEffect.createBlurEffect(dp(blur), dp(blur), Shader.TileMode.CLAMP)
                    : null;
            if (bgA != null) bgA.setRenderEffect(effect);
            if (bgB != null) bgB.setRenderEffect(effect);
            if (npBg != null) npBg.setRenderEffect(effect);
        }
    }

    private void advanceBackground() {
        bgIndex = (bgIndex + 1) % BGS.length;
        final ImageView front = bgAFront ? bgA : bgB;
        final ImageView back = bgAFront ? bgB : bgA;
        back.setImageResource(BGS[bgIndex]);
        back.setAlpha(0f);
        back.animate().alpha(1f).setDuration(1600).start();
        front.animate().alpha(0f).setDuration(1600).start();
        bgAFront = !bgAFront;
        if (npRoot != null && npRoot.getVisibility() == View.VISIBLE) {
            npBg.setImageResource(BGS[bgIndex]);
        }
    }

    // ---------- Izin ----------
    private String audioPermission() {
        return Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private boolean hasAudioPermission() {
        return checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        requestPermissions(new String[]{audioPermission()}, REQ_AUDIO);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_AUDIO) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                loadSongs();
            } else if (!"saf".equals(folderMode())) {
                showPermissionState(true);
            }
        }
    }

    private void maybeRequestNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private void showPermissionState(boolean denied) {
        emptyText.setText(denied
                ? "Izin musik belum diberikan, jadi daftar lagunya belum bisa tampil.\n\n"
                + "Ketuk tombol di bawah untuk mencoba lagi, aktifkan lewat "
                + "Pengaturan > Aplikasi > dzalmusicka > Izin, atau pilih folder "
                + "sendiri lewat tombol folder di atas ♥"
                : "dzalmusicka perlu izin membaca musik di perangkatmu "
                + "supaya lagu-lagumu bisa muncul di sini ♥\n\n"
                + "Tenang, aplikasinya offline dan tidak mengirim apa pun ke internet. "
                + "Atau pilih satu folder saja lewat tombol folder di atas.");
        emptyBox.setVisibility(View.VISIBLE);
        ((View) emptyBox.getTag()).setVisibility(View.VISIBLE);
        countText.setText("");
    }

    // ---------- Memuat lagu ----------
    private void loadSongs() {
        if (loading) return;
        loading = true;
        updateFolderLabel();
        final String mode = folderMode();
        if (!"saf".equals(mode) && !hasAudioPermission()) {
            loading = false;
            songsLoaded = false;
            showPermissionState(false);
            return;
        }
        emptyBox.setVisibility(View.GONE);
        countText.setText("Memuat lagu…");
        new Thread(new Runnable() {
            @Override public void run() {
                List<Song> media = new ArrayList<Song>();
                if (hasAudioPermission()) {
                    media = querySongs(true);
                    if (media.isEmpty()) media = querySongs(false);
                }
                List<Song> result;
                String error = null;
                if ("saf".equals(mode)) {
                    try {
                        result = scanSafFolder();
                    } catch (SecurityException e) {
                        result = new ArrayList<Song>();
                        error = "Izin folder pilihanmu sudah tidak berlaku. "
                                + "Pilih lagi foldernya lewat tombol folder di atas ya ♥";
                    } catch (Exception e) {
                        result = new ArrayList<Song>();
                        error = "Folder pilihanmu tidak bisa dibaca. "
                                + "Coba pilih folder lain lewat tombol folder di atas ♥";
                    }
                } else if ("bucket".equals(mode)) {
                    String bucket = prefs.getString("folder_bucket", "");
                    result = new ArrayList<Song>();
                    for (Song s : media) if (s.folder.equals(bucket)) result.add(s);
                } else {
                    result = media;
                }
                final List<Song> finalMedia = media;
                final List<Song> finalResult = result;
                final String finalError = error;
                handler.post(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        mediaSongs.clear();
                        mediaSongs.addAll(finalMedia);
                        allSongs.clear();
                        allSongs.addAll(finalResult);
                        songsLoaded = true;
                        if (finalError != null) {
                            emptyText.setText(finalError);
                            emptyBox.setVisibility(View.VISIBLE);
                            ((View) emptyBox.getTag()).setVisibility(View.GONE);
                            countText.setText("0 lagu");
                            displayed.clear();
                            adapter.notifyDataSetChanged();
                        } else {
                            applyFilter();
                        }
                    }
                });
            }
        }).start();
    }

    private List<Song> querySongs(boolean filterShort) {
        List<Song> out = new ArrayList<Song>();
        Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        List<String> proj = new ArrayList<String>();
        proj.add(MediaStore.Audio.Media._ID);
        proj.add(MediaStore.Audio.Media.TITLE);
        proj.add(MediaStore.Audio.Media.ARTIST);
        proj.add(MediaStore.Audio.Media.ALBUM);
        proj.add(MediaStore.Audio.Media.DURATION);
        proj.add(MediaStore.Audio.Media.DATE_ADDED);
        if (Build.VERSION.SDK_INT >= 29) proj.add(MediaStore.Audio.Media.RELATIVE_PATH);
        else proj.add(MediaStore.Audio.Media.DATA);
        String selection = MediaStore.Audio.Media.IS_MUSIC + " != 0"
                + (filterShort ? " AND " + MediaStore.Audio.Media.DURATION + " >= 10000" : "");
        Cursor c = null;
        try {
            c = getContentResolver().query(uri,
                    proj.toArray(new String[proj.size()]), selection, null,
                    MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC");
            if (c != null) {
                int idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                int artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                int albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM);
                int durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                int dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED);
                int pathCol = c.getColumnIndex(Build.VERSION.SDK_INT >= 29
                        ? MediaStore.Audio.Media.RELATIVE_PATH
                        : MediaStore.Audio.Media.DATA);
                while (c.moveToNext()) {
                    String folder = "";
                    if (pathCol >= 0) {
                        String p = c.getString(pathCol);
                        if (p != null) {
                            if (Build.VERSION.SDK_INT >= 29) {
                                folder = p;
                            } else {
                                int slash = p.lastIndexOf('/');
                                folder = slash > 0 ? p.substring(0, slash + 1) : "";
                            }
                        }
                    }
                    out.add(new Song(c.getLong(idCol), null, c.getString(titleCol),
                            c.getString(artistCol), c.getString(albumCol),
                            c.getLong(durCol), folder, c.getLong(dateCol)));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    // ---------- Folder pilihan bebas (SAF) ----------
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_TREE && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            Uri treeUri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
            String label = treeLabel(treeUri);
            prefs.edit()
                    .putString("folder_mode", "saf")
                    .putString("saf_tree_uri", treeUri.toString())
                    .putString("saf_label", label)
                    .apply();
            Toast.makeText(this, "Folder dipilih: " + label + " ♥", Toast.LENGTH_SHORT).show();
            loadSongs();
        }
    }

    private String treeLabel(Uri treeUri) {
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            Cursor c = getContentResolver().query(docUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst() && c.getString(0) != null) return c.getString(0);
                } finally { c.close(); }
            }
        } catch (Exception ignored) { }
        String seg = treeUri.getLastPathSegment();
        return seg == null ? "Folder pilihan" : prettyFolder(seg.replace(':', '/'));
    }

    private static final Set<String> AUDIO_EXT = new HashSet<String>();
    static {
        String[] exts = {"mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "wma",
                "amr", "3gp", "mp4", "mid", "midi", "aiff", "ape", "dsf"};
        for (String e : exts) AUDIO_EXT.add(e);
    }

    private List<Song> scanSafFolder() {
        String treeStr = prefs.getString("saf_tree_uri", null);
        List<Song> out = new ArrayList<Song>();
        if (treeStr == null) return out;
        Uri treeUri = Uri.parse(treeStr);
        Map<String, String[]> cache = loadSafCache();
        boolean cacheDirty = false;
        List<String[]> stack = new ArrayList<String[]>();
        // {documentId, namaFolder}
        stack.add(new String[]{DocumentsContract.getTreeDocumentId(treeUri),
                prefs.getString("saf_label", "Folder pilihan")});
        int depthGuard = 0;
        while (!stack.isEmpty() && out.size() < 3000 && depthGuard < 400) {
            depthGuard++;
            String[] current = stack.remove(stack.size() - 1);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                    treeUri, current[0]);
            Cursor c = null;
            try {
                c = getContentResolver().query(childrenUri, new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null);
                if (c == null) continue;
                while (c.moveToNext() && out.size() < 3000) {
                    String docId = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    long modified = c.isNull(3) ? 0 : c.getLong(3);
                    if (docId == null || name == null) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        stack.add(new String[]{docId, name});
                        continue;
                    }
                    if (!isAudioFile(name, mime)) continue;
                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    String uriStr = docUri.toString();
                    String[] meta = cache.get(uriStr);
                    if (meta == null || !String.valueOf(modified).equals(meta[0])) {
                        meta = readMetadata(docUri, name, modified);
                        cache.put(uriStr, meta);
                        cacheDirty = true;
                    }
                    long dur = 0;
                    try { dur = Long.parseLong(meta[4]); } catch (Exception ignored) { }
                    out.add(new Song(-1, uriStr, meta[1], meta[2], meta[3], dur,
                            current[1], modified));
                    if (out.size() % 50 == 0) {
                        final int n = out.size();
                        handler.post(new Runnable() {
                            @Override public void run() {
                                countText.setText("Memindai folder… " + n + " lagu");
                            }
                        });
                    }
                }
            } finally {
                if (c != null) c.close();
            }
        }
        if (cacheDirty) saveSafCache(cache);
        Collections.sort(out, new Comparator<Song>() {
            @Override public int compare(Song a, Song b) {
                return a.title.compareToIgnoreCase(b.title);
            }
        });
        return out;
    }

    private boolean isAudioFile(String name, String mime) {
        if (mime != null && mime.startsWith("audio/")) return true;
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        return AUDIO_EXT.contains(name.substring(dot + 1).toLowerCase(Locale.getDefault()));
    }

    private String[] readMetadata(Uri uri, String fileName, long modified) {
        String title = fileName;
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) title = fileName.substring(0, dot);
        String artist = null, album = "", duration = "0";
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            String t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (t != null && !t.trim().isEmpty()) title = t;
            artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String al = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            if (al != null) album = al;
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) duration = d;
        } catch (Exception ignored) {
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
        return new String[]{String.valueOf(modified), clean(title),
                clean(artist == null ? "" : artist), clean(album), duration};
    }

    private String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private File safCacheFile() {
        return new File(getFilesDir(), "saf_cache.tsv");
    }

    private Map<String, String[]> loadSafCache() {
        Map<String, String[]> map = new HashMap<String, String[]>();
        File f = safCacheFile();
        if (!f.exists()) return map;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(f));
            String line;
            while ((line = br.readLine()) != null) {
                String[] parts = line.split("\t", -1);
                if (parts.length == 6) {
                    map.put(parts[0], new String[]{parts[1], parts[2], parts[3],
                            parts[4], parts[5]});
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (br != null) try { br.close(); } catch (Exception ignored) { }
        }
        return map;
    }

    private void saveSafCache(Map<String, String[]> cache) {
        BufferedWriter bw = null;
        try {
            bw = new BufferedWriter(new FileWriter(safCacheFile()));
            for (Map.Entry<String, String[]> e : cache.entrySet()) {
                String[] m = e.getValue();
                bw.write(e.getKey() + "\t" + m[0] + "\t" + m[1] + "\t" + m[2]
                        + "\t" + m[3] + "\t" + m[4]);
                bw.newLine();
            }
        } catch (Exception ignored) {
        } finally {
            if (bw != null) try { bw.close(); } catch (Exception ignored) { }
        }
    }

    // ---------- Filter, urutan, favorit ----------
    private boolean isFavorite(Song s) {
        return favorites.contains(s.key)
                || (s.id >= 0 && favorites.contains(String.valueOf(s.id)));
    }

    private void applyFilter() {
        if (adapter == null) return;
        String q = searchBox == null ? "" : searchBox.getText().toString().trim()
                .toLowerCase(Locale.getDefault());
        List<String> recent = recentKeys();
        displayed.clear();
        for (Song s : allSongs) {
            if (filterMode == 1 && !isFavorite(s)) continue;
            if (filterMode == 2 && !recent.contains(s.key)) continue;
            if (filterMode == 3 && prefs.getInt("plays:" + s.key, 0) <= 0) continue;
            if (!q.isEmpty()
                    && !s.title.toLowerCase(Locale.getDefault()).contains(q)
                    && !s.artist.toLowerCase(Locale.getDefault()).contains(q)) continue;
            displayed.add(s);
        }
        sortDisplayed(recent);
        updateChips();
        countText.setText(displayed.size() + " lagu ♥");
        adapter.notifyDataSetChanged();
        if (songsLoaded && displayed.isEmpty()) {
            emptyText.setText(filterMode == 1
                    ? "Belum ada lagu favorit.\nKetuk hati di lagu kesayanganmu untuk menyimpannya di sini ♥"
                    : filterMode == 2
                    ? "Belum ada lagu yang baru diputar.\nPutar lagu pertamamu ya ♥"
                    : filterMode == 3
                    ? "Belum ada lagu yang sering diputar.\nNanti yang paling sering kamu dengar muncul di sini ♥"
                    : !q.isEmpty()
                    ? "Tidak ketemu lagu \"" + q + "\".\nCoba kata lain ya ♥"
                    : "Belum ada lagu di folder ini.\n"
                    + "Coba folder lain lewat tombol folder di atas, atau simpan file musik di HP-mu ♥");
            emptyBox.setVisibility(View.VISIBLE);
            ((View) emptyBox.getTag()).setVisibility(View.GONE);
        } else if (songsLoaded) {
            emptyBox.setVisibility(View.GONE);
        }
    }

    private List<String> recentKeys() {
        List<String> out = new ArrayList<String>();
        for (String k : prefs.getString("recent_keys", "").split("\n")) {
            if (!k.isEmpty()) out.add(k);
        }
        return out;
    }

    private void sortDisplayed(final List<String> recent) {
        if (filterMode == 2) {
            Collections.sort(displayed, new Comparator<Song>() {
                @Override public int compare(Song a, Song b) {
                    return recent.indexOf(a.key) - recent.indexOf(b.key);
                }
            });
            return;
        }
        if (filterMode == 3) {
            Collections.sort(displayed, new Comparator<Song>() {
                @Override public int compare(Song a, Song b) {
                    int pa = prefs.getInt("plays:" + a.key, 0);
                    int pb = prefs.getInt("plays:" + b.key, 0);
                    if (pa != pb) return pb - pa;
                    return a.title.compareToIgnoreCase(b.title);
                }
            });
            return;
        }
        final int sortMode = prefs.getInt("sort_mode", 0);
        Collections.sort(displayed, new Comparator<Song>() {
            @Override public int compare(Song a, Song b) {
                switch (sortMode) {
                    case 1: {
                        int c = a.artist.compareToIgnoreCase(b.artist);
                        return c != 0 ? c : a.title.compareToIgnoreCase(b.title);
                    }
                    case 2:
                        return a.dateAdded != b.dateAdded
                                ? (a.dateAdded < b.dateAdded ? 1 : -1)
                                : a.title.compareToIgnoreCase(b.title);
                    case 3:
                        return a.durationMs != b.durationMs
                                ? (a.durationMs < b.durationMs ? 1 : -1)
                                : a.title.compareToIgnoreCase(b.title);
                    default:
                        return a.title.compareToIgnoreCase(b.title);
                }
            }
        });
    }

    private void toggleFavorite(Song song) {
        if (isFavorite(song)) {
            favorites.remove(song.key);
            if (song.id >= 0) favorites.remove(String.valueOf(song.id));
            Toast.makeText(this, "Dihapus dari favorit", Toast.LENGTH_SHORT).show();
        } else {
            favorites.add(song.key);
            Toast.makeText(this, "Disimpan ke favorit ♥", Toast.LENGTH_SHORT).show();
        }
        prefs.edit().putStringSet("favorites", new HashSet<String>(favorites)).apply();
        updatePlayerUi();
        if (filterMode == 1) applyFilter(); else adapter.notifyDataSetChanged();
    }

    private void playAt(int position) {
        if (service == null || displayed.isEmpty()) return;
        maybeRequestNotifications();
        startService(new Intent(this, MusicService.class));
        service.playQueue(new ArrayList<Song>(displayed), position);
    }

    private void updatePlayerUi() {
        if (service == null) return;
        Song current = service.getCurrentSong();
        boolean playing = service.isPlaying();
        playBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        if (npPlay != null) {
            npPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        }
        shuffleBtn.setColorFilter(service.isShuffle() ? accent : 0x99FFE3EC);
        if (npShuffle != null) {
            npShuffle.setColorFilter(service.isShuffle() ? accent : 0x99FFE3EC);
        }
        int rm = service.getRepeatMode();
        repeatBtn.setColorFilter(rm == MusicService.REPEAT_OFF ? 0x99FFE3EC : accent);
        if (npRepeat != null) {
            npRepeat.setColorFilter(rm == MusicService.REPEAT_OFF ? 0x99FFE3EC : accent);
        }
        repeatBadge.setText(rm == MusicService.REPEAT_ONE ? "1" : "");
        repeatBadge.setVisibility(rm == MusicService.REPEAT_ONE ? View.VISIBLE : View.GONE);
        if (discView != null) discView.setSpinning(playing);
        if (barsView != null) barsView.setDancing(playing);
        if (npSpeed != null) npSpeed.setText("Kecepatan " + formatSpeed(service.getSpeed()));
        if (current != null) {
            nowTitle.setText(current.title);
            nowArtist.setText(current.artist);
            if (npTitle != null) npTitle.setText(current.title);
            if (npArtist != null) npArtist.setText(current.artist);
            int favColor = isFavorite(current) ? accentDeep : 0x88FFE3EC;
            favBtn.setColorFilter(favColor);
            if (npFav != null) npFav.setColorFilter(favColor);
            if (!current.key.equals(lastSongKey)) {
                boolean first = lastSongKey == null;
                lastSongKey = current.key;
                if (!first) advanceBackground();
            }
        }
        adapter.notifyDataSetChanged();
    }

    private String formatTime(int ms) {
        if (ms < 0) ms = 0;
        int totalSec = ms / 1000;
        return String.format(Locale.getDefault(), "%d:%02d", totalSec / 60, totalSec % 60);
    }

    // ---------- Panel dialog ----------
    private static class Panel {
        Dialog dialog;
        LinearLayout body;
    }

    private Panel makePanel(String title) {
        return makePanel(title, 560);
    }

    private Panel makePanel(String title, int heightDp) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = rounded(0xF21E1030, 28);
        bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x66000000);
        card.setBackground(bg);
        card.setPadding(dp(20), dp(16), dp(20), dp(18));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(title, 19, WARM_WHITE, true);
        head.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageButton close = iconButton(R.drawable.ic_close, 40, 10, MUTED);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        head.addView(close);
        card.addView(head);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(10), 0, 0);
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(dp(heightDp), (int) (getResources().getDisplayMetrics().heightPixels * 0.78f))));
        dialog.setContentView(card);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        Panel p = new Panel();
        p.dialog = dialog;
        p.body = body;
        return p;
    }

    private TextView sectionLabel(String s) {
        TextView t = text(s, 13, accent, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        lp.bottomMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private void addRowButton(LinearLayout body, String label, boolean active,
                              View.OnClickListener listener) {
        TextView b = pillButton(label, active);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        body.addView(b, lp);
        b.setOnClickListener(listener);
    }

    // ---------- Pemilih folder ----------
    private void showFolderPicker() {
        final Panel panel = makePanel("Folder musik ♥");
        LinearLayout body = panel.body;
        body.addView(text("Pilih folder mana yang lagu-lagunya ditampilkan. "
                + "Pilihanmu tersimpan dan dipakai lagi saat aplikasi dibuka.",
                13, MUTED, false));
        body.addView(sectionLabel("Dari perangkat"));
        final String mode = folderMode();
        addRowButton(body, ("all".equals(mode) ? "♥ " : "") + "Semua folder"
                + (mediaSongs.isEmpty() ? "" : "  (" + mediaSongs.size() + " lagu)"),
                "all".equals(mode), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.edit().putString("folder_mode", "all").apply();
                        panel.dialog.dismiss();
                        if (hasAudioPermission()) loadSongs();
                        else { updateFolderLabel(); showPermissionState(false); }
                    }
                });
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        for (Song s : mediaSongs) {
            Integer n = counts.get(s.folder);
            counts.put(s.folder, n == null ? 1 : n + 1);
        }
        List<Map.Entry<String, Integer>> folders =
                new ArrayList<Map.Entry<String, Integer>>(counts.entrySet());
        Collections.sort(folders, new Comparator<Map.Entry<String, Integer>>() {
            @Override public int compare(Map.Entry<String, Integer> a,
                                       Map.Entry<String, Integer> b) {
                return prettyFolder(a.getKey()).compareToIgnoreCase(prettyFolder(b.getKey()));
            }
        });
        if (folders.isEmpty()) {
            body.addView(text(hasAudioPermission()
                    ? "Folder musik belum terbaca, tunggu sebentar lalu coba lagi ya."
                    : "Izinkan akses musik dulu untuk melihat folder di perangkat, "
                    + "atau pilih folder sendiri di bawah ini.", 13, MUTED, false));
        }
        for (final Map.Entry<String, Integer> e : folders) {
            final String bucket = e.getKey();
            boolean active = "bucket".equals(mode)
                    && bucket.equals(prefs.getString("folder_bucket", ""));
            String label = (active ? "♥ " : "") + prettyFolder(bucket)
                    + "  (" + e.getValue() + " lagu)"
                    + (bucket.isEmpty() ? "" : "\n" + bucket);
            addRowButton(body, label, active, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putString("folder_mode", "bucket")
                            .putString("folder_bucket", bucket).apply();
                    panel.dialog.dismiss();
                    loadSongs();
                }
            });
        }
        body.addView(sectionLabel("Folder pilihan sendiri"));
        if ("saf".equals(mode)) {
            addRowButton(body, "♥ " + prefs.getString("saf_label", "Folder pilihan")
                    + "  (sedang dipakai)", true, new View.OnClickListener() {
                @Override public void onClick(View v) { panel.dialog.dismiss(); }
            });
        }
        addRowButton(body, "Pilih folder lain dari penyimpanan…", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        panel.dialog.dismiss();
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        try {
                            startActivityForResult(intent, REQ_TREE);
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this,
                                    "Pemilih folder tidak tersedia di perangkat ini",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
        body.addView(text("Folder pilihan sendiri dipindai sampai ke subfoldernya. "
                + "Judul, artis, dan durasi dibaca dari file lagunya.", 12, MUTED, false));
        panel.dialog.show();
    }

    private void showSortPicker() {
        final Panel panel = makePanel("Urutkan lagu", 330);
        String[] labels = {"Judul (A–Z)", "Artis (A–Z)", "Terbaru ditambahkan",
                "Durasi terpanjang"};
        int cur = prefs.getInt("sort_mode", 0);
        for (int i = 0; i < labels.length; i++) {
            final int mode = i;
            addRowButton(panel.body, (mode == cur ? "♥ " : "") + labels[i], mode == cur,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            prefs.edit().putInt("sort_mode", mode).apply();
                            panel.dialog.dismiss();
                            applyFilter();
                        }
                    });
        }
        panel.dialog.show();
    }

    private void showSongMenu(final Song song, final int position) {
        final Panel panel = makePanel(song.title, 430);
        panel.body.addView(text(song.artist + "  •  " + formatTime((int) song.durationMs)
                + (song.folder.isEmpty() ? "" : "\nFolder: " + song.folder), 13, MUTED, false));
        panel.body.addView(sectionLabel("Mau diapakan lagu ini?"));
        addRowButton(panel.body, "Putar sekarang", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.dialog.dismiss();
                playAt(position);
            }
        });
        addRowButton(panel.body, "Putar berikutnya ♥", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.dialog.dismiss();
                if (service != null) {
                    maybeRequestNotifications();
                    startService(new Intent(MainActivity.this, MusicService.class));
                    service.playNext(song);
                }
            }
        });
        addRowButton(panel.body, "Tambah ke antrean", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.dialog.dismiss();
                if (service != null) {
                    maybeRequestNotifications();
                    startService(new Intent(MainActivity.this, MusicService.class));
                    service.addToQueue(song);
                }
            }
        });
        addRowButton(panel.body, isFavorite(song)
                ? "Hapus dari favorit" : "Simpan ke favorit ♥", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        panel.dialog.dismiss();
                        toggleFavorite(song);
                    }
                });
        panel.dialog.show();
    }

    // ---------- Pengaturan ----------
    private LinearLayout chipRowOf(String[] labels, int activeIndex,
                                   final ChipListener listener) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            final TextView c = chip(labels[i]);
            styleChip(c, i == activeIndex);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    for (int j = 0; j < row.getChildCount(); j++) {
                        styleChip((TextView) row.getChildAt(j), j == idx);
                    }
                    listener.onChip(idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            row.addView(c, lp);
        }
        scroll.addView(row);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(scroll);
        return wrap;
    }

    private interface ChipListener { void onChip(int index); }

    private void addSlider(LinearLayout body, String label, int max, int progress,
                           final SliderListener listener) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.addView(text(label, 14, WARM_WHITE, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = text(listener.label(progress), 13, accent, true);
        head.addView(value);
        body.addView(head);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(progress);
        bar.getProgressDrawable().setTint(accentDeep);
        bar.getThumb().setTint(accent);
        body.addView(bar);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                value.setText(listener.label(p));
                if (fromUser) listener.onChange(p);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
    }

    private interface SliderListener {
        String label(int progress);
        void onChange(int progress);
    }

    private void showSettings() {
        final Panel panel = makePanel("Pengaturan ♥");
        LinearLayout body = panel.body;

        body.addView(sectionLabel("Tema warna"));
        body.addView(chipRowOf(THEME_NAMES, prefs.getInt("theme", 0), new ChipListener() {
            @Override public void onChip(int index) {
                prefs.edit().putInt("theme", index).apply();
                panel.dialog.dismiss();
                Toast.makeText(MainActivity.this,
                        "Tema " + THEME_NAMES[index] + " ♥", Toast.LENGTH_SHORT).show();
                recreate();
            }
        }));

        body.addView(sectionLabel("Tampilan latar"));
        addSlider(body, "Kegelapan latar", 100, prefs.getInt("bg_dark", 55),
                new SliderListener() {
                    @Override public String label(int p) { return p + "%"; }
                    @Override public void onChange(int p) {
                        prefs.edit().putInt("bg_dark", p).apply();
                        applyDisplaySettings();
                    }
                });
        addSlider(body, Build.VERSION.SDK_INT >= 31
                        ? "Blur latar" : "Blur latar (Android 12+)",
                25, prefs.getInt("bg_blur", 0), new SliderListener() {
                    @Override public String label(int p) { return p == 0 ? "Mati" : p + ""; }
                    @Override public void onChange(int p) {
                        prefs.edit().putInt("bg_blur", p).apply();
                        applyDisplaySettings();
                    }
                });
        body.addView(text("Animasi hati melayang", 14, WARM_WHITE, false));
        body.addView(chipRowOf(new String[]{"Mati", "Sedikit", "Sedang", "Banyak"},
                prefs.getInt("hearts_level", 2), new ChipListener() {
                    @Override public void onChip(int index) {
                        prefs.edit().putInt("hearts_level", index).apply();
                        applyDisplaySettings();
                    }
                }));
        body.addView(text("Foto latar berganti tiap", 14, WARM_WHITE, false));
        final int[] intervals = {0, 5, 12, 20, 30};
        int curInterval = prefs.getInt("photo_interval_sec", 12);
        int intervalIdx = 2;
        for (int i = 0; i < intervals.length; i++) {
            if (intervals[i] == curInterval) intervalIdx = i;
        }
        body.addView(chipRowOf(new String[]{"Mati", "5 detik", "12 detik", "20 detik",
                "30 detik"}, intervalIdx, new ChipListener() {
            @Override public void onChip(int index) {
                prefs.edit().putInt("photo_interval_sec", intervals[index]).apply();
                scheduleBackground();
            }
        }));

        body.addView(sectionLabel("Pemutaran"));
        addSlider(body, "Kecepatan putar", 75,
                prefs.getInt("speed_x100", 100) - 75, new SliderListener() {
                    @Override public String label(int p) {
                        return formatSpeed((75 + p) / 100f);
                    }
                    @Override public void onChange(int p) {
                        if (service != null) service.setSpeed((75 + p) / 100f);
                        else prefs.edit().putInt("speed_x100", 75 + p).apply();
                    }
                });
        long sleepRemain = service == null ? 0 : service.getSleepRemainingMs();
        body.addView(text("Sleep timer" + (sleepRemain > 0
                ? "  (berhenti dalam " + formatTime((int) sleepRemain) + ")" : ""),
                14, WARM_WHITE, false));
        final int[] sleeps = {0, 15, 30, 45, 60};
        body.addView(chipRowOf(new String[]{"Mati", "15 mnt", "30 mnt", "45 mnt", "60 mnt"},
                sleepRemain > 0 ? -1 : 0, new ChipListener() {
                    @Override public void onChip(int index) {
                        if (service == null) return;
                        service.setSleepTimerMinutes(sleeps[index]);
                        Toast.makeText(MainActivity.this, sleeps[index] == 0
                                ? "Sleep timer mati"
                                : "Musik berhenti dalam " + sleeps[index]
                                + " menit, selamat tidur ♥", Toast.LENGTH_SHORT).show();
                    }
                }));

        body.addView(sectionLabel("Suara & folder"));
        addRowButton(body, "Equalizer & pengaturan suara", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.dialog.dismiss();
                showEqualizer();
            }
        });
        addRowButton(body, "Folder musik: " + folderLabel.getText(), false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        panel.dialog.dismiss();
                        showFolderPicker();
                    }
                });
        body.addView(text("dzalmusicka versi 2.0 ♥\n"
                + "Pemutar musik offline tanpa iklan. Lagu diputar dari perangkatmu "
                + "sendiri, foto latar dan hati untuk yang tersayang. "
                + "Tahan lagu di daftar untuk menu putar berikutnya & antrean.",
                12, MUTED, false));
        panel.dialog.show();
    }

    // ---------- Equalizer ----------
    private void showEqualizer() {
        if (service == null) {
            Toast.makeText(this, "Sebentar ya, pemutarnya lagi disiapkan",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final Panel panel = makePanel("Equalizer ♥");
        LinearLayout body = panel.body;
        boolean any = service.ensureEffects();
        if (!any) {
            body.addView(text("Perangkat ini tidak mendukung equalizer bawaan, "
                    + "jadi pengaturan suara tidak bisa diubah di sini. "
                    + "Musiknya tetap bisa diputar seperti biasa ♥", 14, WARM_WHITE, false));
            panel.dialog.show();
            return;
        }
        final Switch enabledSwitch = new Switch(this);
        enabledSwitch.setText("Pengaturan suara aktif");
        enabledSwitch.setTextColor(WARM_WHITE);
        enabledSwitch.setTextSize(15);
        enabledSwitch.setChecked(prefs.getBoolean("eq_enabled", true));
        enabledSwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            android.widget.CompoundButton b, boolean checked) {
                        prefs.edit().putBoolean("eq_enabled", checked).apply();
                        service.applySoundSettings();
                    }
                });
        body.addView(enabledSwitch);

        final List<SeekBar> bandBars = new ArrayList<SeekBar>();
        final List<TextView> bandValues = new ArrayList<TextView>();
        if (service.hasEqualizer()) {
            body.addView(sectionLabel("Preset"));
            List<String> presets = service.eqPresetNames();
            String[] labels = new String[presets.size() + 1];
            labels[0] = "Manual";
            for (int i = 0; i < presets.size(); i++) labels[i + 1] = presets.get(i);
            final short[] range = service.eqBandLevelRange();
            body.addView(chipRowOf(labels, prefs.getInt("eq_preset", -1) + 1,
                    new ChipListener() {
                        @Override public void onChip(int index) {
                            if (index == 0) {
                                prefs.edit().putInt("eq_preset", -1).apply();
                                service.applySoundSettings();
                            } else {
                                short[] levels = service.applyEqPreset(index - 1);
                                SharedPreferences.Editor ed = prefs.edit()
                                        .putInt("eq_preset", index - 1);
                                for (int b = 0; b < levels.length; b++) {
                                    ed.putInt("eq_band_" + b, levels[b]);
                                    if (b < bandBars.size()) {
                                        bandBars.get(b).setProgress(levels[b] - range[0]);
                                        bandValues.get(b).setText(formatDb(levels[b]));
                                    }
                                }
                                ed.apply();
                                service.applySoundSettings();
                            }
                        }
                    }));
            body.addView(sectionLabel("Band frekuensi"));
            int bands = service.eqBandCount();
            for (int b = 0; b < bands; b++) {
                final int band = b;
                int level = prefs.getInt("eq_band_" + b, 0);
                LinearLayout head = new LinearLayout(this);
                head.setOrientation(LinearLayout.HORIZONTAL);
                head.addView(text(formatFreq(service.eqCenterFreqHz((short) b)),
                        14, WARM_WHITE, false), new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                final TextView value = text(formatDb(level), 13, accent, true);
                head.addView(value);
                body.addView(head);
                SeekBar bar = new SeekBar(this);
                bar.setMax(range[1] - range[0]);
                bar.setProgress(Math.max(range[0], Math.min(range[1], level)) - range[0]);
                bar.getProgressDrawable().setTint(accentDeep);
                bar.getThumb().setTint(accent);
                body.addView(bar);
                bandBars.add(bar);
                bandValues.add(value);
                bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar sb, int p,
                                                            boolean fromUser) {
                        int lvl = p + range[0];
                        value.setText(formatDb(lvl));
                        if (fromUser) {
                            prefs.edit().putInt("eq_band_" + band, lvl)
                                    .putInt("eq_preset", -1).apply();
                            service.applySoundSettings();
                        }
                    }
                    @Override public void onStartTrackingTouch(SeekBar sb) { }
                    @Override public void onStopTrackingTouch(SeekBar sb) { }
                });
            }
        } else {
            body.addView(text("Equalizer band tidak didukung perangkat ini, "
                    + "tapi efek di bawah tetap bisa dipakai.", 13, MUTED, false));
        }

        body.addView(sectionLabel("Efek tambahan"));
        if (service.hasBassBoost()) {
            addSlider(body, "Bass", 100, prefs.getInt("bass_strength", 0) / 10,
                    new SliderListener() {
                        @Override public String label(int p) { return p + "%"; }
                        @Override public void onChange(int p) {
                            prefs.edit().putInt("bass_strength", p * 10).apply();
                            service.applySoundSettings();
                        }
                    });
        }
        if (service.hasVirtualizer()) {
            addSlider(body, "Suara ruang (virtualizer)", 100,
                    prefs.getInt("virt_strength", 0) / 10, new SliderListener() {
                        @Override public String label(int p) { return p + "%"; }
                        @Override public void onChange(int p) {
                            prefs.edit().putInt("virt_strength", p * 10).apply();
                            service.applySoundSettings();
                        }
                    });
        }
        if (service.hasLoudness()) {
            addSlider(body, "Penguat volume", 100,
                    prefs.getInt("loud_gain_mb", 0) / 10, new SliderListener() {
                        @Override public String label(int p) {
                            return String.format(Locale.getDefault(), "+%.1f dB", p / 10f);
                        }
                        @Override public void onChange(int p) {
                            prefs.edit().putInt("loud_gain_mb", p * 10).apply();
                            service.applySoundSettings();
                        }
                    });
        }
        if (!service.hasBassBoost() && !service.hasVirtualizer() && !service.hasLoudness()) {
            body.addView(text("Efek tambahan tidak didukung perangkat ini.", 13, MUTED, false));
        }

        TextView reset = pillButton("Reset semua pengaturan suara", false);
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetLp.topMargin = dp(18);
        body.addView(reset, resetLp);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                SharedPreferences.Editor ed = prefs.edit()
                        .putBoolean("eq_enabled", true)
                        .putInt("eq_preset", -1)
                        .putInt("bass_strength", 0)
                        .putInt("virt_strength", 0)
                        .putInt("loud_gain_mb", 0);
                for (int b = 0; b < 16; b++) ed.putInt("eq_band_" + b, 0);
                ed.apply();
                service.applySoundSettings();
                panel.dialog.dismiss();
                showEqualizer();
                Toast.makeText(MainActivity.this, "Suara kembali seperti semula ♥",
                        Toast.LENGTH_SHORT).show();
            }
        });
        body.addView(text("Pengaturan tersimpan dan otomatis dipakai lagi "
                + "setiap lagu diputar.", 12, MUTED, false));
        panel.dialog.show();
    }

    private String formatFreq(int hz) {
        if (hz >= 1000) {
            return String.format(Locale.getDefault(), "%.1f kHz", hz / 1000f)
                    .replace(".0 ", " ");
        }
        return hz + " Hz";
    }

    private String formatDb(int milliDb) {
        return String.format(Locale.getDefault(), "%+.1f dB", milliDb / 100f);
    }

    // ---------- Adapter daftar lagu ----------
    private class SongAdapter extends BaseAdapter {
        @Override public int getCount() { return displayed.size(); }
        @Override public Object getItem(int pos) { return displayed.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(final int pos, View convertView, ViewGroup parent) {
            final Song song = displayed.get(pos);
            LinearLayout row;
            ImageView art;
            TextView title, artist, dur;
            ImageButton fav;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(8), dp(10));
                row.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                art = new ImageView(MainActivity.this);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                row.addView(art, new LinearLayout.LayoutParams(dp(52), dp(52)));
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(12), 0, dp(6), 0);
                title = text("", 15, WARM_WHITE, true);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                artist = text("", 13, MUTED, false);
                artist.setSingleLine(true);
                artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(title);
                texts.addView(artist);
                row.addView(texts, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                dur = text("", 12, MUTED, false);
                row.addView(dur);
                fav = iconButton(R.drawable.ic_heart, 42, 12, 0x66FFE3EC);
                row.addView(fav);
                row.setTag(new Object[]{art, title, artist, dur, fav});
            } else {
                row = (LinearLayout) convertView;
                Object[] tags = (Object[]) row.getTag();
                art = (ImageView) tags[0];
                title = (TextView) tags[1];
                artist = (TextView) tags[2];
                dur = (TextView) tags[3];
                fav = (ImageButton) tags[4];
            }
            boolean isCurrent = service != null && service.getCurrentSong() != null
                    && service.getCurrentSong().key.equals(song.key);
            GradientDrawable rowBg = rounded(isCurrent
                    ? (accentDeep & 0x00FFFFFF) | 0x59000000 : 0x2E1E1030, 20);
            if (isCurrent) rowBg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x99000000);
            row.setBackground(rowBg);
            title.setText((isCurrent ? "♥ " : "") + song.title);
            artist.setText(song.artist);
            dur.setText(song.durationMs > 0 ? formatTime((int) song.durationMs) : "");
            fav.setColorFilter(isFavorite(song) ? accentDeep : 0x66FFE3EC);
            fav.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleFavorite(song); }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { playAt(pos); }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    showSongMenu(song, pos);
                    return true;
                }
            });
            bindArt(art, song);
            return row;
        }

        private void bindArt(final ImageView art, final Song song) {
            art.setTag(song.key);
            Bitmap cached = artCache.get(song.key);
            if (cached != null) {
                art.setBackground(null);
                art.setPadding(0, 0, 0, 0);
                art.clearColorFilter();
                art.setImageBitmap(cached);
                return;
            }
            GradientDrawable ph = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{overlayTop | 0xFF000000, accentDeep});
            ph.setCornerRadius(dp(14));
            art.setBackground(ph);
            art.setPadding(dp(13), dp(13), dp(13), dp(13));
            art.setImageResource(R.drawable.ic_note);
            art.setColorFilter(0xFFFFE3EC);
            new Thread(new Runnable() {
                @Override public void run() {
                    Bitmap bmp = null;
                    try {
                        if (song.isDocument()) {
                            MediaMetadataRetriever r = new MediaMetadataRetriever();
                            try {
                                r.setDataSource(MainActivity.this, song.uri());
                                byte[] pic = r.getEmbeddedPicture();
                                if (pic != null) {
                                    bmp = BitmapFactory.decodeByteArray(pic, 0, pic.length);
                                }
                            } finally {
                                try { r.release(); } catch (Exception ignored) { }
                            }
                        } else if (Build.VERSION.SDK_INT >= 29) {
                            bmp = getContentResolver()
                                    .loadThumbnail(song.uri(), new Size(144, 144), null);
                        }
                    } catch (Exception ignored) { }
                    if (bmp != null) {
                        artCache.put(song.key, bmp);
                        final Bitmap finalBmp = bmp;
                        handler.post(new Runnable() {
                            @Override public void run() {
                                if (song.key.equals(art.getTag())) {
                                    art.setBackground(null);
                                    art.setPadding(0, 0, 0, 0);
                                    art.clearColorFilter();
                                    art.setImageBitmap(finalBmp);
                                }
                            }
                        });
                    }
                }
            }).start();
        }
    }
}
