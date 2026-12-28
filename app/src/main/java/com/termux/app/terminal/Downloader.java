package com.termux.app.terminal;

import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Fetches themes and fonts, only when the user asks for them. */
public final class Downloader {
    /** For files on the device, so that they do not wait for a slow connection. */
    public static final ExecutorService LOCAL = Executors.newSingleThreadExecutor();
    public static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    public static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Progress {
        /** @return Whether to go on. */
        boolean onBytes(long bytes);
    }

    interface Opener {
        InputStream open(String url) throws IOException;
    }

    /** Replaced in tests. */
    static Opener opener = Downloader::open;

    private Downloader() {}

    private static InputStream open(String url) throws IOException {
        if (!url.startsWith("https://")) throw new IOException("Not a secure address");
        // Redirects never leave https.
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "DroidTerm");
        int status = connection.getResponseCode();
        if (status != HttpURLConnection.HTTP_OK) {
            connection.disconnect();
            throw new IOException("HTTP " + status);
        }
        return connection.getInputStream();
    }

    /** Write to a new file. The caller removes it after a failure. */
    static void fetch(String url, File target, long limit, Progress progress) throws IOException {
        try (InputStream in = opener.open(url)) {
            copy(in, target, limit, progress);
        }
    }

    static void copy(InputStream in, File target, long limit, Progress progress) throws IOException {
        try (FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            long total = 0;
            for (int n; (n = in.read(buffer)) > 0; ) {
                total += n;
                if (total > limit) throw new IOException("File is too large");
                out.write(buffer, 0, n);
                if (progress != null && !progress.onBytes(total)) throw new IOException("Cancelled");
            }
        }
    }

    static void makeDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create " + directory);
    }
}
