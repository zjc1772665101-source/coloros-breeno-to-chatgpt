import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

public class VDisplayHelperTest {
    private static final VDisplayHelper.Box START = new VDisplayHelper.Box(90, 10, 110, 30);
    private static final VDisplayHelper.Box NEW = new VDisplayHelper.Box(190, 10, 210, 30);
    private static final VDisplayHelper.Box EFFORT = new VDisplayHelper.Box(240, 500, 260, 520);
    private static final VDisplayHelper.Box CLOSE = new VDisplayHelper.Box(780, 500, 820, 520);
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
        long time;
        long stopAt = Long.MAX_VALUE;
        Supplier<VDisplayHelper.UiSnapshot> current;
        BiConsumer<Integer, Integer> onTap = (x, y) -> {};

        FakeUi(Supplier<VDisplayHelper.UiSnapshot> current) { this.current = current; }
        public VDisplayHelper.UiSnapshot snapshot() { return current.get(); }
        public boolean tap(int x, int y) { taps.add(x); onTap.accept(x, y); return true; }
        public boolean stopped() { return time >= stopAt; }
        public long now() { return time; }
        public void pause(long milliseconds) { time += milliseconds; }
    }

    private static void labels() {
        equal("pro", VDisplayHelper.parseLevel("Adjust effort. Selected 6 Pro."));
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
        equal(675, VDisplayHelper.nextSliderPosition("pro", 725));
        equal(200, VDisplayHelper.nextSliderPosition("pro", 575));
        equal(765, VDisplayHelper.nextSliderPosition("lower", 725));
        equal(725, VDisplayHelper.nextSliderPosition("ambiguous", 725));
        FakeUi ui = new FakeUi(() -> effort("xhigh"));
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(ui, 8000));
        equal(List.of(), ui.taps);

        FakeUi switched = new FakeUi(() -> slider("ambiguous"));
        switched.onTap = (x, y) -> {
            if (x == 725) switched.current = () -> slider("pro");
            if (x == 675) switched.current = () -> slider("xhigh");
            if (x == CLOSE.cx()) switched.current = () -> effort("xhigh");
        };
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(switched, 8000));
        equal(List.of(725, 675, CLOSE.cx()), switched.taps);

        FakeUi ambiguous = new FakeUi(() -> slider("ambiguous"));
        ambiguous.onTap = (x, y) -> {
            if (x == CLOSE.cx()) ambiguous.current = () -> effort("xhigh");
        };
        equal(VDisplayHelper.EffortResult.XHIGH, VDisplayHelper.ensureVoiceEffortXhigh(ambiguous, 8000));
        equal(List.of(725, CLOSE.cx()), ambiguous.taps);

        FakeUi stuckPro = new FakeUi(() -> slider("pro"));
        stuckPro.onTap = (x, y) -> {
            if (x == 200) stuckPro.current = () -> slider("lower");
            if (x == CLOSE.cx()) stuckPro.current = () -> effort("lower");
        };
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(stuckPro, 8000));
        equal(List.of(675, 625, 575, 200, CLOSE.cx()), stuckPro.taps);

        FakeUi unsafe = new FakeUi(() -> slider("pro"));
        unsafe.onTap = (x, y) -> {
            if (x == CLOSE.cx()) unsafe.current = () -> effort("pro");
            if (x == EFFORT.cx()) unsafe.current = () -> slider("pro");
        };
        equal(VDisplayHelper.EffortResult.UNSAFE, VDisplayHelper.ensureVoiceEffortXhigh(unsafe, 8000));
        equal(END.cx(), unsafe.taps.get(unsafe.taps.size() - 1));

        FakeUi vanishing = new FakeUi(() -> effort("lower"));
        vanishing.onTap = (x, y) -> vanishing.current = VDisplayHelper.UiSnapshot::new;
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(vanishing, 2500));
        equal(List.of(EFFORT.cx()), vanishing.taps);

        FakeUi cancelled = new FakeUi(VDisplayHelper.UiSnapshot::new);
        cancelled.stopAt = 100;
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(cancelled, 8000));
        equal(110L, cancelled.now());
    }

    private static void freshChat() throws Exception {
        FakeUi oldVoice = new FakeUi(() -> effort("xhigh"));
        equal(false, VDisplayHelper.enterFreshChatVoice(oldVoice, 8000, () -> {}));
        equal(List.of(), oldVoice.taps);

        FakeUi oldChat = new FakeUi(() -> home(true, false));
        equal(false, VDisplayHelper.enterFreshChatVoice(oldChat, 8000, () -> {}));
        equal(List.of(), oldChat.taps);

        FakeUi fresh = new FakeUi(() -> home(false, true));
        fresh.onTap = (x, y) -> {
            if (x == NEW.cx()) fresh.current = () -> home(false, false);
            if (x == START.cx()) fresh.current = () -> effort("xhigh");
        };
        equal(true, VDisplayHelper.enterFreshChatVoice(fresh, 8000, () -> {}));
        equal(List.of(NEW.cx(), START.cx()), fresh.taps);

        FakeUi cancelled = new FakeUi(() -> home(false, false));
        cancelled.stopAt = 100;
        equal(false, VDisplayHelper.enterFreshChatVoice(cancelled, 8000, () -> {}));
        equal(List.of(), cancelled.taps);

        equal(true, VDisplayHelper.keyguardHidden(" KeyguardServiceDelegate:\n  showing=false\n Other:\n  showing=true"));
        equal(false, VDisplayHelper.keyguardHidden(" KeyguardServiceDelegate:\n  showing=true\n Other:\n  showing=false"));
        equal(false, VDisplayHelper.keyguardHidden(" Other:\n  showing=false"));
    }

    public static void main(String[] args) throws Exception {
        labels();
        effortFlow();
        freshChat();
        System.out.println("PASS: level parsing, ambiguous labels, slider feedback and Pro recovery, NPE, cancellation, fresh-chat isolation, keyguard");
    }
}
