package com.home.tvlauncher;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.media.*;
import android.media.projection.MediaProjection;
import android.util.Log;
import android.view.Surface;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

/**
 * Records one card of YouTube's home page while it plays its preview: that part of the picture, and the sound of the
 * YouTube app alone. The microphone is never opened. Everything stays in memory until the end, so that the last
 * moments, when the page may already be changing, can be left out.
 */
@TargetApi(29)
final class Tape {
    private static final int W = 720, H = 400, RATE = 48_000;
    private static final long TAIL = 300_000, LEAST = 5_000_000; // microseconds

    private static final class Sample {
        final byte[] data;
        final long at;
        final boolean key;
        Sample(ByteBuffer b, MediaCodec.BufferInfo i) {
            data = new byte[i.size];
            b.position(i.offset);
            b.get(data);
            at = i.presentationTimeUs;
            key = (i.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
        }
    }

    private final List<Sample> film = new ArrayList<>(), sound = new ArrayList<>();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final MediaCodec coder;
    private final Surface canvas;
    private MediaFormat filmAs, soundAs;
    private AudioRecord ears;
    private Thread listener;
    private volatile boolean listening;
    private volatile int peak;
    private long last;
    private int frames;
    final long began = System.nanoTime();

    Tape(Context c, MediaProjection p) throws IOException {
        MediaFormat f = MediaFormat.createVideoFormat("video/avc", W, H);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 3_500_000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        coder = MediaCodec.createEncoderByType("video/avc");
        try {
            coder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            canvas = coder.createInputSurface();
            coder.start();
        } catch (RuntimeException e) {
            coder.release();
            throw e;
        }
        if (c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) try {
            listen(c, p);
        } catch (Exception e) { // a silent preview is still a preview
            Log.w("TvRecs", "no sound", e);
        }
    }

    private void listen(Context c, MediaProjection p) throws Exception {
        ears = new AudioRecord.Builder()
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                .setBufferSizeInBytes(RATE) // a quarter of a second
                .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(p)
                        .addMatchingUid(c.getPackageManager().getPackageUid(Hero.YOUTUBE, 0)).build())
                .build();
        ears.startRecording();
        listening = true;
        listener = new Thread(() -> {
            MediaCodec aac = null;
            try {
                MediaFormat f = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 2);
                f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                f.setInteger(MediaFormat.KEY_BIT_RATE, 160_000);
                aac = MediaCodec.createEncoderByType("audio/mp4a-latm");
                aac.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                aac.start();
                byte[] pcm = new byte[4096]; // 1024 samples, one AAC frame
                long start = 0, n = 0;
                while (listening) {
                    int got = ears.read(pcm, 0, pcm.length);
                    if (got <= 0) break;
                    for (int i = 1; i < got; i += 64) peak = Math.max(peak, Math.abs(pcm[i]));
                    if (n == 0) start = System.nanoTime() / 1000 - got / 4 * 1_000_000L / RATE;
                    int in = aac.dequeueInputBuffer(100_000);
                    if (in >= 0) {
                        aac.getInputBuffer(in).put(pcm, 0, got);
                        aac.queueInputBuffer(in, 0, got, start + n * 1_000_000 / RATE, 0);
                    }
                    n += got / 4;
                    soundAs = drain(aac, sound, soundAs, 0);
                }
            } catch (IOException | RuntimeException e) {
                Log.w("TvRecs", "sound: " + e);
            } finally {
                if (aac != null) aac.release();
            }
        }, "recs-sound");
        listener.start();
    }

    /** Adds a picture of the screen, of which only the given part is kept. */
    void add(Bitmap screen, Rect part) {
        long now = System.nanoTime();
        if (now - last < 25_000_000) return; // thirty a second are enough
        last = now;
        Canvas c = canvas.lockHardwareCanvas();
        try { c.drawBitmap(screen, part, new Rect(0, 0, W, H), paint); }
        finally { canvas.unlockCanvasAndPost(c); }
        frames++;
        filmAs = drain(coder, film, filmAs, 0);
    }

    private static MediaFormat drain(MediaCodec c, List<Sample> to, MediaFormat as, long wait) {
        MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
        for (int k; (k = c.dequeueOutputBuffer(i, wait)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
            if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) as = c.getOutputFormat();
            if (k < 0) continue;
            if (i.size > 0 && (i.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) to.add(new Sample(c.getOutputBuffer(k), i));
            c.releaseOutputBuffer(k, false);
            if ((i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
        return as;
    }

    /** Ends the recording and writes it. False when it is too short to be worth keeping. */
    boolean finish(File to) {
        long end = System.nanoTime() / 1000 - TAIL;
        listening = false;
        try {
            if (listener != null) listener.join(1000);
            coder.signalEndOfInputStream();
            filmAs = drain(coder, film, filmAs, 200_000);
        } catch (InterruptedException | RuntimeException e) {
            Log.w("TvRecs", "end: " + e);
        } finally {
            if (ears != null) ears.release();
            coder.release();
            canvas.release();
        }
        film.removeIf(s -> s.at > end);
        while (!film.isEmpty() && !film.get(0).key) film.remove(0);
        long lasts = film.isEmpty() ? 0 : film.get(film.size() - 1).at - film.get(0).at;
        Log.i("TvRecs", "recorded " + lasts / 1000 + " ms, " + frames + " frames, sound " + sound.size() + " peak " + peak);
        if (filmAs == null || lasts < LEAST) return false;
        long zero = film.get(0).at;
        sound.removeIf(s -> s.at < zero || s.at > end);
        MediaMuxer m = null;
        try {
            m = new MediaMuxer(to.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int a = m.addTrack(filmAs), b = soundAs != null && !sound.isEmpty() ? m.addTrack(soundAs) : -1;
            m.start();
            int i = 0, j = 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (i < film.size() || b >= 0 && j < sound.size()) { // in order of time
                boolean f = b < 0 || j >= sound.size() || i < film.size() && film.get(i).at <= sound.get(j).at;
                Sample s = f ? film.get(i++) : sound.get(j++);
                info.set(0, s.data.length, s.at - zero, s.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                m.writeSampleData(f ? a : b, ByteBuffer.wrap(s.data), info);
            }
            m.stop();
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w("TvRecs", "write: " + e);
            to.delete();
            return false;
        } finally {
            if (m != null) m.release();
        }
    }
}
