package com.dzalmusicka.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class YtSearchActivity extends Activity {

    private EditText etQuery;
    private Button btnSearch;
    private ProgressBar pbLoading;
    private TextView tvStatus;
    private ListView lvResults;
    private YtAdapter adapter;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_yt_search);

        etQuery = findViewById(R.id.etQuery);
        btnSearch = findViewById(R.id.btnSearch);
        pbLoading = findViewById(R.id.pbLoading);
        tvStatus = findViewById(R.id.tvStatus);
        lvResults = findViewById(R.id.lvResults);

        adapter = new YtAdapter();
        lvResults.setAdapter(adapter);

        btnSearch.setOnClickListener(v -> mulaiCari());

        lvResults.setOnItemClickListener((parent, view, position, id) -> {
            YtItem item = (YtItem) adapter.getItem(position);
            konfirmasiUnduh(item);
        });
    }

    private void mulaiCari() {
        final String q = etQuery.getText().toString().trim();
        if (TextUtils.isEmpty(q)) {
            tvStatus.setText("Ketik judul lagu dulu.");
            return;
        }

        pbLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Mencari di YouTube...");
        adapter.setItems(new ArrayList<>());

        executor.execute(() -> {
            try {
                final List<YtItem> hasil = YtInnertube.search(q);
                mainHandler.post(() -> {
                    pbLoading.setVisibility(View.GONE);
                    adapter.setItems(hasil);
                    tvStatus.setText(hasil.isEmpty()
                            ? "Nggak ada hasil."
                            : hasil.size() + " hasil. Ketuk untuk unduh audio.");
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    pbLoading.setVisibility(View.GONE);
                    tvStatus.setText("Gagal cari: " + e.getMessage());
                });
            }
        });
    }

    private void konfirmasiUnduh(final YtItem item) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 42);
            tvStatus.setText("Beri izin storage dulu, lalu ketuk lagu lagi.");
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Unduh audio")
                .setMessage(item.title + "\n\n" + item.author + " · " + item.duration
                        + "\n\nAkan disimpan ke Music/Dzalmusicka.")
                .setPositiveButton("Unduh", (d, w) -> mulaiUnduh(item))
                .setNegativeButton("Batal", null)
                .show();
    }

    private void mulaiUnduh(final YtItem item) {
        pbLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Mengambil audio stream...");

        executor.execute(() -> {
            File tmp = null;
            try {
                YtInnertube.AudioStream stream = YtInnertube.getAudioStream(item.videoId);
                final String ext = stream.extension();

                mainHandler.post(() -> tvStatus.setText("Mengunduh audio..."));

                tmp = YtDownloader.downloadToCache(
                        stream.url,
                        getCacheDir(),
                        stream.contentLength,
                        percent -> mainHandler.post(() ->
                                tvStatus.setText("Mengunduh... " + percent + "%"))
                );

                String safeName = item.title.replaceAll("[\\\\/:*?\"<>|]", "_");
                if (safeName.length() > 80) safeName = safeName.substring(0, 80);
                String displayName = safeName + ext;

                YtDownloader.saveAudio(this, tmp, displayName, ext);

                final File finalTmp = tmp;
                mainHandler.post(() -> {
                    pbLoading.setVisibility(View.GONE);
                    tvStatus.setText("Selesai: Music/Dzalmusicka/" + displayName);
                    if (finalTmp != null && finalTmp.exists()) finalTmp.delete();
                });

            } catch (Exception e) {
                final File finalTmp = tmp;
                mainHandler.post(() -> {
                    pbLoading.setVisibility(View.GONE);
                    tvStatus.setText("Gagal unduh: " + e.getMessage());
                    if (finalTmp != null && finalTmp.exists()) finalTmp.delete();
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private class YtAdapter extends BaseAdapter {
        private final List<YtItem> items = new ArrayList<>();

        public void setItems(List<YtItem> list) {
            items.clear();
            if (list != null) items.addAll(list);
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(YtSearchActivity.this)
                        .inflate(R.layout.item_yt_video, parent, false);
            }
            TextView tvTitle = convertView.findViewById(R.id.tvTitle);
            TextView tvSub = convertView.findViewById(R.id.tvSub);

            YtItem it = items.get(position);
            tvTitle.setText(it.title);
            tvSub.setText(it.author + " · " + it.duration);
            return convertView;
        }
    }
}
