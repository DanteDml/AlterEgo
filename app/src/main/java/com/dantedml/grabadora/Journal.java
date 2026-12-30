package com.dantedml.grabadora;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.*;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Copia de seguridad de la grabación en curso. Un MP4 sin cerrar no se puede abrir, así que cada
 * fragmento se guarda también aquí; si la app muere, con esto se vuelve a armar el video.
 */
class Journal {
    private static final int VIDEO_FORMAT = 0, AUDIO_FORMAT = 1, VIDEO = 2, AUDIO = 3;
    static volatile File current;

    private DataOutputStream out;
    private long flushed;
    private final java.util.concurrent.ExecutorService disk =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final File file;

    static File folder(Context c) {
        File f = new File(c.getFilesDir(), "recuperacion");
        f.mkdirs();
        return f;
    }

    /** pending es el MP4 incompleto de la galería, para borrarlo al recuperar. */
    Journal(Context c, Uri pending) {
        file = new File(folder(c), System.currentTimeMillis() + ".dat");
        current = file;
        try {
            out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file), 1 << 18));
            out.writeUTF(pending.toString());
        } catch (IOException e) {
            out = null;
        }
    }

    void format(boolean video, MediaFormat f) {
        disk.execute(() -> writeFormat(video, f));
    }

    private void writeFormat(boolean video, MediaFormat f) {
        if (out == null) return;
        try {
            out.writeByte(video ? VIDEO_FORMAT : AUDIO_FORMAT);
            out.writeInt(f.getInteger(video ? MediaFormat.KEY_WIDTH : MediaFormat.KEY_SAMPLE_RATE));
            out.writeInt(f.getInteger(video ? MediaFormat.KEY_HEIGHT : MediaFormat.KEY_CHANNEL_COUNT));
            for (String key : new String[]{"csd-0", "csd-1"}) {
                ByteBuffer b = f.getByteBuffer(key);
                out.writeInt(b == null ? 0 : b.remaining());
                if (b != null) write(b.duplicate());
            }
            out.flush();
        } catch (IOException e) {
            stopWriting();
        }
    }

    void sample(boolean video, ByteBuffer data, MediaCodec.BufferInfo info) {
        byte[] bytes = new byte[info.size];
        ByteBuffer copy = data.duplicate();
        copy.limit(info.offset + info.size);
        copy.position(info.offset);
        copy.get(bytes);
        long time = info.presentationTimeUs;
        int flags = info.flags;
        disk.execute(() -> writeSample(video, time, flags, bytes));
    }

    private void writeSample(boolean video, long time, int flags, byte[] bytes) {
        if (out == null) return;
        try {
            out.writeByte(video ? VIDEO : AUDIO);
            out.writeLong(time);
            out.writeInt(flags);
            out.writeInt(bytes.length);
            out.write(bytes);
            // A disco cada medio segundo, no en cada cuadro
            if (System.nanoTime() - flushed > 500_000_000L) {
                out.flush();
                flushed = System.nanoTime();
            }
        } catch (IOException e) {
            // Sin espacio: la grabación sigue, solo se pierde la copia de seguridad
            stopWriting();
        }
    }

    private void write(ByteBuffer b) throws IOException {
        byte[] bytes = new byte[b.remaining()];
        b.get(bytes);
        out.write(bytes);
    }

    private void stopWriting() {
        try { out.close(); } catch (IOException ignored) { }
        out = null;
    }

    /** keep = true conserva la copia para recuperarla después. */
    void close(boolean keep) {
        disk.shutdown();
        try {
            disk.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) { }
        if (out != null) stopWriting();
        if (!keep) file.delete();
        current = null;
    }

    static File[] damaged(Context c) {
        File[] all = folder(c).listFiles((dir, name) -> current == null || !name.equals(current.getName()));
        return all == null ? new File[0] : all;
    }

    static void discard(Context c, File file) {
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            Videos.delete(c, Uri.parse(in.readUTF()));
        } catch (Exception ignored) { }
        file.delete();
    }

    /** Arma un MP4 con todo lo que se alcanzó a guardar. Devuelve false si no hay nada útil. */
    static boolean recover(Context c, File file) {
        Uri uri = Videos.create(c, "AlterEgo_recuperado_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(file.lastModified())) + ".mp4");
        if (uri == null) return false;

        MediaMuxer muxer = null;
        int samples = 0;
        boolean saved = false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
             ParcelFileDescriptor target = c.getContentResolver().openFileDescriptor(uri, "rw")) {
            in.readUTF();
            muxer = new MediaMuxer(target.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int video = -1, audio = -1;
            boolean started = false;
            try {
                while (true) {
                    int type = in.readByte();
                    if (type == VIDEO_FORMAT || type == AUDIO_FORMAT) {
                        int a = in.readInt(), b = in.readInt();
                        MediaFormat f = type == VIDEO_FORMAT ? MediaFormat.createVideoFormat("video/avc", a, b)
                                : MediaFormat.createAudioFormat("audio/mp4a-latm", a, b);
                        for (String key : new String[]{"csd-0", "csd-1"}) {
                            byte[] data = read(in, in.readInt());
                            if (data.length > 0) f.setByteBuffer(key, ByteBuffer.wrap(data));
                        }
                        if (type == VIDEO_FORMAT) video = muxer.addTrack(f);
                        else audio = muxer.addTrack(f);
                    } else {
                        long time = in.readLong();
                        int flags = in.readInt();
                        byte[] data = read(in, in.readInt());
                        if (!started) {
                            muxer.start();
                            started = true;
                        }
                        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                        info.set(0, data.length, time, flags);
                        int track = type == VIDEO ? video : audio;
                        if (track >= 0) {
                            muxer.writeSampleData(track, ByteBuffer.wrap(data), info);
                            samples++;
                        }
                    }
                }
            } catch (EOFException end) {
                // El archivo termina donde se cortó la grabación
            }
            if (samples > 0) {
                muxer.stop();
                saved = true;
            }
        } catch (Exception ignored) {
        } finally {
            if (muxer != null) muxer.release();
        }
        if (!saved) {
            Videos.delete(c, uri);
            return false;
        }
        Videos.publish(c, uri);
        discard(c, file);
        return true;
    }

    private static byte[] read(DataInputStream in, int size) throws IOException {
        if (size < 0 || size > 8_000_000) throw new EOFException();
        byte[] data = new byte[size];
        in.readFully(data);
        return data;
    }
}
