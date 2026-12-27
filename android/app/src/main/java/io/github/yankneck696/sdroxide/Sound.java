package io.github.yankneck696.sdroxide;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import java.util.ArrayDeque;

/** Plays the radio, and hears the operator. */
final class Sound {
    private Sound() {}

    /** Receive audio, with enough held back to ride out a network's unevenness. */
    static final class Player {
        private static final int START = TciLink.AUDIO_RATE * 15 / 100;
        private static final int MOST = TciLink.AUDIO_RATE / 2;

        private final ArrayDeque<float[]> queue = new ArrayDeque<>();
        private int held;
        private boolean primed;
        private boolean stopped;
        volatile float gain = 1;

        void start() {
            Thread t = new Thread(this::play, "radio-sound");
            t.setPriority(Thread.MAX_PRIORITY);
            t.start();
        }

        synchronized void add(float[] mono) {
            queue.add(mono);
            held += mono.length;
            // Behind the radio by this much means a stall just ended: catch up.
            if (held > MOST) while (held > START) held -= queue.remove().length;
            notifyAll();
        }

        synchronized void clear() {
            queue.clear();
            held = 0;
            primed = false;
        }

        synchronized void stop() {
            stopped = true;
            notifyAll();
        }

        private synchronized float[] next() {
            while (!stopped) {
                if (held >= START) primed = true;
                if (primed && !queue.isEmpty()) {
                    float[] f = queue.remove();
                    held -= f.length;
                    return f;
                }
                try {
                    if (primed) {
                        // The output still has this much in hand, so a late packet costs nothing.
                        wait(80);
                        if (queue.isEmpty()) primed = false;
                    } else {
                        wait();
                    }
                } catch (InterruptedException e) {
                    return null;
                }
            }
            return null;
        }

        private void play() {
            AudioFormat format = new AudioFormat.Builder().setSampleRate(TciLink.AUDIO_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
            int least = AudioTrack.getMinBufferSize(TciLink.AUDIO_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
            AudioTrack track = new AudioTrack.Builder().setAudioFormat(format)
                    .setAudioAttributes(attributes())
                    .setBufferSizeInBytes(Math.max(least, TciLink.AUDIO_RATE / 10 * 4)).build();
            try {
                track.play();
                for (float[] f; (f = next()) != null; ) {
                    float g = gain;
                    for (int i = 0; i < f.length; i++) f[i] = Math.max(-1, Math.min(1, f[i] * g));
                    track.write(f, 0, f.length, AudioTrack.WRITE_BLOCKING);
                }
            } catch (IllegalStateException e) {
                android.util.Log.w("sdroxide", "sound output lost", e);
            } finally {
                track.release();
            }
        }
    }

    static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    /** The microphone for the length of one over. */
    static final class Mic {
        private static final int BLOCK = 960; // 20 ms
        /**
         * Silence sent ahead of the voice. The radio plays what it is given at once, so this is
         * what keeps an over whole when a packet is late.
         */
        private static final int LEAD_BLOCKS = 7;

        private final TciLink link;
        private volatile boolean onAir;
        private volatile boolean stopped;
        volatile float peak;

        Mic(TciLink link) {
            this.link = link;
        }

        /** Opens the microphone now, so it is warm by the time the radio says it is keyed. */
        @SuppressLint("MissingPermission")
        void start() {
            Thread t = new Thread(this::record, "microphone");
            t.setPriority(Thread.MAX_PRIORITY);
            t.start();
        }

        void onAir() {
            onAir = true;
        }

        void stop() {
            stopped = true;
        }

        @SuppressLint("MissingPermission")
        private void record() {
            int least = AudioRecord.getMinBufferSize(TciLink.AUDIO_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT);
            AudioRecord mic = null;
            boolean led = false;
            float[] block = new float[BLOCK];
            try {
                // VOICE_RECOGNITION is the source Android asks makers to leave unprocessed.
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, TciLink.AUDIO_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
                        Math.max(least, BLOCK * 4 * 4));
                mic.startRecording();
                while (!stopped) {
                    int n = mic.read(block, 0, BLOCK, AudioRecord.READ_BLOCKING);
                    if (n <= 0) break;
                    if (!onAir || stopped) continue;
                    if (!led) {
                        led = true;
                        for (int i = 0; i < LEAD_BLOCKS; i++) link.sendAudio(new float[BLOCK], BLOCK);
                    }
                    float p = 0;
                    for (int i = 0; i < n; i++) p = Math.max(p, Math.abs(block[i]));
                    peak = p;
                    link.sendAudio(block, n);
                }
            } catch (IllegalArgumentException | IllegalStateException | SecurityException e) {
                // No audio goes out, and the radio unkeys for want of it.
                android.util.Log.w("sdroxide", "microphone unavailable", e);
            } finally {
                if (mic != null) mic.release();
            }
        }
    }
}
