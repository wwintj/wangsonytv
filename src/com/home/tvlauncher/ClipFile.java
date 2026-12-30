package com.home.tvlauncher;

import android.media.MediaDataSource;
import android.util.Log;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ConcurrentHashMap;

/** A clip saved on disk that can still be growing: the player reads the start while the rest downloads. */
final class ClipFile extends MediaDataSource {
    private final File file;
    private final String url;
    private long have, total = -1;
    private RandomAccessFile reader;
    private boolean closed, failed;
    /** One lock per file, so two downloads never append to the same one. */
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();

    ClipFile(File file, String url) {
        this.file = file;
        this.url = url;
        have = file.length();
        File done = new File(file.getPath() + ".done"); // marks a complete download
        if (done.exists()) total = have;
    }

    synchronized boolean complete() { return total >= 0 && have >= total; }

    synchronized long saved() { return have; }

    /** Downloads, continuing where an earlier attempt stopped, until {@code limit} bytes are on disk. */
    void fetch(long limit) {
        synchronized (LOCKS.computeIfAbsent(file.getPath(), k -> new Object())) {
            synchronized (this) {
                have = file.length();
                notifyAll();
                if (closed || complete() || have >= limit) return;
            }
            download(limit);
        }
    }

    boolean sameAs(ClipFile f) { return file.equals(f.file); }

    void stop() {
        try { close(); } catch (IOException ignored) { }
    }

    private void download(long limit) {
        HttpURLConnection h = null;
        long t0 = System.currentTimeMillis(), from = have;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            h.setRequestProperty("Range", "bytes=" + from + "-");
            if (h.getResponseCode() == 416 && from > 0) { // nothing left: it was already complete
                synchronized (this) { total = from; notifyAll(); }
                new File(file.getPath() + ".done").createNewFile();
                return;
            }
            if (h.getResponseCode() != 206) throw new IOException("HTTP " + h.getResponseCode());
            synchronized (this) { total = from + h.getContentLengthLong(); }
            try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(file, true)) {
                byte[] buf = new byte[32768];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    synchronized (this) {
                        have += n;
                        notifyAll();
                        if (closed || have >= limit) break;
                    }
                }
            }
            if (complete()) new File(file.getPath() + ".done").createNewFile();
            Log.i("TvHero", "fetched " + ((have - from) >> 10) + " KB in " + (System.currentTimeMillis() - t0) + " ms");
        } catch (IOException e) {
            Log.w("TvHero", "download: " + e);
            synchronized (this) { failed = true; notifyAll(); }
        } finally {
            if (h != null) h.disconnect();
        }
    }

    @Override public int readAt(long pos, byte[] b, int off, int size) throws IOException {
        if (size == 0) return 0;
        synchronized (this) {
            while (!closed && !failed && have <= pos && !(total >= 0 && pos >= total)) {
                try {
                    wait(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return -1;
                }
            }
            if (closed || have <= pos) return -1;
            if (reader == null) reader = new RandomAccessFile(file, "r");
            reader.seek(pos);
            return reader.read(b, off, (int) Math.min(size, have - pos));
        }
    }

    @Override public synchronized long getSize() { return total; }

    @Override public synchronized void close() throws IOException {
        closed = true;
        notifyAll();
        if (reader != null) { reader.close(); reader = null; }
    }
}
