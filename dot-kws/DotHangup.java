import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Looper;
import android.system.Os;
import com.k2fsa.sherpa.onnx.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One child per Dot call. Only sends a ready byte and an exit code to the owner. */
public final class DotHangup {
    static final int SAMPLE_RATE = 16000;
    static final int FRAME_SAMPLES = 1280;
    static final int MIN_BUFFER_BYTES = 32000;
    static final int STARTUP_SILENCE_LIMIT = 12;
    static final int STARTUP_NULL_CONFIG_FRAMES = 5;
    static final int ACTIVE_CHECK_INTERVAL = 10;
    static final int ACTIVE_SILENCE_LIMIT = 3;

    enum MicDecision { CONTINUE, SEND_READY, SKIP_FEED, ABORT }

    static boolean validOwner(int owner, int ppid) {
        return owner > 1 && owner == ppid;
    }

    static final class MicSilenceGuard {
        boolean readySent;
        int startupSilenced;
        int startupNulls;
        int activeSilenced;

        boolean shouldQueryConfig(int frame) {
            return !readySent || frame % ACTIVE_CHECK_INTERVAL == 0;
        }

        MicDecision onConfig(int frame, Boolean silenced) {
            if (!readySent) {
                if (Boolean.FALSE.equals(silenced)) {
                    readySent = true;
                    startupSilenced = 0;
                    startupNulls = 0;
                    activeSilenced = 0;
                    return MicDecision.SEND_READY;
                }
                if (Boolean.TRUE.equals(silenced)) {
                    return ++startupSilenced >= STARTUP_SILENCE_LIMIT
                            ? MicDecision.ABORT : MicDecision.SKIP_FEED;
                }
                if (startupSilenced == 0 && ++startupNulls >= STARTUP_NULL_CONFIG_FRAMES) {
                    readySent = true;
                    return MicDecision.SEND_READY;
                }
                if (startupSilenced > 0 && startupSilenced + ++startupNulls >= STARTUP_SILENCE_LIMIT) {
                    return MicDecision.ABORT;
                }
                return startupSilenced > 0 ? MicDecision.SKIP_FEED : MicDecision.CONTINUE;
            }
            if (Boolean.TRUE.equals(silenced)) {
                return ++activeSilenced >= ACTIVE_SILENCE_LIMIT
                        ? MicDecision.ABORT : MicDecision.SKIP_FEED;
            }
            activeSilenced = 0;
            return MicDecision.CONTINUE;
        }
    }

    private static Context shellContext() throws Exception {
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        Context system = (Context) at.getMethod("getSystemContext").invoke(thread);
        return new ContextWrapper(system.createPackageContext("com.android.shell", 0)) {
            public String getOpPackageName() { return "com.android.shell"; }
            public AttributionSource getAttributionSource() {
                return new AttributionSource.Builder(Os.getuid()).setPackageName(getOpPackageName()).build();
            }
        };
    }

    private static int listen(int owner, boolean gated) throws Exception {
        if (!validOwner(owner, Os.getppid())) return 1;
        Context context = shellContext();
        KeywordSpotterConfig config = new KeywordSpotterConfig();
        OnlineModelConfig model = config.getModelConfig();
        model.setTokens("tokens.txt");
        model.getTransducer().setEncoder("encoder.onnx");
        model.getTransducer().setDecoder("decoder.onnx");
        model.getTransducer().setJoiner("joiner.onnx");
        config.setKeywordsFile("words.txt");
        config.setKeywordsThreshold(0.22f);
        config.setKeywordsScore(1.8f);
        KeywordSpotter kws = null;
        OnlineStream stream = null;
        final Object micLock = new Object();
        final AudioRecord[] activeMic = new AudioRecord[1];
        final AtomicBoolean stopRequested = new AtomicBoolean();
        try {
            kws = new KeywordSpotter(null, config);
            stream = kws.createStream("");
            // Loading the model can overlap ringing. Only the owner may authorize capture.
            if (gated) {
                if (System.in.read() != 'M') return 1;
                if (!validOwner(owner, Os.getppid())) return 1;
                Thread stdinWatcher = new Thread(() -> {
                    try {
                        // Owner closes stdin (EOF) or writes any stop byte to end capture cleanly.
                        System.in.read();
                    } catch (Throwable ignored) {
                    } finally {
                        stopRequested.set(true);
                        synchronized (micLock) {
                            AudioRecord current = activeMic[0];
                            if (current != null) {
                                try { current.stop(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }, "dot-kws-stdin");
                stdinWatcher.setDaemon(true);
                stdinWatcher.start();
            }
            if (stopRequested.get() || !validOwner(owner, Os.getppid())) return 1;
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return 1;
            AudioRecord mic = new AudioRecord.Builder().setContext(context)
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(MIN_BUFFER_BYTES, minBuf * 2)).build();
            synchronized (micLock) {
                activeMic[0] = mic;
            }
            if (mic.getState() != AudioRecord.STATE_INITIALIZED
                    || stopRequested.get() || !validOwner(owner, Os.getppid())) return 1;
            mic.startRecording();
            if (stopRequested.get() || mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return 1;
            short[] pcm = new short[FRAME_SAMPLES];
            float[] samples = new float[pcm.length];
            MicSilenceGuard silenceGuard = new MicSilenceGuard();
            for (int frame = 0; !stopRequested.get() && validOwner(owner, Os.getppid()); frame++) {
                int n = mic.read(pcm, 0, pcm.length, AudioRecord.READ_BLOCKING);
                if (n <= 0 || stopRequested.get()) return 1;
                if (silenceGuard.shouldQueryConfig(frame)) {
                    AudioRecordingConfiguration active = mic.getActiveRecordingConfiguration();
                    Boolean silenced = active == null ? null : active.isClientSilenced();
                    MicDecision decision = silenceGuard.onConfig(frame, silenced);
                    if (decision == MicDecision.ABORT) return 1;
                    if (decision == MicDecision.SEND_READY) {
                        System.out.write('R');
                        System.out.flush();
                    } else if (decision == MicDecision.SKIP_FEED) {
                        continue;
                    }
                }
                for (int i = 0; i < n; i++) samples[i] = pcm[i] / 32768f;
                stream.acceptWaveform(n == samples.length ? samples : java.util.Arrays.copyOf(samples, n), SAMPLE_RATE);
                while (kws.isReady(stream)) {
                    kws.decode(stream);
                    KeywordSpotterResult result = kws.getResult(stream);
                    if (result != null && "挂断电话".equals(result.getKeyword())) return 42;
                }
            }
            return 1;
        } finally {
            synchronized (micLock) {
                AudioRecord mic = activeMic[0];
                activeMic[0] = null;
                if (mic != null) {
                    try {
                        if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop();
                    } catch (Throwable ignored) {}
                    try { mic.release(); } catch (Throwable ignored) {}
                }
            }
            if (stream != null) {
                try { stream.release(); } catch (Throwable ignored) {}
            }
            if (kws != null) {
                try { kws.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void runAndExit(String[] args, boolean gated) {
        int code = 1;
        try {
            if (args != null && args.length >= 1) {
                code = listen(Integer.parseInt(args[0]), gated);
            }
        } catch (Throwable ignored) {
            code = 1;
        } finally {
            System.exit(code);
        }
    }

    public static void main(String[] args) {
        runAndExit(args, false);
    }

    public static final class Gated {
        public static void main(String[] args) {
            runAndExit(args, true);
        }
    }
}
