
package com.lythar.suboverlay;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public class TranslationRouter {

    public interface Callback {
        void onResult(String translatedText, String sourceUsed);
        void onAllFailed(String originalText);
    }

    private static final int CACHE_MAX_ENTRIES = 100;
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);

    private static final Map<String, String> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(CACHE_MAX_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_MAX_ENTRIES;
                }
            }
    );

    public static void translateEnToTr(
            String englishText,
            String libreTranslateUrl,
            String myMemoryEmail,
            Callback callback) {

        if (englishText == null || englishText.trim().isEmpty()) {
            callback.onAllFailed("");
            return;
        }

        final String cleanText = englishText.trim();
        String cached = CACHE.get(cleanText);
        if (cached != null) {
            callback.onResult(cached, "Cache");
            return;
        }

        EXECUTOR.execute(() -> {
            String tr = tryMyMemory(cleanText, myMemoryEmail);
            if (tr != null && !tr.isEmpty()) {
                CACHE.put(cleanText, tr);
                callback.onResult(tr, "MyMemory");
                return;
            }

            if (libreTranslateUrl != null && !libreTranslateUrl.trim().isEmpty()) {
                tr = tryLibreTranslate(libreTranslateUrl.trim(), cleanText);
                if (tr != null && !tr.isEmpty()) {
                    CACHE.put(cleanText, tr);
                    callback.onResult(tr, "LibreTranslate");
                    return;
                }
            }

            callback.onAllFailed(cleanText);
        });
    }

    private static String tryMyMemory(String text, String email) {
        HttpURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(text, "UTF-8");
            String urlStr = "https://api.mymemory.translated.net/get?q=" + encoded + "&langpair=en|tr";
            if (email != null && !email.trim().isEmpty()) {
                urlStr += "&de=" + URLEncoder.encode(email.trim(), "UTF-8");
            }

            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "TiktokTrOverlay/1.1");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(5000);

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            String body = readAll(conn);
            JSONObject root = new JSONObject(body);
            int status = root.optInt("responseStatus", 200);
            if (status != 200) {
                return null;
            }

            JSONObject data = root.optJSONObject("responseData");
            if (data == null) return null;

            String translated = data.optString("translatedText", "").trim();
            if (translated.isEmpty()
                    || translated.equalsIgnoreCase("INVALID LANGUAGE PAIR")
                    || translated.toUpperCase().startsWith("MYMEMORY WARNING")) {
                return null;
            }
            return translated;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String tryLibreTranslate(String endpoint, String text) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "TiktokTrOverlay/1.1");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(6000);
            conn.setDoOutput(true);

            JSONObject payload = new JSONObject();
            payload.put("q", text);
            payload.put("source", "en");
            payload.put("target", "tr");
            payload.put("format", "text");

            byte[] outBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(outBytes);
            }

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            String body = readAll(conn);
            JSONObject resp = new JSONObject(body);
            String translated = resp.optString("translatedText", "").trim();
            return translated.isEmpty() ? null : translated;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
