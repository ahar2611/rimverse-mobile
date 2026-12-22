package com.rimdroid.premium;

import com.google.gson.JsonObject;
import com.rimdroid.BuildConfig;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Sends one small JSON message to our server and says how it answered. Never on the main thread. */
final class JsonPost {
    private JsonPost() {}

    /** @return the answer's status; an IOException means it didn't get there. */
    static int send(String endpoint, JsonObject body) throws IOException {
        byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection h = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            h.setConnectTimeout(10_000);
            h.setReadTimeout(15_000);
            h.setDoOutput(true);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
            h.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = h.getOutputStream()) { out.write(data); }
            return h.getResponseCode();
        } finally {
            h.disconnect();
        }
    }
}
