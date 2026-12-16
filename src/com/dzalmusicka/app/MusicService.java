package com.dzalmusicka.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.RemoteViews;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Service pemutaran dzalmusicka.
 *
 * Inti pemutaran memakai state machine sederhana + token generasi:
 * - Setiap permintaan lagu menaikkan {@code generation}; callback
 *   prepared/error dari permintaan lama diabaikan, jadi ketukan cepat
 *   berurutan tidak saling menimpa dan hanya lagu terakhir yang jalan.
 * - Audio focus diminta memakai SATU AudioFocusRequest yang sama selama
 *   service hidup. (Bug v2.0: request baru dibuat setiap lagu mulai,
 *   sehingga request lama menerima AUDIOFOCUS_LOSS dan listener-nya
 *   menjeda lagu yang baru saja diputar; tombol play pun mengulang
 *   siklus itu sehingga pemutaran terkunci sampai aplikasi dibuka ulang.)
 * - Error memuat lagu dicoba ulang sekali dengan MediaPlayer baru;
 *   bila tetap gagal, UI kembali ke keadaan bisa memilih lagu lain.
 */
public class MusicService extends Service {
    public static final String ACTION_TOGGLE = "com.dzalmusicka.app.TOGGLE";
    public static final String ACTION_NEXT = "com.dzalmusicka.app.NEXT";
    public static final String ACTION_PREV = "com.dzalmusicka.app.PREV";
    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    // Keadaan pemutar
    private static final int ST_IDLE = 0;      // belum ada lagu dimuat
    private static final int ST_PREPARING = 1; // prepareAsync berjalan
    private static final int ST_READY = 2;     // prepared, sedang jeda/selesai
    private static final int ST_PLAYING = 3;   // sedang memutar
    private static final int ST_ERROR = 4;     // gagal, menunggu pilihan pengguna

    public interface Listener { void onStateChanged(); }

    public class LocalBinder extends Binder {
        public MusicService getService() { return MusicService.this; }
    }

    private final IBinder binder = new LocalBinder();
    private final Random random = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean focusHeld = false;
    private final List<Song> queue = new ArrayList<Song>();
    private int index = -1;
    private boolean shuffle = false;
    private int repeatMode = REPEAT_ALL;
    private int state = ST_IDLE;
    private boolean wantPlay = false;       // niat pengguna: harusnya bunyi?
    private int generation = 0;             // token permintaan lagu terakhir
    private int retryCount = 0;             // percobaan ulang untuk generasi ini
    private int recordedGeneration = -1;    // generasi yang sudah dicatat riwayatnya
    private int pendingSeekMs = -1;         // seek yang diminta saat masih preparing
    private boolean resumeAfterFocusGain = false;
    private Listener listener;
    private BroadcastReceiver noisyReceiver;

    // Efek suara, terikat ke audio session player yang aktif
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private LoudnessEnhancer loudness;
    private int effectsSessionId = -1;
    private int effectsTriedSessionId = -1;

    // Sleep timer
    private long sleepEndsAt = 0;
    private final Runnable sleepRunnable = new Runnable() {
        @Override public void run() {
            long remain = sleepEndsAt - System.currentTimeMillis();
            if (remain <= 0) {
                sleepEndsAt = 0;
                setPlayerVolume(1f);
                pause();
                Toast.makeText(MusicService.this,
                        "Sleep timer selesai, selamat tidur ♥", Toast.LENGTH_LONG).show();
                refresh();
                return;
            }
            if (remain < 12000) {
                setPlayerVolume(Math.max(0.05f, remain / 12000f));
            }
            handler.postDelayed(this, 1000);
        }
    };

    private void setPlayerVolume(float v) {
        try { if (player != null) player.setVolume(v, v); }
        catch (Exception ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        player = createPlayer();

        // Satu AudioFocusRequest + satu listener untuk seumur service.
        // Membuat request baru tiap lagu membuat request lama kehilangan
        // fokus (AUDIOFOCUS_LOSS) dan menjeda lagu yang baru dimulai.
        AudioManager.OnAudioFocusChangeListener focusListener =
                new AudioManager.OnAudioFocusChangeListener() {
                    @Override public void onAudioFocusChange(int change) {
                        if (change == AudioManager.AUDIOFOCUS_LOSS) {
                            focusHeld = false;
                            resumeAfterFocusGain = false;
                            wantPlay = false;
                            pausePlayerOnly();
                            refresh();
                        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                            if (state == ST_PLAYING) {
                                resumeAfterFocusGain = true;
                                pausePlayerOnly();
                                refresh();
                            }
                        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                            focusHeld = true;
                            if (resumeAfterFocusGain) {
                                resumeAfterFocusGain = false;
                                resume();
                            }
                        }
                    }
                };
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(focusListener, handler)
                .build();

        session = new MediaSession(this, "dzalmusicka");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(true); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            @Override public void onStop() { pause(); }
        });
        session.setActive(true);

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel("musik", "Pemutaran musik",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Kontrol lagu dzalmusicka");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }

        noisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pause();
            }
        };
        registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    /** Buat MediaPlayer baru lengkap dengan listener yang sadar generasi. */
    private MediaPlayer createPlayer() {
        MediaPlayer mp = new MediaPlayer();
        mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer p) {
                // Abaikan callback basi: player sudah diganti atau
                // permintaan lagu yang lebih baru sudah masuk.
                if (p != player || state != ST_PREPARING) return;
                state = ST_READY;
                applySoundSettings();
                if (pendingSeekMs >= 0) {
                    try { p.seekTo(pendingSeekMs); } catch (Exception ignored) { }
                    pendingSeekMs = -1;
                }
                if (wantPlay) startPlayback();
                else refresh();
            }
        });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer p) {
                if (p != player) return;
                state = ST_READY;
                onTrackFinished();
            }
        });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                if (p != player) return true;
                handleLoadFailure(generation);
                return true;
            }
        });
        return mp;
    }

    /** Buang player lama (dan efeknya) lalu buat yang bersih. */
    private void recreatePlayer() {
        releaseEffects();
        if (player != null) {
            try { player.release(); } catch (Exception ignored) { }
        }
        player = createPlayer();
        state = ST_IDLE;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String a = intent.getAction();
            if (ACTION_TOGGLE.equals(a)) {
                if (getCurrentSong() == null) openApp();
                else toggle();
            } else if (ACTION_NEXT.equals(a)) next(true);
            else if (ACTION_PREV.equals(a)) prev();
        }
        // Intent tanpa aksi = activity memastikan service hidup sebelum
        // memutar. Jangan stopSelf di sini: antrean memang masih kosong
        // sesaat sebelum playQueue dipanggil.
        return START_STICKY;
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) { }
        if (audioManager != null && focusRequest != null) {
            try { audioManager.abandonAudioFocusRequest(focusRequest); }
            catch (Exception ignored) { }
        }
        focusHeld = false;
        releaseEffects();
        if (session != null) { session.setActive(false); session.release(); }
        if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; }
        state = ST_IDLE;
        super.onDestroy();
    }

    public void setListener(Listener l) { listener = l; }

    private SharedPreferences prefs() {
        return getSharedPreferences("dzalmusicka", MODE_PRIVATE);
    }

    private boolean isPrepared() {
        return state == ST_READY || state == ST_PLAYING;
    }

    // ---------- Antrean & pemutaran ----------
    public void playQueue(List<Song> songs, int startIndex) {
        if (songs == null || songs.isEmpty()) return;
        queue.clear();
        queue.addAll(songs);
        index = Math.max(0, Math.min(startIndex, queue.size() - 1));
        wantPlay = true;
        playCurrent();
    }

    /** Sisipkan lagu tepat setelah lagu yang sedang diputar. */
    public void playNext(Song song) {
        if (song == null) return;
        if (queue.isEmpty() || getCurrentSong() == null
                || state == ST_IDLE || state == ST_ERROR) {
            List<Song> one = new ArrayList<Song>();
            one.add(song);
            playQueue(one, 0);
            return;
        }
        queue.add(index + 1, song);
        Toast.makeText(this, "Berikutnya: " + song.title + " ♥", Toast.LENGTH_SHORT).show();
        refresh();
    }

    /** Tambahkan lagu ke akhir antrean. */
    public void addToQueue(Song song) {
        if (song == null) return;
        if (queue.isEmpty() || getCurrentSong() == null
                || state == ST_IDLE || state == ST_ERROR) {
            playNext(song);
            return;
        }
        queue.add(song);
        Toast.makeText(this, "Masuk antrean: " + song.title, Toast.LENGTH_SHORT).show();
        refresh();
    }

    /** Minta lagu aktif dimuat; aman dipanggil dari keadaan apa pun. */
    private void playCurrent() {
        if (getCurrentSong() == null) return;
        generation++;
        retryCount = 0;
        pendingSeekMs = -1;
        loadCurrent(generation);
    }

    private void loadCurrent(final int gen) {
        Song song = getCurrentSong();
        if (song == null || gen != generation) return;
        if (player == null) player = createPlayer();
        state = ST_PREPARING;
        try {
            setPlayerVolume(1f);
            try {
                player.reset();
            } catch (Exception resetFailed) {
                // Player rusak: ganti baru daripada terkunci di state error.
                recreatePlayer();
                state = ST_PREPARING;
            }
            player.setDataSource(this, song.uri());
            player.prepareAsync();
            refresh();
        } catch (Exception e) {
            handleLoadFailure(gen);
        }
    }

    /**
     * Lagu gagal dimuat/diputar. Coba sekali lagi dengan player bersih;
     * bila tetap gagal, berhenti dengan pesan dan biarkan pengguna
     * memilih lagu lain (tidak ada lompat otomatis yang bisa berputar
     * tanpa henti melewati seluruh antrean).
     */
    private void handleLoadFailure(final int gen) {
        if (gen != generation) return;
        Song song = getCurrentSong();
        if (retryCount < 1 && song != null) {
            retryCount++;
            recreatePlayer();
            state = ST_PREPARING;
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (gen == generation && state == ST_PREPARING) loadCurrent(gen);
                }
            }, 250);
            refresh();
            return;
        }
        state = ST_ERROR;
        wantPlay = false;
        pendingSeekMs = -1;
        if (song != null) {
            Toast.makeText(this,
                    "Lagu ini tidak bisa diputar: " + song.title
                            + ". Coba pilih lagu lain ya",
                    Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    /** Mulai bunyi dari keadaan READY. Mengembalikan true bila jalan. */
    private boolean startPlayback() {
        if (player == null || state != ST_READY) return false;
        if (!requestFocus()) {
            // Fokus ditolak aplikasi lain; tetap READY agar tombol play
            // bisa dicoba lagi, jangan terkunci.
            refresh();
            return false;
        }
        try {
            player.start();
        } catch (Exception e) {
            handleLoadFailure(generation);
            return false;
        }
        state = ST_PLAYING;
        applySpeed();
        if (recordedGeneration != generation) {
            recordedGeneration = generation;
            recordPlayed(getCurrentSong());
        }
        refresh();
        return true;
    }

    /** Jeda player saja, tanpa mengubah niat pengguna. */
    private void pausePlayerOnly() {
        if (player != null && state == ST_PLAYING) {
            try { player.pause(); } catch (Exception ignored) { }
            state = ST_READY;
        }
    }

    public void toggle() {
        if (getCurrentSong() == null) return;
        if (state == ST_PREPARING) {
            // Masih memuat: cukup balik niatnya, jangan muat ulang lagu.
            wantPlay = !wantPlay;
            refresh();
        } else if (state == ST_PLAYING) {
            pause();
        } else {
            resume();
        }
    }

    public void resume() {
        if (getCurrentSong() == null) return;
        wantPlay = true;
        resumeAfterFocusGain = false;
        if (state == ST_PLAYING) { refresh(); return; }
        if (state == ST_PREPARING) { refresh(); return; }
        if (state == ST_READY) { startPlayback(); return; }
        // IDLE / ERROR: muat ulang lagu aktif dari awal.
        playCurrent();
    }

    public void pause() {
        wantPlay = false;
        resumeAfterFocusGain = false;
        pausePlayerOnly();
        refresh();
    }

    public void next(boolean manual) {
        if (queue.isEmpty()) return;
        int n = nextIndex(manual);
        if (n < 0) {
            pause();
            if (isPrepared()) {
                try { player.seekTo(0); } catch (Exception ignored) { }
            }
            refresh();
            return;
        }
        index = n;
        wantPlay = true;
        playCurrent();
    }

    public void prev() {
        if (queue.isEmpty()) return;
        if (isPrepared() && getPosition() > 3000) {
            seekTo(0);
            return;
        }
        index = shuffle ? randomIndex() : (index - 1 + queue.size()) % queue.size();
        wantPlay = true;
        playCurrent();
    }

    private int nextIndex(boolean manual) {
        if (queue.size() == 1) return manual || repeatMode != REPEAT_OFF ? 0 : -1;
        if (shuffle) return randomIndex();
        if (index + 1 < queue.size()) return index + 1;
        if (repeatMode == REPEAT_ALL || manual) return 0;
        return -1;
    }

    private int randomIndex() {
        if (queue.size() <= 1) return 0;
        int n;
        do { n = random.nextInt(queue.size()); } while (n == index);
        return n;
    }

    private void onTrackFinished() {
        if (repeatMode == REPEAT_ONE && isPrepared()) {
            try {
                player.seekTo(0);
                wantPlay = true;
                if (startPlayback()) return;
            } catch (Exception ignored) { }
            wantPlay = true;
            playCurrent();
        } else {
            next(false);
        }
    }

    public void seekTo(int ms) {
        if (state == ST_PREPARING) {
            pendingSeekMs = Math.max(0, ms);
            return;
        }
        if (!isPrepared() || player == null) return;
        try { player.seekTo(Math.max(0, ms)); } catch (Exception ignored) { }
        refresh();
    }

    public Song getCurrentSong() {
        return (index >= 0 && index < queue.size()) ? queue.get(index) : null;
    }

    public boolean isPlaying() {
        if (player == null || state != ST_PLAYING) return false;
        try { return player.isPlaying(); }
        catch (Exception e) { return false; }
    }

    public int getPosition() {
        if (player == null || !isPrepared()) return 0;
        try { return Math.max(0, player.getCurrentPosition()); }
        catch (Exception e) { return 0; }
    }

    public int getDuration() {
        if (player == null || !isPrepared()) return 0;
        try { return Math.max(0, player.getDuration()); }
        catch (Exception e) { return 0; }
    }

    public boolean isShuffle() { return shuffle; }
    public void setShuffle(boolean s) { shuffle = s; refresh(); }
    public int getRepeatMode() { return repeatMode; }
    public void cycleRepeat() { repeatMode = (repeatMode + 1) % 3; refresh(); }

    // ---------- Riwayat & hitungan putar ----------
    private void recordPlayed(Song song) {
        if (song == null) return;
        SharedPreferences p = prefs();
        String recent = p.getString("recent_keys", "");
        List<String> keys = new ArrayList<String>();
        keys.add(song.key);
        for (String k : recent.split("\n")) {
            if (!k.isEmpty() && !k.equals(song.key) && keys.size() < 40) keys.add(k);
        }
        StringBuilder sb = new StringBuilder();
        for (String k : keys) { if (sb.length() > 0) sb.append('\n'); sb.append(k); }
        int count = p.getInt("plays:" + song.key, 0) + 1;
        p.edit().putString("recent_keys", sb.toString())
                .putInt("plays:" + song.key, count).apply();
    }

    // ---------- Kecepatan putar ----------
    public float getSpeed() {
        return prefs().getInt("speed_x100", 100) / 100f;
    }

    public void setSpeed(float speed) {
        prefs().edit().putInt("speed_x100", Math.round(speed * 100)).apply();
        if (state == ST_PLAYING) applySpeed();
        refresh();
    }

    private void applySpeed() {
        if (player == null || state != ST_PLAYING) return;
        try {
            player.setPlaybackParams(new PlaybackParams()
                    .setSpeed(getSpeed())
                    .setPitch(1f)
                    .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT));
        } catch (Exception ignored) { }
    }

    // ---------- Sleep timer ----------
    public void setSleepTimerMinutes(int minutes) {
        handler.removeCallbacks(sleepRunnable);
        setPlayerVolume(1f);
        if (minutes <= 0) {
            sleepEndsAt = 0;
            refresh();
            return;
        }
        sleepEndsAt = System.currentTimeMillis() + minutes * 60000L;
        handler.postDelayed(sleepRunnable, 1000);
        refresh();
    }

    public long getSleepRemainingMs() {
        return sleepEndsAt == 0 ? 0 : Math.max(0, sleepEndsAt - System.currentTimeMillis());
    }

    // ---------- Equalizer & efek suara ----------
    /**
     * Pastikan efek terikat ke audio session player saat ini. Bila session
     * berubah (player dibuat ulang), efek lama dilepas dan dibuat baru.
     * Kegagalan efek tidak pernah menghentikan musik.
     */
    public synchronized boolean ensureEffects() {
        if (player == null) return false;
        int sessionId;
        try { sessionId = player.getAudioSessionId(); }
        catch (Exception e) { return false; }
        boolean haveAny = equalizer != null || bassBoost != null
                || virtualizer != null || loudness != null;
        if (haveAny && effectsSessionId == sessionId) return true;
        if (effectsTriedSessionId == sessionId && !haveAny) return false;
        if (haveAny) releaseEffects();
        effectsSessionId = sessionId;
        effectsTriedSessionId = sessionId;
        try { equalizer = new Equalizer(0, sessionId); } catch (Exception e) { equalizer = null; }
        try { bassBoost = new BassBoost(0, sessionId); } catch (Exception e) { bassBoost = null; }
        try { virtualizer = new Virtualizer(0, sessionId); } catch (Exception e) { virtualizer = null; }
        try { loudness = new LoudnessEnhancer(sessionId); } catch (Exception e) { loudness = null; }
        return equalizer != null || bassBoost != null
                || virtualizer != null || loudness != null;
    }

    private synchronized void releaseEffects() {
        try { if (equalizer != null) equalizer.release(); } catch (Exception ignored) { }
        try { if (bassBoost != null) bassBoost.release(); } catch (Exception ignored) { }
        try { if (virtualizer != null) virtualizer.release(); } catch (Exception ignored) { }
        try { if (loudness != null) loudness.release(); } catch (Exception ignored) { }
        equalizer = null; bassBoost = null; virtualizer = null; loudness = null;
        effectsSessionId = -1;
        effectsTriedSessionId = -1;
    }

    public boolean hasEqualizer() { ensureEffects(); return equalizer != null; }
    public boolean hasBassBoost() { ensureEffects(); return bassBoost != null; }
    public boolean hasVirtualizer() { ensureEffects(); return virtualizer != null; }
    public boolean hasLoudness() { ensureEffects(); return loudness != null; }

    public int eqBandCount() {
        try { return hasEqualizer() ? equalizer.getNumberOfBands() : 0; }
        catch (Exception e) { return 0; }
    }

    public int eqCenterFreqHz(short band) {
        try { return hasEqualizer() ? equalizer.getCenterFreq(band) / 1000 : 0; }
        catch (Exception e) { return 0; }
    }

    public short[] eqBandLevelRange() {
        try { return hasEqualizer() ? equalizer.getBandLevelRange() : new short[]{-1500, 1500}; }
        catch (Exception e) { return new short[]{-1500, 1500}; }
    }

    public List<String> eqPresetNames() {
        List<String> out = new ArrayList<String>();
        if (hasEqualizer()) {
            try {
                for (short i = 0; i < equalizer.getNumberOfPresets(); i++) {
                    try { out.add(equalizer.getPresetName(i)); }
                    catch (Exception e) { out.add("Preset " + (i + 1)); }
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** Terapkan preset perangkat lalu kembalikan level tiap band (mB) untuk slider. */
    public short[] applyEqPreset(int preset) {
        short[] levels = new short[eqBandCount()];
        if (!hasEqualizer()) return levels;
        try {
            equalizer.usePreset((short) preset);
            for (short b = 0; b < levels.length; b++) levels[b] = equalizer.getBandLevel(b);
        } catch (Exception ignored) { }
        return levels;
    }

    /** Baca semua pengaturan suara dari SharedPreferences dan terapkan ke efek. */
    public synchronized void applySoundSettings() {
        try {
            ensureEffects();
            SharedPreferences p = prefs();
            boolean enabled = p.getBoolean("eq_enabled", true);
            try {
                if (equalizer != null) {
                    int preset = p.getInt("eq_preset", -1);
                    if (preset >= 0) {
                        try { equalizer.usePreset((short) preset); } catch (Exception ignored) { }
                    } else {
                        short bands = equalizer.getNumberOfBands();
                        short[] range = equalizer.getBandLevelRange();
                        for (short b = 0; b < bands; b++) {
                            int level = p.getInt("eq_band_" + b, 0);
                            level = Math.max(range[0], Math.min(range[1], level));
                            try { equalizer.setBandLevel(b, (short) level); }
                            catch (Exception ignored) { }
                        }
                    }
                    equalizer.setEnabled(enabled);
                }
            } catch (Exception ignored) { }
            try {
                if (bassBoost != null) {
                    bassBoost.setStrength((short) p.getInt("bass_strength", 0));
                    bassBoost.setEnabled(enabled && p.getInt("bass_strength", 0) > 0);
                }
            } catch (Exception ignored) { }
            try {
                if (virtualizer != null) {
                    virtualizer.setStrength((short) p.getInt("virt_strength", 0));
                    virtualizer.setEnabled(enabled && p.getInt("virt_strength", 0) > 0);
                }
            } catch (Exception ignored) { }
            try {
                if (loudness != null) {
                    loudness.setTargetGain(p.getInt("loud_gain_mb", 0));
                    loudness.setEnabled(enabled && p.getInt("loud_gain_mb", 0) > 0);
                }
            } catch (Exception ignored) { }
        } catch (Exception ignored) {
            // Efek suara tidak boleh pernah menggagalkan pemutaran.
        }
    }

    // ---------- Fokus audio, sesi, notifikasi, widget ----------
    private boolean requestFocus() {
        if (audioManager == null || focusRequest == null) return true;
        if (focusHeld) return true;
        int result;
        try { result = audioManager.requestAudioFocus(focusRequest); }
        catch (Exception e) { return true; }
        focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return focusHeld;
    }

    private void refresh() {
        Song song = getCurrentSong();
        if (song != null) {
            updateSession(song);
            prefs().edit()
                    .putString("widget_title", song.title)
                    .putString("widget_artist", song.artist)
                    .putBoolean("widget_playing", isPlaying())
                    .apply();
            try { startForeground(1, buildNotification(song)); }
            catch (Exception ignored) { }
            updateWidgets();
        }
        if (listener != null) listener.onStateChanged();
    }

    private void updateWidgets() {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(this);
            ComponentName comp = new ComponentName(this, MusicWidget.class);
            int[] ids = mgr.getAppWidgetIds(comp);
            for (int id : ids) {
                RemoteViews views = MusicWidget.buildViews(this);
                mgr.updateAppWidget(id, views);
            }
        } catch (Exception ignored) { }
    }

    private void updateSession(Song song) {
        if (session == null) return;
        try {
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,
                            getDuration() > 0 ? getDuration() : song.durationMs)
                    .build());
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
            int pbState = state == ST_PLAYING ? PlaybackState.STATE_PLAYING
                    : state == ST_PREPARING ? PlaybackState.STATE_BUFFERING
                    : PlaybackState.STATE_PAUSED;
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(pbState, getPosition(),
                            state == ST_PLAYING ? getSpeed() : 0f)
                    .build());
        } catch (Exception ignored) { }
    }

    private PendingIntent actionIntent(String action, int code) {
        Intent i = new Intent(this, MusicService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, code, i, flags);
    }

    private Notification buildNotification(Song song) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder b = new Notification.Builder(this, "musik")
                .setSmallIcon(R.drawable.ic_stat_heart)
                .setLargeIcon(BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher))
                .setContentTitle(song.title)
                .setContentText(song.artist + "  ♥  dzalmusicka")
                .setContentIntent(content)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(isPlaying())
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Sebelumnya",
                        actionIntent(ACTION_PREV, 1)).build())
                .addAction(new Notification.Action.Builder(
                        isPlaying() ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        isPlaying() ? "Jeda" : "Putar",
                        actionIntent(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Berikutnya",
                        actionIntent(ACTION_NEXT, 3)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }
}
