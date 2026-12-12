import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

public class VDisplayHelperTest {
    private static final VDisplayHelper.Box START = new VDisplayHelper.Box(90, 10, 110, 30);
    private static final VDisplayHelper.Box NEW = new VDisplayHelper.Box(190, 10, 210, 30);
    private static final VDisplayHelper.Box EFFORT = new VDisplayHelper.Box(240, 500, 260, 520);
    private static final VDisplayHelper.Box CLOSE = new VDisplayHelper.Box(780, 500, 820, 520);
    private static final VDisplayHelper.Box DONE = new VDisplayHelper.Box(680, 500, 720, 520);
    private static final VDisplayHelper.Box END = new VDisplayHelper.Box(880, 500, 920, 520);
    private static final VDisplayHelper.Box SLIDER = new VDisplayHelper.Box(0, 600, 1000, 640);

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static VDisplayHelper.UiSnapshot effort(String level) {
        VDisplayHelper.UiSnapshot snap = new VDisplayHelper.UiSnapshot();
        snap.effortBtn = EFFORT;
        snap.effortLevel = level;
        snap.endBtn = END;
        return snap;
    }

    private static VDisplayHelper.UiSnapshot slider(String level) {
        VDisplayHelper.UiSnapshot snap = new VDisplayHelper.UiSnapshot();
        snap.sliderBar = SLIDER;
        snap.sliderLabelLevel = level;
        snap.closeBtn = CLOSE;
        return snap;
    }

    private static VDisplayHelper.UiSnapshot home(boolean existing, boolean hasNewButton) {
        VDisplayHelper.UiSnapshot snap = new VDisplayHelper.UiSnapshot();
        snap.startBtn = START;
        snap.inExistingChat = existing;
        snap.newChatBtn = hasNewButton ? NEW : null;
        return snap;
    }

    private static final class FakeUi implements VDisplayHelper.VoiceUi {
        final List<Integer> taps = new ArrayList<>();
        final List<Integer> tapYs = new ArrayList<>();
        final List<Long> scanTimes = new ArrayList<>();
        final List<VDisplayHelper.ScanMode> scanModes = new ArrayList<>();
        final List<Long> waitSeqs = new ArrayList<>();
        long time;
        long seq;
        long stopAt = Long.MAX_VALUE;
        Supplier<VDisplayHelper.UiSnapshot> current;
        Supplier<VDisplayHelper.VoiceService> service = () -> VDisplayHelper.VoiceService.INACTIVE;
        boolean tapDispatched = true;
        boolean rejectStart;
        BiConsumer<Integer, Integer> onTap = (x, y) -> {};

        FakeUi(Supplier<VDisplayHelper.UiSnapshot> current) { this.current = current; }
        public VDisplayHelper.UiSnapshot snapshot() { return snapshot(VDisplayHelper.ScanMode.FULL); }
        public VDisplayHelper.UiSnapshot snapshot(VDisplayHelper.ScanMode mode) {
            scanTimes.add(time);
            scanModes.add(mode);
            return current.get();
        }
        public VDisplayHelper.VoiceService probeVoiceService() { return service.get(); }
        public boolean tap(int x, int y) { taps.add(x); tapYs.add(y); onTap.accept(x, y); return tapDispatched; }
        public VDisplayHelper.TapResult startVoice(Object node, VDisplayHelper.Box box) {
            return rejectStart ? VDisplayHelper.TapResult.NOT_SUBMITTED : VDisplayHelper.VoiceUi.super.startVoice(node, box);
        }
        public boolean stopped() { return time >= stopAt; }
        public long now() { return time; }
        public long eventSeq() { return seq; }
        public void pause(long milliseconds) { time += milliseconds; }
        public void waitChange(long sinceSeq, long milliseconds) {
            waitSeqs.add(sinceSeq);
            pause(milliseconds);
        }
    }

    private static void labels() {
        for (String desc : List.of("调整强度。已选择极高。", "Adjust effort. Selected Extra High.",
                "Effort. Selected Extra High.", "模型：GPT-6.2 Sol，强度：极高")) {
            equal(true, VDisplayHelper.isEffortButtonDesc(desc));
            equal("xhigh", VDisplayHelper.parseEffortButtonLevel(desc));
        }
        for (String desc : List.of("模型：GPT-5.2 Pro，强度：极高", "Model: GPT-6.2 Pro, Effort: Extra High",
                "Model: GPT-6.2 PRO, Effort：Extra High", "Model: GPT-6.2 Pro, Strength: Extra High")) {
            equal(true, VDisplayHelper.isEffortButtonDesc(desc));
            equal("pro", VDisplayHelper.parseEffortButtonLevel(desc));
        }
        equal("pro", VDisplayHelper.parseEffortButtonLevel("模型：GPT-6.2 Sol，强度：Pro"));
        equal("unknown", VDisplayHelper.parseEffortButtonLevel("Model: GPT-6.2 Other, Effort: Extra High"));
        equal("unknown", VDisplayHelper.parseEffortButtonLevel("Model: GPT-6.2 Sol, Effort: Extra High unavailable"));
        equal("unknown", VDisplayHelper.parseEffortButtonLevel("模型：高或中，强度:未知"));
        equal("lower", VDisplayHelper.parseEffortButtonLevel("调整强度。已选择即时。"));
        equal(false, VDisplayHelper.isEffortButtonDesc("模型：GPT-5.2 Pro"));
        equal(false, VDisplayHelper.isEffortButtonDesc(null));
        equal("unknown", VDisplayHelper.parseEffortButtonLevel(null));
        equal("pro", VDisplayHelper.parseLevel("Adjust effort. Selected 6 Pro."));
        equal("pro", VDisplayHelper.parseLevel("Adjust effort. 7.1 Pro\nExtra High"));
        equal("xhigh", VDisplayHelper.parseLevel("Adjust effort. 7.1 Extra High"));
        equal("xhigh", VDisplayHelper.parseLevel("调整强度。已选择 6 极高"));
        equal("xhigh", VDisplayHelper.parseLevel("Extra-high"));
        equal("lower", VDisplayHelper.parseLevel("即时"));
        equal("unknown", VDisplayHelper.parseLevel("Approach"));
        equal("unknown", VDisplayHelper.parseLevel(null));
        equal(true, VDisplayHelper.isSliderLabelText("6\u00a0Pro"));
        equal(true, VDisplayHelper.isSliderLabelText("Extra High"));
        equal(false, VDisplayHelper.isSliderLabelText("Select an intelligence level"));

        VDisplayHelper.Box above = new VDisplayHelper.Box(100, 530, 180, 570);
        VDisplayHelper.Box outside = new VDisplayHelper.Box(1100, 530, 1200, 570);
        VDisplayHelper.UiSnapshot snap = slider("unknown");
        snap.resolveSliderLabel(List.of(above, above, outside), List.of("6 极高", "6 极高", "6 pro"));
        equal("xhigh", snap.sliderLabelLevel);
        snap.resolveSliderLabel(List.of(above, above), List.of("6 极高", "6 pro"));
        equal("ambiguous", snap.sliderLabelLevel);
        snap.resolveSliderLabel(List.of(above, above), List.of("low", "medium"));
        equal("ambiguous", snap.sliderLabelLevel);
    }

    private static void effortFlow() throws Exception {
        FakeUi ui = new FakeUi(() -> effort("xhigh"));
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(ui, 8000));
        equal(List.of(), ui.taps);

        FakeUi seeded = new FakeUi(() -> { throw new AssertionError("unexpected extra snapshot"); });
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(seeded, 8000, effort("xhigh")));
        equal(List.of(), seeded.scanTimes);
        equal(0L, seeded.now());

        VDisplayHelper.UiSnapshot safeChoice = slider("lower");
        safeChoice.sliderXhighNode = new Object();
        safeChoice.sliderXhighBox = new VDisplayHelper.Box(710, 601, 740, 639);
        FakeUi switched = new FakeUi(() -> safeChoice);
        switched.onTap = (x, y) -> {
            if (x == safeChoice.sliderXhighBox.cx()) switched.current = () -> slider("xhigh");
            if (x == CLOSE.cx()) switched.current = () -> effort("xhigh");
        };
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(switched, 8000));
        equal(List.of(safeChoice.sliderXhighBox.cx(), CLOSE.cx()), switched.taps);

        for (String level : List.of("ambiguous", "unknown", "lower")) {
            FakeUi uncertain = new FakeUi(() -> slider(level));
            uncertain.onTap = (x, y) -> {
                if (x == CLOSE.cx()) uncertain.current = () -> effort("xhigh");
            };
            equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(uncertain, 8000));
            equal(List.of(CLOSE.cx()), uncertain.taps);
        }

        FakeUi stuckPro = new FakeUi(() -> slider("pro"));
        equal(VDisplayHelper.EffortResult.UNSAFE, VDisplayHelper.ensureVoiceEffortXhigh(stuckPro, 8000));
        equal(List.of(CLOSE.cx()), stuckPro.taps);

        VDisplayHelper.UiSnapshot legacyLower = effort("lower");
        legacyLower.legacyEffort = true;
        FakeUi vanishing = new FakeUi(() -> legacyLower);
        vanishing.onTap = (x, y) -> vanishing.current = VDisplayHelper.UiSnapshot::new;
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(vanishing, 2500));
        equal(List.of(EFFORT.cx()), vanishing.taps);

        VDisplayHelper.UiSnapshot config = effort("unknown");
        config.hasConfigTitle = config.hasReasoningEffortLabel = true;
        config.doneBtn = DONE;
        config.closeBtn = CLOSE;
        FakeUi modern = new FakeUi(() -> effort("pro"));
        modern.onTap = (x, y) -> {
            if (x == EFFORT.cx()) modern.current = () -> config;
        };
        equal(VDisplayHelper.EffortResult.UNSAFE, VDisplayHelper.ensureVoiceEffortXhigh(modern, 8000));
        equal(List.of(), modern.taps);

        VDisplayHelper.UiSnapshot lateProConfig = effort("pro");
        lateProConfig.hasConfigTitle = lateProConfig.hasReasoningEffortLabel = true;
        lateProConfig.doneBtn = DONE;
        FakeUi latePro = new FakeUi(() -> legacyLower);
        latePro.onTap = (x, y) -> latePro.current = x == EFFORT.cx() ? () -> lateProConfig : () -> effort("lower");
        equal(VDisplayHelper.EffortResult.UNSAFE, VDisplayHelper.ensureVoiceEffortXhigh(latePro, 8000));
        equal(List.of(EFFORT.cx(), DONE.cx()), latePro.taps);

        FakeUi modernClose = new FakeUi(() -> config);
        config.doneBtn = null;
        modernClose.onTap = (x, y) -> modernClose.current = () -> config;
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(modernClose, 8000));
        equal(List.of(CLOSE.cx()), modernClose.taps);

        FakeUi cancelled = new FakeUi(VDisplayHelper.UiSnapshot::new);
        cancelled.stopAt = 100;
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(cancelled, 8000));
        equal(160L, cancelled.now());

        VDisplayHelper.UiSnapshot incompletePro = effort("pro");
        incompletePro.complete = false;
        FakeUi partialPro = new FakeUi(() -> incompletePro);
        equal(VDisplayHelper.EffortResult.UNSAFE, VDisplayHelper.ensureVoiceEffortXhigh(partialPro, 8000));
        equal(List.of(), partialPro.taps);

        // 点击操作引起的 UI 事件如果在 tap 返回前已递增 seq，waitChange 仍应拿到点前 seq，避免错失事件白等 80ms。
        VDisplayHelper.UiSnapshot tapSeqChoice = slider("lower");
        tapSeqChoice.sliderXhighNode = new Object();
        tapSeqChoice.sliderXhighBox = new VDisplayHelper.Box(710, 601, 740, 639);
        FakeUi effortSeq = new FakeUi(() -> tapSeqChoice);
        effortSeq.seq = 10;
        effortSeq.onTap = (x, y) -> {
            effortSeq.seq++;
            if (x == tapSeqChoice.sliderXhighBox.cx()) effortSeq.current = () -> slider("xhigh");
            if (x == CLOSE.cx()) effortSeq.current = () -> effort("xhigh");
        };
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(effortSeq, 8000));
        equal(List.of(10L, 11L), effortSeq.waitSeqs);
    }

    private static void freshChat() throws Exception {
        FakeUi oldVoice = new FakeUi(() -> effort("xhigh"));
        equal(false, VDisplayHelper.enterFreshChatVoice(oldVoice, 8000, () -> {}));
        equal(List.of(), oldVoice.taps);

        FakeUi oldChat = new FakeUi(() -> home(true, false));
        equal(false, VDisplayHelper.enterFreshChatVoice(oldChat, 8000, () -> {}));
        equal(List.of(), oldChat.taps);

        VDisplayHelper.FreshDiag diag = new VDisplayHelper.FreshDiag(1000);
        for (VDisplayHelper.FreshDiag enabled : new VDisplayHelper.FreshDiag[]{null, diag}) {
            FakeUi fresh = new FakeUi(() -> home(false, true));
            fresh.time = 1000;
            fresh.onTap = (x, y) -> {
                if (x == NEW.cx() && fresh.taps.size() == 2) fresh.current = () -> home(false, false);
                if (x == START.cx()) {
                    fresh.time += 17;
                    fresh.current = () -> effort("xhigh");
                }
            };
            long[] timing = new long[3];
            equal(true, VDisplayHelper.enterFreshChatVoice(fresh, 8000, () -> {}, null, timing, enabled));
            equal(List.of(NEW.cx(), NEW.cx(), START.cx()), fresh.taps);
            if (enabled != null) {
                equal(2, diag.newChatTaps);
                equal(0L, diag.firstNewChatTap);
                equal(timing[1] - diag.t0 + 17, diag.tapDone);
            }
        }

        AtomicInteger attempts = new AtomicInteger();
        FakeUi staleFrame = new FakeUi(() -> home(false, false));
        staleFrame.onTap = (x, y) -> {
            long tappedAt = staleFrame.now();
            staleFrame.current = () -> {
                long elapsed = staleFrame.now() - tappedAt;
                if (elapsed < 40) return home(true, true);
                if (elapsed < 1600) return home(false, false);
                return effort("xhigh");
            };
        };
        equal(true, VDisplayHelper.enterFreshChatVoice(staleFrame, 8000, attempts::incrementAndGet));
        equal(1, attempts.get());
        equal(List.of(START.cx()), staleFrame.taps);

        VDisplayHelper.UiSnapshot endOnly = new VDisplayHelper.UiSnapshot();
        endOnly.endBtn = END;
        endOnly.voiceEnd = true;
        FakeUi noEffort = new FakeUi(() -> home(false, false));
        long[] steps = new long[3];
        noEffort.onTap = (x, y) -> {
            long tappedAt = noEffort.now();
            noEffort.current = () -> noEffort.now() - tappedAt < 240 ? home(false, false) : endOnly;
        };
        equal(true, VDisplayHelper.enterFreshChatVoice(noEffort, 600, () -> {}, null, steps));
        equal(true, steps[2] - steps[1] >= 2040);
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(noEffort, 500));
        equal(List.of(START.cx()), noEffort.taps);

        FakeUi delayedOldChat = new FakeUi(() -> home(false, false));
        delayedOldChat.current = () -> home(delayedOldChat.now() >= 170, false);
        equal(false, VDisplayHelper.enterFreshChatVoice(delayedOldChat, 3000, () -> {}));
        equal(List.of(), delayedOldChat.taps);

        FakeUi cancelled = new FakeUi(() -> home(false, false));
        cancelled.stopAt = 100;
        equal(false, VDisplayHelper.enterFreshChatVoice(cancelled, 8000, () -> {}));
        equal(List.of(), cancelled.taps);

        equal(true, VDisplayHelper.keyguardHidden(" KeyguardServiceDelegate:\n  showing=false\n Other:\n  showing=true"));
        equal(false, VDisplayHelper.keyguardHidden(" KeyguardServiceDelegate:\n  showing=true\n Other:\n  showing=false"));
        equal(false, VDisplayHelper.keyguardHidden(" Other:\n  showing=false"));
    }

    private static void freshChatBreenoGate() throws Exception {
        AtomicInteger starting = new AtomicInteger();
        AtomicInteger waits = new AtomicInteger();
        FakeUi breenoStopFailed = new FakeUi(() -> home(false, false));
        equal(false, VDisplayHelper.enterFreshChatVoice(breenoStopFailed, 4000, starting::incrementAndGet, () -> {
            waits.incrementAndGet();
            return false;
        }, null));
        equal(1, waits.get());
        equal(List.of(), breenoStopFailed.taps);

        FakeUi existingChat = new FakeUi(() -> home(false, false));
        equal(false, VDisplayHelper.enterFreshChatVoice(existingChat, 4000, starting::incrementAndGet, () -> {
            existingChat.current = () -> home(true, false);
            return true;
        }, null));
        equal(List.of(), existingChat.taps);

        FakeUi newChat = new FakeUi(() -> home(false, false));
        newChat.onTap = (x, y) -> newChat.current = () -> home(true, false);
        equal(false, VDisplayHelper.enterFreshChatVoice(newChat, 4000, starting::incrementAndGet, () -> {
            newChat.current = () -> home(false, true);
            return true;
        }, null));
        equal(List.of(NEW.cx()), newChat.taps);
        equal(0, starting.get());

        VDisplayHelper.Box updatedStart = new VDisplayHelper.Box(290, 10, 310, 30);
        FakeUi fresh = new FakeUi(() -> home(false, false));
        fresh.seq = 5;
        fresh.onTap = (x, y) -> {
            fresh.seq = 9;
            fresh.current = () -> effort("xhigh");
        };
        long[] steps = new long[3];
        equal(true, VDisplayHelper.enterFreshChatVoice(fresh, 4000, starting::incrementAndGet, () -> {
            // 模拟 180ms 稳定窗与等 Breeno 期间产生新 UI 事件，点麦后的 waitChange 须基于点前新 seq。
            fresh.seq = 8;
            VDisplayHelper.UiSnapshot updated = home(false, false);
            updated.startBtn = updatedStart;
            fresh.current = () -> updated;
            return true;
        }, steps));
        equal(List.of(updatedStart.cx()), fresh.taps);
        equal(List.of(8L), fresh.waitSeqs);
        equal(1, starting.get());
        equal(true, steps[1] >= 180 && steps[2] >= steps[1]);
    }

    private static void freshSamplingAndOwnership() throws Exception {
        VDisplayHelper.UiSnapshot partial = home(false, false);
        partial.complete = false;
        AtomicInteger gates = new AtomicInteger();
        FakeUi incomplete = new FakeUi(() -> partial);
        equal(false, VDisplayHelper.enterFreshChatVoice(incomplete, 400, () -> {}, () -> {
            gates.incrementAndGet();
            return true;
        }, null));
        equal(0, gates.get());
        equal(List.of(), incomplete.taps);

        FakeUi brokenRecheck = new FakeUi(() -> home(false, false));
        equal(false, VDisplayHelper.enterFreshChatVoice(brokenRecheck, 400, () -> {}, () -> {
            brokenRecheck.current = () -> partial;
            return true;
        }, null));
        equal(List.of(), brokenRecheck.taps);

        FakeUi slow = new FakeUi(VDisplayHelper.UiSnapshot::new);
        slow.current = () -> {
            slow.time += 121;
            return new VDisplayHelper.UiSnapshot();
        };
        equal(false, VDisplayHelper.enterFreshChatVoice(slow, 260, () -> {}));
        equal(List.of(0L, 161L), slow.scanTimes);

        AtomicInteger ownership = new AtomicInteger();
        VDisplayHelper.UiSnapshot dashboard = effort("xhigh");
        FakeUi dispatchedButFalse = new FakeUi(() -> home(false, false));
        dispatchedButFalse.time = 1000;
        dispatchedButFalse.service = () -> dispatchedButFalse.taps.isEmpty()
                ? VDisplayHelper.VoiceService.INACTIVE : VDisplayHelper.VoiceService.ACTIVE;
        dispatchedButFalse.tapDispatched = false;
        dispatchedButFalse.onTap = (x, y) -> {
            equal(List.of(1000L, 1180L), dispatchedButFalse.scanTimes);
            equal(0, ownership.get());
            dispatchedButFalse.current = () -> dashboard;
        };
        VDisplayHelper.UiSnapshot[] voice = new VDisplayHelper.UiSnapshot[1];
        VDisplayHelper.FreshDiag diag = new VDisplayHelper.FreshDiag(1000);
        equal(true, VDisplayHelper.enterFreshChatVoice(dispatchedButFalse, 9000, ownership::incrementAndGet,
                null, null, diag, voice));
        equal(List.of(VDisplayHelper.ScanMode.HOME, VDisplayHelper.ScanMode.HOME, VDisplayHelper.ScanMode.VOICE),
                dispatchedButFalse.scanModes);
        equal(List.of(1000L, 1180L, 1240L), dispatchedButFalse.scanTimes);
        equal(List.of(START.cx()), dispatchedButFalse.taps);
        equal(1, ownership.get());
        equal(dashboard, voice[0]);
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(dispatchedButFalse, 9000, voice[0]));
        equal(3, dispatchedButFalse.scanTimes.size());
        equal(240L, diag.tVoiceSvc);
        equal(true, diag.format().endsWith(" tVoiceSvc=240"));

        FakeUi previousCall = new FakeUi(() -> home(false, false));
        previousCall.service = () -> VDisplayHelper.VoiceService.ACTIVE;
        previousCall.onTap = (x, y) -> previousCall.current = () -> dashboard;
        equal(false, VDisplayHelper.enterFreshChatVoice(previousCall, 800, ownership::incrementAndGet));
        equal(List.of(), previousCall.taps);
        previousCall.service = () -> VDisplayHelper.VoiceService.UNKNOWN;
        equal(false, VDisplayHelper.enterFreshChatVoice(previousCall, 800, ownership::incrementAndGet));
        equal(List.of(), previousCall.taps);
        equal(1, ownership.get());

        FakeUi changedWindow = new FakeUi(() -> {
            VDisplayHelper.UiSnapshot candidate = home(false, false);
            candidate.windowId = 20;
            return candidate;
        });
        equal(false, VDisplayHelper.enterFreshChatVoice(changedWindow, 200, () -> {}, () -> {
            changedWindow.current = () -> {
                VDisplayHelper.UiSnapshot other = home(false, false);
                other.windowId = 21;
                return other;
            };
            return true;
        }, null));
        equal(List.of(), changedWindow.taps);

        FakeUi partialVoice = new FakeUi(() -> home(false, false));
        partialVoice.onTap = (x, y) -> partialVoice.current = () -> {
            VDisplayHelper.UiSnapshot untrusted = effort("xhigh");
            untrusted.complete = false;
            return untrusted;
        };
        equal(false, VDisplayHelper.enterFreshChatVoice(partialVoice, 600, ownership::incrementAndGet));
        equal(1, ownership.get());
        equal(List.of(START.cx()), partialVoice.taps);

        FakeUi changedAfterRecheck = new FakeUi(() -> home(false, false));
        changedAfterRecheck.rejectStart = true;
        VDisplayHelper.FreshDiag rejected = new VDisplayHelper.FreshDiag(0);
        equal(false, VDisplayHelper.enterFreshChatVoice(changedAfterRecheck, 500, ownership::incrementAndGet,
                null, null, rejected, null));
        equal(false, rejected.tapAttempted);
        equal(List.of(), changedAfterRecheck.taps);
        equal(1, ownership.get());
    }

    public static final class FakePower {
        final List<String> calls = new ArrayList<>();
        int failEnable;
        int failDisable;
        int rejectEnable;
        boolean failBoost;

        public void setPowerMode(int mode, boolean enabled) {
            calls.add(mode + ":" + enabled);
            checkModeFailure(mode, enabled);
        }

        public boolean setPowerModeChecked(int mode, boolean enabled) {
            calls.add("checked:" + mode + ":" + enabled);
            checkModeFailure(mode, enabled);
            return !enabled || mode != rejectEnable;
        }

        public void setPowerBoost(int boost, int duration) {
            calls.add("boost:" + boost + ":" + duration);
            if (failBoost && duration > 0) throw new IllegalStateException("boost failed after being applied");
        }

        private void checkModeFailure(int mode, boolean enabled) {
            if (mode == (enabled ? failEnable : failDisable)) {
                throw new IllegalStateException("power call failed after being applied");
            }
        }
    }

    private static void performanceModes() throws Exception {
        Field setPowerMode = VDisplayHelper.class.getDeclaredField("sPmSetPowerMode");
        Field setPowerModeChecked = VDisplayHelper.class.getDeclaredField("sPmSetPowerModeChecked");
        Field setPowerBoost = VDisplayHelper.class.getDeclaredField("sPmSetPowerBoost");
        setPowerMode.setAccessible(true);
        setPowerModeChecked.setAccessible(true);
        setPowerBoost.setAccessible(true);
        Object previousMethod = setPowerMode.get(null);
        Object previousChecked = setPowerModeChecked.get(null);
        Object previousBoost = setPowerBoost.get(null);
        setPowerMode.set(null, FakePower.class.getMethod("setPowerMode", int.class, boolean.class));
        setPowerModeChecked.set(null, FakePower.class.getMethod("setPowerModeChecked", int.class, boolean.class));
        setPowerBoost.set(null, FakePower.class.getMethod("setPowerBoost", int.class, int.class));
        try {
            FakePower halfOpen = new FakePower();
            halfOpen.failEnable = 3;
            halfOpen.failDisable = 3;
            long halfOpenGen = VDisplayHelper.PerfController.engage(halfOpen, 60000);
            equal(true, halfOpenGen > 0);
            equal(List.of("checked:5:true", "checked:3:true", "boost:0:6500"), halfOpen.calls);
            VDisplayHelper.PerfController.release(halfOpenGen);
            equal(List.of("checked:5:true", "checked:3:true", "boost:0:6500",
                    "boost:0:-1", "checked:3:false", "checked:5:false"), halfOpen.calls);

            FakePower firstMode = new FakePower();
            firstMode.failEnable = 5;
            firstMode.failBoost = true;
            long firstModeGen = VDisplayHelper.PerfController.engage(firstMode, 4000);
            equal(true, firstModeGen > 0);
            equal(List.of("checked:5:true", "checked:3:true", "boost:0:4000"), firstMode.calls);
            VDisplayHelper.PerfController.release(firstModeGen);
            equal(List.of("checked:5:true", "checked:3:true", "boost:0:4000",
                    "boost:0:-1", "checked:3:false", "checked:5:false"), firstMode.calls);

            FakePower rejected = new FakePower();
            rejected.rejectEnable = 5;
            long rejectedGen = VDisplayHelper.PerfController.engage(rejected, 60000);
            equal(true, rejectedGen > 0);
            equal(List.of("checked:5:true", "checked:3:true", "boost:0:6500"), rejected.calls);
            VDisplayHelper.PerfController.release(rejectedGen);

            setPowerModeChecked.set(null, null);
            FakePower shared = new FakePower();
            long oldGen = VDisplayHelper.PerfController.engage(shared, 60000);
            long latestGen = VDisplayHelper.PerfController.engage(shared, 60000);
            equal(true, oldGen > 0 && latestGen > oldGen);
            VDisplayHelper.PerfController.release(oldGen);
            equal(List.of("5:true", "3:true", "boost:0:6500", "5:true", "3:true", "boost:0:6500"), shared.calls);
            VDisplayHelper.PerfController.release(latestGen);
            equal(List.of("5:true", "3:true", "boost:0:6500", "5:true", "3:true", "boost:0:6500",
                    "boost:0:-1", "3:false", "5:false"), shared.calls);
        } finally {
            VDisplayHelper.PerfController.forceReleaseAll();
            setPowerMode.set(null, previousMethod);
            setPowerModeChecked.set(null, previousChecked);
            setPowerBoost.set(null, previousBoost);
        }
    }

    public static final class Rect {
        public int left, top, right, bottom;
    }

    public static final class Node {
        final String label;
        final String text;
        final boolean visible;
        final List<Node> children;
        Node parent;
        boolean clickable;
        String packageName = "com.openai.chatgpt";
        boolean nullChild;
        boolean failChild;
        int windowId = 1;
        int clicks, childReads, visibilityReads, enableReads;
        int left, top;
        int size = 20;

        Node(String label, boolean visible, Node... children) {
            this(label, "", visible, children);
        }

        Node(String label, String text, boolean visible, Node... children) {
            this.label = label;
            this.text = text;
            this.visible = visible;
            this.children = List.of(children);
            for (Node child : children) child.parent = this;
        }
        public String getPackageName() { return packageName; }
        public String getContentDescription() { return label; }
        public String getText() { return text; }
        public boolean isVisibleToUser() { visibilityReads++; return visible; }
        public boolean isEnabled() { enableReads++; return true; }
        public int getChildCount() { return children.size() + (nullChild ? 1 : 0); }
        public Node getChild(int i) {
            childReads++;
            if (failChild) throw new IllegalStateException("child unavailable");
            return i == children.size() ? null : children.get(i);
        }
        public int getWindowId() { return windowId; }
        public Node getParent() { return parent; }
        public boolean isClickable() { return clickable; }
        public boolean performAction(int action) { clicks++; return action == 16; }
        public void getBoundsInScreen(Rect rect) {
            rect.left = left;
            rect.top = top;
            rect.right = left + size;
            rect.bottom = top + size;
        }
    }

    private static VDisplayHelper.UiaSession fakeUia() throws Exception {
        VDisplayHelper.UiaSession uia = new VDisplayHelper.UiaSession();
        uia.reflection = new VDisplayHelper.UiaReflection(Windows.class, Windows.class, Window.class, Node.class, Rect.class);
        uia.uia = new Windows();
        return uia;
    }

    private static void accessibility() throws Exception {
        VDisplayHelper.MainWindow ime = new VDisplayHelper.MainWindow(2, true, 50, false);
        VDisplayHelper.MainWindow chat = new VDisplayHelper.MainWindow(1, true, 10, true);
        VDisplayHelper.MainWindow other = new VDisplayHelper.MainWindow(1, true, 11, false);
        equal(true, VDisplayHelper.focusedChatGptWindow(List.of(ime, chat)));
        equal(false, VDisplayHelper.focusedChatGptWindow(List.of(chat, ime, other)));
        equal(false, VDisplayHelper.focusedChatGptWindow(List.of(ime)));
        String displayDump = "Display: mDisplayId=0\n mCurrentFocus=Window{com.openai.chatgpt/.Main}\n";
        equal(true, VDisplayHelper.mainChatGptFocused(displayDump));
        equal(false, VDisplayHelper.mainChatGptFocused(displayDump.replace("=0", "=19")));
        String mainOff = "Display 0:\n mDisplayId=0\n mBaseDisplayInfo=DisplayInfo{main, state OFF, flag}\n";
        equal(false, VDisplayHelper.mainDisplayOn(mainOff + "Display 19:\n mBaseDisplayInfo=DisplayInfo{virtual, state ON, flag}\n"));
        equal(true, VDisplayHelper.mainDisplayOn(mainOff.replace("OFF", "ON")));

        VDisplayHelper.UiaSession uia = fakeUia();
        Node end = new Node("End voice", true);
        Node nested = end;
        for (int i = 0; i < 127; i++) nested = new Node("", false, nested);
        Node root = new Node("New chat", false, new Node("Start voice", false), nested);
        VDisplayHelper.UiSnapshot snap = new VDisplayHelper.UiSnapshot();
        uia.walkNode(root, snap, new ArrayList<>(), new ArrayList<>(), 0);
        equal(false, snap.inExistingChat);
        equal(true, snap.startBtn == null);
        equal(end, snap.endNode);
        equal(true, snap.complete);

        Node effort = new Node("模型：GPT-5.2 Pro，强度：极高", true);
        Node done = new Node("", "完成", true);
        Node config = new Node("", true, effort, new Node("关闭麦克风", true), new Node("", "配置", true),
                new Node("", "推理强度", true), done);
        snap = new VDisplayHelper.UiSnapshot();
        uia.walkNode(config, snap, new ArrayList<>(), new ArrayList<>(), 0);
        equal(effort, snap.effortNode);
        equal("pro", snap.effortLevel);
        equal(true, snap.hasVoiceMarker);
        equal(true, snap.endNode == null);
        equal(true, snap.hasEffortConfigPanel());
        equal(done, snap.doneNode);

        Node mic = new Node("开始语音对话", true);
        Node ancestor = mic;
        for (int i = 0; i < 4; i++) ancestor = new Node("", true, ancestor);
        Node fullScreen = new Node("", true, ancestor);
        fullScreen.clickable = true;
        fullScreen.size = 100;
        ancestor.clickable = true;
        equal(true, uia.clickAncestor(mic, 100, 100));
        equal(1, ancestor.clicks);
        ancestor.clickable = false;
        equal(false, uia.clickAncestor(mic, 100, 100));
        equal(0, fullScreen.clicks);
        fullScreen.size = 20;
        Node tooFar = new Node("", true, fullScreen);
        tooFar.clickable = true;
        fullScreen.clickable = false;
        equal(false, uia.clickAncestor(mic, 100, 100));
        equal(0, tooFar.clicks);
        ancestor.clickable = true;
        ancestor.left = 15;
        equal(false, uia.clickAncestor(mic, 100, 100));
        equal(1, ancestor.clicks);
        ancestor.left = 0;
        ancestor.windowId = 2;
        equal(false, uia.clickAncestor(mic, 100, 100));
    }

    public static final class Windows {
        List<Window> target = List.of();
        boolean failQuery;

        public Windows getWindowsOnAllDisplays() {
            if (failQuery) throw new IllegalStateException("windows unavailable");
            return this;
        }

        public List<Window> get(int display) { return display == 19 ? target : List.of(); }
    }

    public static final class Window {
        Node root;
        boolean failRoot;
        int reads;
        int id = 1, layer = 1;
        boolean active = true;

        public Node getRoot() {
            reads++;
            if (failRoot) throw new IllegalStateException("root unavailable");
            return root;
        }

        public int getType() { return 1; }
        public int getLayer() { return layer; }
        public int getId() { return id; }
        public boolean isActive() { return active; }
    }

    private static void scanModesAndPruning() throws Exception {
        VDisplayHelper.UiaSession uia = fakeUia();
        Windows windows = (Windows) uia.uia;
        Window chat = new Window();
        windows.target = List.of(chat);
        chat.root = new Node("", true, new Node("dot", true), new Node("打开助手选项", true),
                new Node("通话", true), new Node("Share", true));
        equal(true, uia.snapshot(19, VDisplayHelper.ScanMode.DOT, 100, 100, null).canDialDot());
        equal(false, uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, null).canDialDot());
        chat.root = new Node("", true, new Node("dot", true), new Node("打开助手选项", true),
                new Node("通话", true), new Node("通话", true));
        equal(false, uia.snapshot(19, VDisplayHelper.ScanMode.DOT, 100, 100, null).canDialDot());
        chat.root = new Node("", true, new Node("结束", true), new Node("最小化通话", true));
        VDisplayHelper.UiSnapshot call = uia.snapshot(19, VDisplayHelper.ScanMode.DOT, 100, 100, null);
        equal(true, call.dotEnd != null && call.dotMinimize && !call.canDialDot() && call.canHangupDot());
        chat.root = new Node("", true, new Node("结束", true), new Node("结束", true), new Node("最小化通话", true));
        VDisplayHelper.UiSnapshot dupEnd = uia.snapshot(19, VDisplayHelper.ScanMode.DOT, 100, 100, null);
        equal(true, dupEnd.duplicateEnd && !dupEnd.canHangupDot());

        for (int[] offset : new int[][]{{-20, 0}, {100, 0}, {0, -20}, {0, 100}}) {
            Node history = new Node("", true, new Node("Share", true));
            history.left = offset[0];
            history.top = offset[1];
            chat.root = new Node("", true, new Node("Start voice", true), history);
            VDisplayHelper.UiSnapshot snap = uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, null);
            equal(true, snap.complete && snap.startBtn != null);
            equal(true, snap.inExistingChat);
            equal(1, history.childReads);
        }

        for (int[] offset : new int[][]{{-19, 0}, {99, 0}, {0, -19}, {0, 99}}) {
            Node history = new Node("", true, new Node("Share", true));
            history.left = offset[0];
            history.top = offset[1];
            chat.root = history;
            equal(true, uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, null).inExistingChat);
            equal(1, history.childReads);
        }

        Node outsideOld = new Node("Share", true);
        outsideOld.left = 101;
        chat.root = new Node("", true, new Node("Start voice", true), outsideOld);
        VDisplayHelper.UiSnapshot old = uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, null);
        equal(true, old.complete && old.inExistingChat);

        Node history = new Node("Unrelated message", true, new Node("Share", true));
        history.left = 100;
        history.size = 0;
        chat.root = history;
        equal(true, uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, null).inExistingChat);
        equal(0, history.visibilityReads);
        equal(0, history.enableReads);
        equal(1, history.childReads);

        chat.root = new Node("", true, new Node("New chat", true), history);
        equal(true, uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, null).inExistingChat);
        equal(2, chat.root.childReads);

        Node effort = new Node("Adjust effort. Selected Extra High.", true);
        Node end = new Node("End voice", true);
        Node title = new Node("", "Configuration", true);
        Node label = new Node("", "Reasoning effort", true);
        chat.root = new Node("", true, effort, end, history);
        VDisplayHelper.UiSnapshot voice = uia.snapshot(19, VDisplayHelper.ScanMode.VOICE, 100, 100, null);
        equal(true, voice.complete && voice.endBtn != null);
        equal(effort, voice.effortNode);
        equal(3, chat.root.childReads);
        chat.root = new Node("", true, title, effort, end, label);
        equal(true, uia.snapshot(19, VDisplayHelper.ScanMode.VOICE, 100, 100, null).hasEffortConfigPanel());
        equal(4, chat.root.childReads);

        chat.root = new Node("", true, new Node("Start voice", true));
        chat.root.nullChild = true;
        VDisplayHelper.UiSnapshot withNullSlot = uia.snapshot(19);
        equal(true, withNullSlot.startBtn != null);
        equal(true, withNullSlot.complete);
        Node throwing = new Node("", true, new Node("Share", true));
        throwing.failChild = true;
        chat.root = new Node("", true, new Node("Start voice", true), throwing);
        equal(false, uia.snapshot(19).complete);
        Node deep = new Node("Start voice", true);
        for (int i = 0; i < 129; i++) deep = new Node("", true, deep);
        chat.root = deep;
        equal(false, uia.snapshot(19).complete);

        Node cancelled = new Node("", true, new Node("Start voice", true), history);
        chat.root = cancelled;
        equal(false, uia.snapshot(19, VDisplayHelper.ScanMode.HOME, 100, 100, () -> cancelled.childReads > 0).complete);
        equal(1, cancelled.childReads);
        equal(false, uia.snapshot(0).complete);
        chat.root.packageName = "other.package";
        equal(false, uia.snapshot(19).complete);
        chat.root = null;
        equal(false, uia.snapshot(19).complete);

        chat.root = new Node("Start voice", true);
        Window above = new Window();
        above.root = new Node("", true);
        above.root.packageName = "other.package";
        above.active = false;
        above.layer = 2;
        windows.target = List.of(chat, above);
        equal(false, uia.snapshot(19).complete);
        above.active = true;
        above.layer = 1;
        equal(false, uia.snapshot(19).complete);
        equal(false, VDisplayHelper.UiaSession.eventOnTarget(19, 1, 0, 1));
        equal(true, VDisplayHelper.UiaSession.eventOnTarget(19, 1, -1, 1));
        equal(false, VDisplayHelper.UiaSession.eventOnTarget(19, 1, -1, 2));
    }

    private static void freshDiag() throws Exception {
        VDisplayHelper.FreshDiag empty = new VDisplayHelper.FreshDiag(1000);
        equal("FRESH_DIAG dispState=-1/-1 frame1=-1 snaps=0 snapMax=-1 winMax=-1 rootMax=-1 walkMax=-1"
                + " snapErr=0 firstWin=-1 firstRoot=-1 firstOld=-1 firstNoStart=-1 firstVoice=-1"
                + " newChatTaps=0 firstNewChatTap=-1 oldCleared=-1 tapDone=-1"
                + " breenoStart=-1 breenoEnd=-1 breenoWait=-1 tVoiceSvc=-1", empty.format());
        empty.dispStateOpen = 1;
        empty.dispStateFirstWin = 2;
        empty.frame1 = 0;
        empty.breenoStart = 5;
        empty.breenoEnd = 10;
        empty.breenoWait = 2_300_000;
        empty.tVoiceSvc = 35;
        empty.recordSnapshot(home(true, false), true, 1_003_000_000, 4_900_000, 2_500_000);
        empty.recordSnapshot(new VDisplayHelper.UiSnapshot(), false, 1_008_000_000, 1_000_000, -1);
        empty.recordSnapshot(new VDisplayHelper.UiSnapshot(), true, 1_016_000_000, 3_000_000, 1_000_000);
        empty.recordSnapshot(effort("xhigh"), true, 1_040_000_000, 2_000_000, 1_000_000);
        equal("FRESH_DIAG dispState=1/2 frame1=0 snaps=4 snapMax=4 winMax=-1 rootMax=2 walkMax=-1"
                + " snapErr=0 firstWin=-1 firstRoot=-1 firstOld=3 firstNoStart=16 firstVoice=40"
                + " newChatTaps=0 firstNewChatTap=-1 oldCleared=-1 tapDone=-1"
                + " breenoStart=5 breenoEnd=10 breenoWait=2 tVoiceSvc=35", empty.format());

        VDisplayHelper.UiaSession uia = fakeUia();
        Windows windows = (Windows) uia.uia;
        Window broken = new Window();
        broken.failRoot = true;
        Window chat = new Window();
        chat.root = new Node("Start voice", true);
        VDisplayHelper.FreshDiag diag = new VDisplayHelper.FreshDiag(System.nanoTime() / 1_000_000);
        windows.failQuery = true;
        equal(false, uia.snapshot(19, VDisplayHelper.ScanMode.FULL, 0, 0, null, diag).complete);
        windows.failQuery = false;
        windows.target = List.of(broken);
        VDisplayHelper.UiSnapshot partial = uia.snapshot(19, VDisplayHelper.ScanMode.FULL, 0, 0, null, diag);
        equal(false, partial.complete);
        equal(1, broken.reads);
        windows.target = List.of(chat);
        equal(chat.root, uia.snapshot(19, VDisplayHelper.ScanMode.FULL, 0, 0, null, diag).startNode);
        equal(1, chat.reads);
        equal(3, diag.snaps);
        equal(2, diag.snapErr);
        equal(true, diag.firstWin >= 0 && diag.firstRoot >= diag.firstWin);
        equal(true, diag.winMax >= 0 && diag.rootMax >= 0 && diag.walkMax >= 0);
        equal(true, diag.snapMax >= diag.winMax && diag.snapMax >= diag.rootMax && diag.snapMax >= diag.walkMax);
    }

    private static void safeTapAndHangup() throws Exception {
        VDisplayHelper.UiSnapshot snap = slider("lower");
        snap.closeBtn = null;
        FakeUi ui = new FakeUi(() -> snap);
        equal(false, VDisplayHelper.closeSlider(ui, snap));
        equal(List.of(), ui.tapYs);

        List<Integer> actions = new ArrayList<>();
        AtomicInteger fallback = new AtomicInteger();
        equal(true, VDisplayHelper.dispatchTap(action -> { actions.add(action); return false; },
                () -> true, () -> fallback.incrementAndGet() == 1));
        equal(List.of(0), actions);
        actions.clear();
        equal(false, VDisplayHelper.dispatchTap(action -> { actions.add(action); return action == 0; },
                () -> true, () -> fallback.incrementAndGet() == 1));
        equal(List.of(0, 1, 3), actions);
        equal(1, fallback.get());
        actions.clear();
        equal(false, VDisplayHelper.dispatchTap(action -> {
            actions.add(action);
            if (action == 0) Thread.currentThread().interrupt();
            return true;
        }, () -> true, () -> fallback.incrementAndGet() == 1));
        equal(true, Thread.interrupted());
        equal(List.of(0, 3), actions);
        equal(1, fallback.get());

        long deadline = System.nanoTime() / 1_000_000 + 1000;
        equal(true, VDisplayHelper.confirmHangup(() -> VDisplayHelper.VoiceService.INACTIVE,
                () -> { throw new AssertionError("already inactive"); }, () -> false, deadline));
        AtomicInteger polls = new AtomicInteger();
        AtomicInteger endActions = new AtomicInteger();
        long retryDeadline = System.nanoTime() / 1_000_000 + 500;
        equal(true, VDisplayHelper.confirmHangup(() -> polls.incrementAndGet() >= 4
                        ? VDisplayHelper.VoiceService.INACTIVE : VDisplayHelper.VoiceService.ACTIVE,
                () -> { endActions.incrementAndGet(); return true; }, () -> false, retryDeadline));
        equal(1, endActions.get());
        polls.set(0);
        boolean confirmed = VDisplayHelper.confirmHangup(() -> VDisplayHelper.VoiceService.ACTIVE,
                () -> true, () -> polls.incrementAndGet() > 3, deadline);
        equal("HANGUP_UNCONFIRMED", VDisplayHelper.hangupReason("STOP_REQUESTED", confirmed));
        equal("HANGUP_UNCONFIRMED", VDisplayHelper.exitReason("HANGUP_UNCONFIRMED", true, false));
        equal("HANDOFF_TO_MAIN_DISPLAY", VDisplayHelper.exitReason("HANDOFF_TO_MAIN_DISPLAY", true, false));
        equal("DOT_SESSION_REPLACED", VDisplayHelper.exitReason("DOT_SESSION_REPLACED", true, false));
        equal("STOP_REQUESTED", VDisplayHelper.exitReason("DOT_VOICE_HANGUP", true, false));
    }

    private static void daemonHelpers() throws Exception {
        // 主屏精确 ~3/8 同 dp 分辨率计算（含安全下限 460px / 200dpi）
        int[] spec = VDisplayHelper.computeHalfDisplaySpec(1240, 2772, 560);
        equal(464, spec[0]);
        equal(1040, spec[1]);
        equal(210, spec[2]);
        int[] oddSpec = VDisplayHelper.computeHalfDisplaySpec(1081, 2401, 420);
        equal(514, oddSpec[0]);
        equal(1142, oddSpec[1]);
        equal(200, oddSpec[2]);
        int[] fallbackSpec = VDisplayHelper.computeHalfDisplaySpec(0, 0, 0);
        equal(720, fallbackSpec[0]);
        equal(1600, fallbackSpec[1]);
        equal(320, fallbackSpec[2]);

        // 配置解析（引号、旧字段迁移、非法值兜底）
        equal("dot_call", VDisplayHelper.RouteConfig.parse("POWER_LOCKED_TARGET=dot_call\n").powerLocked);
        String services = "ACTIVITY MANAGER SERVICES";
        equal(true, VDisplayHelper.noChatGptVoiceServices(services));
        for (String error : List.of("DUMP TIMEOUT", "Permission Denial", "com.openai.voice.webrtc.VoiceModeForegroundService",
                "com.openai.feature.codex.voice.AgentVoiceForegroundService"))
            equal(false, VDisplayHelper.noChatGptVoiceServices(services + "\n" + error));
        equal(false, VDisplayHelper.noChatGptVoiceServices(""));
        equal(Boolean.TRUE, VDisplayHelper.allChatGptVoiceServicesIdle(List.of("com.other/.Service"), 50));
        equal(Boolean.FALSE, VDisplayHelper.allChatGptVoiceServicesIdle(
                List.of("ComponentInfo{com.openai.chatgpt/com.openai.voice.webrtc.VoiceModeForegroundService}"), 50));
        equal(Boolean.FALSE, VDisplayHelper.allChatGptVoiceServicesIdle(
                List.of("ComponentInfo{com.openai.chatgpt/com.openai.feature.codex.voice.AgentVoiceForegroundService}"), 50));
        equal(true, VDisplayHelper.allChatGptVoiceServicesIdle(List.of(), 0) == null);
        equal(true, VDisplayHelper.allChatGptVoiceServicesIdle(List.of(), 50) == null);
        equal(true, VDisplayHelper.allChatGptVoiceServicesIdle(List.of("com.other/.Service"), 2000) == null);
        equal(true, VDisplayHelper.dotMicRunning("Uid mode: RECORD_AUDIO: foreground\nRECORD_AUDIO: allow; time=+3s ago (running)\n"));
        equal(false, VDisplayHelper.dotMicRunning("RECORD_AUDIO: allow; duration=+1s\nCAMERA: allow (running)"));
        equal(false, VDisplayHelper.dotMicRunning("No operations."));
        ByteArrayInputStream noisyReady = new ByteArrayInputStream("warn\nRtail".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        equal(true, VDisplayHelper.consumeListenerReady(noisyReady, false));
        equal(0, noisyReady.available());
        ByteArrayInputStream noReady = new ByteArrayInputStream("noise".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        equal(false, VDisplayHelper.consumeListenerReady(noReady, false));
        equal(0, noReady.available());
        equal(true, VDisplayHelper.consumeListenerReady(new ByteArrayInputStream("extra".getBytes(java.nio.charset.StandardCharsets.UTF_8)), true));
        equal(false, VDisplayHelper.consumeListenerReady(null, false));
        Path kwsDir = Files.createTempDirectory("b2c-kws-");
        Path kwsDex = kwsDir.resolve("classes.dex");
        kwsDir.toFile().deleteOnExit();
        kwsDex.toFile().deleteOnExit();
        equal(false, VDisplayHelper.isSafeDotKwsPayload(kwsDir.toFile(), kwsDex.toFile()));
        Files.write(kwsDex, new byte[0]);
        equal(false, VDisplayHelper.isSafeDotKwsPayload(kwsDir.toFile(), kwsDex.toFile()));
        Files.writeString(kwsDex, "dex");
        equal(true, VDisplayHelper.isSafeDotKwsPayload(kwsDir.toFile(), kwsDex.toFile()));

        // stopDotListener: 先关 stdin 触发优雅退出；若忽略 EOF 则回退强制终止并关流、保留中断状态。
        AtomicInteger outClosed = new AtomicInteger();
        AtomicInteger inClosed = new AtomicInteger();
        AtomicInteger errClosed = new AtomicInteger();
        AtomicInteger forced = new AtomicInteger();
        Process graceful = new Process() {
            volatile boolean alive = true;
            @Override public java.io.OutputStream getOutputStream() {
                return new java.io.OutputStream() {
                    @Override public void write(int b) {}
                    @Override public void close() { outClosed.incrementAndGet(); alive = false; }
                };
            }
            @Override public java.io.InputStream getInputStream() {
                return new java.io.ByteArrayInputStream(new byte[0]) {
                    @Override public void close() { inClosed.incrementAndGet(); }
                };
            }
            @Override public java.io.InputStream getErrorStream() {
                return new java.io.ByteArrayInputStream(new byte[0]) {
                    @Override public void close() { errClosed.incrementAndGet(); }
                };
            }
            @Override public boolean isAlive() { return alive; }
            @Override public int waitFor() { alive = false; return 0; }
            @Override public boolean waitFor(long timeout, java.util.concurrent.TimeUnit unit) { return !alive; }
            @Override public int exitValue() { return 0; }
            @Override public void destroy() { alive = false; }
            @Override public Process destroyForcibly() { forced.incrementAndGet(); alive = false; return this; }
        };
        VDisplayHelper.stopDotListener(graceful);
        equal(1, outClosed.get());
        equal(1, inClosed.get());
        equal(1, errClosed.get());
        equal(0, forced.get());

        AtomicInteger stubbornForced = new AtomicInteger();
        Process stubborn = new Process() {
            volatile boolean alive = true;
            @Override public java.io.OutputStream getOutputStream() { return new java.io.ByteArrayOutputStream(); }
            @Override public java.io.InputStream getInputStream() { return new java.io.ByteArrayInputStream(new byte[0]); }
            @Override public java.io.InputStream getErrorStream() { return new java.io.ByteArrayInputStream(new byte[0]); }
            @Override public boolean isAlive() { return alive; }
            @Override public int waitFor() { alive = false; return 137; }
            @Override public boolean waitFor(long timeout, java.util.concurrent.TimeUnit unit) { return !alive; }
            @Override public int exitValue() { return 137; }
            @Override public void destroy() { alive = false; }
            @Override public Process destroyForcibly() { stubbornForced.incrementAndGet(); alive = false; return this; }
        };
        Thread.currentThread().interrupt();
        VDisplayHelper.stopDotListener(stubborn);
        equal(1, stubbornForced.get());
        equal(true, Thread.interrupted());

        VDisplayHelper.UiSnapshot dot = new VDisplayHelper.UiSnapshot();
        dot.windowId = 3;
        dot.dotDial = new Object();
        equal(false, dot.canDialDot());
        dot.dotTab = dot.dotOptions = true;
        equal(true, dot.canDialDot());
        dot.duplicateDial = true;
        equal(false, dot.canDialDot());
        dot.duplicateDial = false;
        dot.complete = false;
        equal(false, dot.canDialDot());
        VDisplayHelper.RouteConfig cfg = VDisplayHelper.RouteConfig.parse(
                "VOICE_UNLOCKED_TARGET=\"chatgpt_vscreen\"\n"
                        + "VOICE_LOCKED_TARGET='chatgpt_vscreen'\n"
                        + "POWER_UNLOCKED_TARGET=gemini\n"
                        + "POWER_LOCKED_TARGET=chatgpt_session\n"
                        + "HANDOFF_DELAY=\"0.25\"\n"
                        + "VOICE_XHIGH_MODE=\"app_xhigh\"\n");
        equal("chatgpt_vscreen", cfg.voiceUnlocked);
        equal("chatgpt_vscreen", cfg.voiceLocked);
        equal("gemini_session", cfg.powerUnlocked);
        equal("chatgpt_session", cfg.powerLocked);
        equal(0.25, cfg.handoffDelay);
        equal("app_xhigh", cfg.voiceXhighMode);
        equal(19, VDisplayHelper.freshTaskId(List.of(1, 2), List.of(19)));
        equal(-1, VDisplayHelper.freshTaskId(List.of(1, 19), List.of(19)));
        equal(-1, VDisplayHelper.freshTaskId(List.of(1), List.of(19, 20)));
        equal(false, VDisplayHelper.ownedTaskMovedToMain(19, List.of(3), List.of(19)));
        equal(false, VDisplayHelper.ownedTaskMovedToMain(19, List.of(19), List.of(19)));
        equal(true, VDisplayHelper.ownedTaskMovedToMain(19, List.of(19), List.of()));

        Path routeDir = Files.createTempDirectory("b2c-route-");
        Path routePath = routeDir.resolve("config");
        Path replacement = routeDir.resolve("replacement");
        routeDir.toFile().deleteOnExit();
        routePath.toFile().deleteOnExit();
        replacement.toFile().deleteOnExit();
        FileTime sameMtime = FileTime.fromMillis(1700000000000L);
        Files.writeString(routePath, "VOICE_UNLOCKED_TARGET=chatgpt_voice \n");
        Files.setLastModifiedTime(routePath, sameMtime);
        VDisplayHelper.RouteConfigFile routes = new VDisplayHelper.RouteConfigFile(routePath.toFile());
        equal("chatgpt_voice", routes.current().voiceUnlocked);
        Files.writeString(replacement, "VOICE_UNLOCKED_TARGET=gemini_session\n");
        Files.setLastModifiedTime(replacement, sameMtime);
        Files.move(replacement, routePath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        equal("gemini_session", routes.current().voiceUnlocked);
        equal(true, VDisplayHelper.voiceServiceComponent(
                "ComponentInfo{com.openai.chatgpt/com.openai.voice.webrtc.VoiceModeForegroundService}"));
        equal(false, VDisplayHelper.voiceServiceComponent(
                "ComponentInfo{com.other/com.openai.voice.webrtc.VoiceModeForegroundService}"));
        VDisplayHelper.VoiceRun owned = new VDisplayHelper.VoiceRun(321, 456);
        equal(true, owned.sameRun(new VDisplayHelper.VoiceRun(321, 456)));
        equal(false, owned.sameRun(new VDisplayHelper.VoiceRun(321, 457)));
        equal(false, owned.sameRun(new VDisplayHelper.VoiceRun(322, 456)));

        VDisplayHelper.RouteConfig legacy = VDisplayHelper.RouteConfig.parse(
                "LAUNCH_MODE=chatgpt_voice\nINTERCEPT_POWER_LONG_PRESS=0\nHANDOFF_DELAY=9.99\nVOICE_XHIGH_MODE=bad\n");
        equal("chatgpt_voice", legacy.voiceUnlocked);
        equal("chatgpt_session", legacy.voiceLocked);
        equal("off", legacy.powerUnlocked);
        equal("off", legacy.powerLocked);
        equal(0.25, legacy.handoffDelay);
        equal("app_xhigh", legacy.voiceXhighMode);

        // LogMatcher 匹配与防伪造 UID / 跨年游标 / 息屏 WakeupService 提前抢跑
        VDisplayHelper.LogMatcher matcher = new VDisplayHelper.LogMatcher("10075", "12-31 23:59:59.500");
        equal(true, matcher.match("12-31 23:59:59.400 1000 1 1 D ActivityTaskManager: Pkg=com.heytap.speechassist LaunchedFromPackage=com.oplus.ovoicemanager.wakeup", 10) == null);
        equal(true, matcher.match("01-01 00:00:00.100 10458 1 1 D ActivityTaskManager: Pkg=com.heytap.speechassist LaunchedFromPackage=com.oplus.ovoicemanager.wakeup", 11) == null);
        VDisplayHelper.LogMatch m1 = matcher.match("01-01 00:00:00.200 1000 1 1 D ActivityTaskManager: Pkg=com.heytap.speechassist LaunchedFromPackage=com.oplus.ovoicemanager.wakeup", 12);
        equal("voice_atm_theme", m1.reason);
        equal("voice", m1.sourceKind);

        // 息屏 PowerManagerService WakeupService 抢跑规则（严格校验 sender=1000 + uid=10075）
        equal(true, matcher.match("01-01 00:00:02.000 10458 1 1 I PowerManagerService: Waking up from Dozing (uid=10075, reason=WAKE_REASON_APPLICATION, details=WakeupService:)...", 15) == null);
        equal(true, matcher.match("01-01 00:00:02.100 1000 1 1 I PowerManagerService: Waking up from Dozing (uid=99999, reason=WAKE_REASON_APPLICATION, details=WakeupService:)...", 16) == null);
        String wake = "01-01 00:00:02.150 1000 1 1 I PowerManagerService: Waking up from WakeupService (";
        equal(true, matcher.match(wake + "uid=100750)", 16) == null);
        equal(true, matcher.match(wake + "otheruid=10075)", 16) == null);
        equal(true, matcher.match(wake + "other.uid=10075)", 16) == null);
        for (String suffix : List.of(")", " ", "")) {
            equal("voice_pms_wakeup", matcher.match(wake + "uid=10075" + suffix, 16).reason);
        }
        VDisplayHelper.LogMatch m0 = matcher.match("01-01 00:00:02.200 1000 1 1 I PowerManagerService: Waking up from Dozing (uid=10075, reason=WAKE_REASON_APPLICATION, details=WakeupService:)...", 17);
        equal("voice_pms_wakeup", m0.reason);
        equal("voice", m0.sourceKind);
        equal("voice_speech_service", matcher.match(
                "01-01 00:00:02.250 1000 1 1 I ActivityManager: ACTIVATE_SPEECH_ASSIST com.heytap.speechassist/.core.SpeechService callingPackage: android",
                17).reason);

        // wakeup 标记 + SpeechService
        equal(true, matcher.match("01-01 00:00:05.000 10075 1 1 I ActivityManager: wake com.oplus.ovoicemanager.wakeup", 20) == null);
        VDisplayHelper.LogMatch m2 = matcher.match("01-01 00:00:05.500 system 1 1 I ActivityManager: ACTIVATE_SPEECH_ASSIST com.heytap.speechassist/.core.SpeechService callingPackage: com.heytap.speechassist", 21);
        equal("voice_speech_service", m2.reason);
        equal("voice", m2.sourceKind);

        // 电源键长按后的 passthrough 窗口
        VDisplayHelper.LogMatch m3 = matcher.match("01-01 00:00:10.000 1000 1 1 V KEYLOG_SinglePowerKeyMonitor: PowerKey:onLongPress", 30);
        equal("power_long_press", m3.reason);
        equal("power", m3.sourceKind);
        VDisplayHelper.LogMatch m4 = matcher.match("01-01 00:00:10.500 1000 1 1 I ActivityManager: ACTIVATE_SPEECH_ASSIST com.heytap.speechassist/.core.SpeechService callingPackage: android", 31);
        equal("power_speech_service", m4.reason);
        equal("power", m4.sourceKind);
    }

    private static void voiceInteractionRepair() {
        String pmGoogle = "1 services found:\n"
                + "  Service #0:\n"
                + "    ServiceInfo:\n"
                + "      name=com.google.android.voiceinteraction.GsaVoiceInteractionService\n"
                + "      packageName=com.google.android.googlequicksearchbox\n"
                + "      enabled=true exported=true\n"
                + "      permission=android.permission.BIND_VOICE_INTERACTION\n"
                + "      ApplicationInfo:\n"
                + "        name=com.google.android.apps.gsa.binaries.velvet.app.VelvetMultiprocessRoot_Application\n"
                + "        packageName=com.google.android.googlequicksearchbox\n";
        equal("com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService",
                VDisplayHelper.parseVoiceInteractionComponent("com.google.android.googlequicksearchbox", pmGoogle));

        String pmDisabledThenEnabled = "2 services found:\n"
                + "  Service #0:\n"
                + "    ServiceInfo:\n"
                + "      name=com.example.DisabledService\n"
                + "      packageName=com.example.assist\n"
                + "      enabled=false exported=true\n"
                + "      permission=android.permission.BIND_VOICE_INTERACTION\n"
                + "  Service #1:\n"
                + "    ServiceInfo:\n"
                + "      name=com.example.LiveService\n"
                + "      packageName=com.example.assist\n"
                + "      enabled=true exported=true\n"
                + "      permission=android.permission.BIND_VOICE_INTERACTION\n";
        equal("com.example.assist/com.example.LiveService",
                VDisplayHelper.parseVoiceInteractionComponent("com.example.assist", pmDisabledThenEnabled));

        // 未知输出时回退内置映射；非内置未知包返回 null
        equal("com.openai.chatgpt/com.openai.feature.assistant.impl.AssistantVoiceInteractionService",
                VDisplayHelper.parseVoiceInteractionComponent("com.openai.chatgpt", ""));
        equal(true, VDisplayHelper.parseVoiceInteractionComponent("com.unknown.pkg", "") == null);

        // 快路径：已绑定且首次 showSession 成功，不触发自愈
        AtomicInteger repairCalls = new AtomicInteger();
        AtomicInteger showCalls = new AtomicInteger();
        equal(true, VDisplayHelper.invokeVoiceSessionWithRepair("com.google.android.googlequicksearchbox",
                new VDisplayHelper.VoiceSessionOps() {
                    @Override public boolean isActiveFor(String pkg) { return true; }
                    @Override public boolean showSession() { showCalls.incrementAndGet(); return true; }
                    @Override public boolean repairBinding(String pkg) { repairCalls.incrementAndGet(); return true; }
                    @Override public void sleepQuietly(long ms) {}
                    @Override public boolean shouldStop() { return false; }
                }));
        equal(0, repairCalls.get());
        equal(1, showCalls.get());

        // 掉绑定自愈：active 为 false 且冷启动延迟 2 轮才 onReady
        AtomicInteger repair2 = new AtomicInteger();
        AtomicInteger show2 = new AtomicInteger();
        AtomicInteger sleeps2 = new AtomicInteger();
        equal(true, VDisplayHelper.invokeVoiceSessionWithRepair("com.google.android.googlequicksearchbox",
                new VDisplayHelper.VoiceSessionOps() {
                    @Override public boolean isActiveFor(String pkg) { return false; }
                    @Override public boolean showSession() { return show2.incrementAndGet() >= 3; }
                    @Override public boolean repairBinding(String pkg) { repair2.incrementAndGet(); return true; }
                    @Override public void sleepQuietly(long ms) { sleeps2.incrementAndGet(); }
                    @Override public boolean shouldStop() { return false; }
                }));
        equal(1, repair2.get());
        equal(3, show2.get());
        equal(2, sleeps2.get());

        // 首次 showSession 失败且自愈也失败时返回 false
        AtomicInteger repair3 = new AtomicInteger();
        equal(false, VDisplayHelper.invokeVoiceSessionWithRepair("com.google.android.googlequicksearchbox",
                new VDisplayHelper.VoiceSessionOps() {
                    @Override public boolean isActiveFor(String pkg) { return true; }
                    @Override public boolean showSession() { return false; }
                    @Override public boolean repairBinding(String pkg) { repair3.incrementAndGet(); return false; }
                    @Override public void sleepQuietly(long ms) {}
                    @Override public boolean shouldStop() { return false; }
                }));
        equal(1, repair3.get());
    }

    public static void main(String[] args) throws Exception {
        labels();
        effortFlow();
        freshChat();
        freshChatBreenoGate();
        freshSamplingAndOwnership();
        freshDiag();
        performanceModes();
        accessibility();
        scanModesAndPruning();
        safeTapAndHangup();
        daemonHelpers();
        voiceInteractionRepair();
        System.out.println("PASS: effort and cancellation, fresh-chat recheck and Breeno gate, fresh diagnostics, power rollback and generation, display and accessibility, tap and hangup, daemon helpers, voice interaction repair");
    }
}
