package com.dzalmusicka.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

public final class YtInnertube {

    private static final String KEY = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w";
    private static final String SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?key=" + KEY;
    private static final String PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?key=" + KEY;
    private static final String CLIENT_VERSION = "19.09.37";
    private static final String UA = "com.google.android.youtube/19.09.37 (Linux; U; Android 11) gzip";

    private YtInnertube() {}

    private static JSONObject clientContext() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "ANDROID");
        client.put("clientVersion", CLIENT_VERSION);
        client.put("androidSdkVersion", 30);
        client.put("hl", "id");
        client.put("gl", "US");
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        return ctx;
    }

    private static String post(String urlStr, JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept-Encoding", "gzip");

        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(payload.length);
        OutputStream os = conn.getOutputStream();
        os.write(payload);
        os.close();

        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code);
        }

        InputStream is = conn.getInputStream();
        if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) {
            is = new GZIPInputStream(is);
        }
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        conn.disconnect();
        return sb.toString();
    }

    public static List<YtItem> search(String query) throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", clientContext());
        body.put("query", query);
        String resp = post(SEARCH_URL, body);

        JSONObject root = new JSONObject(resp);
        List<YtItem> out = new ArrayList<>();

        JSONObject contents = root.optJSONObject("contents");
        if (contents == null) return out;
        JSONObject twoCol = contents.optJSONObject("twoColumnSearchResultsRenderer");
        if (twoCol == null) return out;
        JSONObject primary = twoCol.optJSONObject("primaryContents");
        if (primary == null) return out;
        JSONObject sectionList = primary.optJSONObject("sectionListRenderer");
        if (sectionList == null) return out;
        JSONArray sections = sectionList.optJSONArray("contents");
        if (sections == null) return out;

        for (int i = 0; i < sections.length(); i++) {
            JSONObject sec = sections.optJSONObject(i);
            if (sec == null) continue;
            JSONObject itemSection = sec.optJSONObject("itemSectionRenderer");
            if (itemSection == null) continue;
            JSONArray items = itemSection.optJSONArray("contents");
            if (items == null) continue;

            for (int j = 0; j < items.length(); j++) {
                JSONObject it = items.optJSONObject(j);
                if (it == null) continue;
                JSONObject vr = it.optJSONObject("videoRenderer");
                if (vr == null) continue;

                String vid = vr.optString("videoId", "");
                if (vid.isEmpty()) continue;

                String title = "";
                JSONObject titleObj = vr.optJSONObject("title");
                if (titleObj != null) {
                    JSONArray runs = titleObj.optJSONArray("runs");
                    if (runs != null && runs.length() > 0) {
                        title = runs.optJSONObject(0).optString("text", "");
                    }
                }

                String author = "";
                JSONObject owner = vr.optJSONObject("ownerText");
                if (owner != null) {
                    JSONArray runs = owner.optJSONArray("runs");
                    if (runs != null && runs.length() > 0) {
                        author = runs.optJSONObject(0).optString("text", "");
                    }
                }

                String duration = "";
                JSONObject lenText = vr.optJSONObject("lengthText");
                if (lenText != null) duration = lenText.optString("simpleText", "");

                out.add(new YtItem(vid, title, author, duration));
            }
        }
        return out;
    }

    public static final class AudioStream {
        public final String url;
        public final String mime;
        public final int bitrate;
        public final long contentLength;

        public AudioStream(String url, String mime, int bitrate, long contentLength) {
            this.url = url;
            this.mime = mime;
            this.bitrate = bitrate;
            this.contentLength = contentLength;
        }

        public String extension() {
            if (mime.startsWith("audio/mp4")) return ".m4a";
            if (mime.startsWith("audio/webm")) return ".webm";
            if (mime.startsWith("audio/opus")) return ".opus";
            return ".m4a";
        }
    }

    public static AudioStream getAudioStream(String videoId) throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", clientContext());
        body.put("videoId", videoId);
        String resp = post(PLAYER_URL, body);

        JSONObject root = new JSONObject(resp);
        JSONObject streaming = root.optJSONObject("streamingData");
        if (streaming == null) {
            throw new IOException("Stream tidak tersedia (video dibatasi/butuh sign-in).");
        }

        JSONArray adaptive = streaming.optJSONArray("adaptiveFormats");
        if (adaptive == null) throw new IOException("adaptiveFormats kosong");

        JSONObject bestM4a = null;
        int bestM4aBitrate = -1;
        JSONObject bestAny = null;
        int bestAnyBitrate = -1;

        for (int i = 0; i < adaptive.length(); i++) {
            JSONObject f = adaptive.optJSONObject(i);
            if (f == null) continue;
            String mime = f.optString("mimeType", "");
            if (!mime.startsWith("audio/")) continue;
            String url = f.optString("url", "");
            if (url.isEmpty()) continue;
            int br = f.optInt("bitrate", 0);

            if (mime.startsWith("audio/mp4")) {
                if (br > bestM4aBitrate) {
                    bestM4aBitrate = br;
                    bestM4a = f;
                }
            }
            if (br > bestAnyBitrate) {
                bestAnyBitrate = br;
                bestAny = f;
            }
        }

        JSONObject chosen = bestM4a != null ? bestM4a : bestAny;
        if (chosen == null) throw new IOException("Tidak ada audio stream.");

        return new AudioStream(
                chosen.optString("url"),
                chosen.optString("mimeType", "audio/mp4"),
                chosen.optInt("bitrate", 0),
                chosen.optLong("contentLength", -1L)
        );
    }
}
