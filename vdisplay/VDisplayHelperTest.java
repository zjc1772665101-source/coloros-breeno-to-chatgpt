import java.lang.reflect.Field;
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
        long time;
        long stopAt = Long.MAX_VALUE;
        Supplier<VDisplayHelper.UiSnapshot> current;
        BiConsumer<Integer, Integer> onTap = (x, y) -> {};

        FakeUi(Supplier<VDisplayHelper.UiSnapshot> current) { this.current = current; }
        public VDisplayHelper.UiSnapshot snapshot() { return current.get(); }
        public boolean tap(int x, int y) { taps.add(x); tapYs.add(y); onTap.accept(x, y); return true; }
        public boolean stopped() { return time >= stopAt; }
        public long now() { return time; }
        public void pause(long milliseconds) { time += milliseconds; }
        public VDisplayHelper.VoiceUi forRecovery(long deadline) {
            stopAt = deadline;
            return this;
        }
    }

    private static void labels() {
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
        equal(160L, cancelled.now());

        FakeUi cancelledAfterTap = new FakeUi(() -> slider("ambiguous"));
        cancelledAfterTap.onTap = (x, y) -> {
            if (x == 725) {
                cancelledAfterTap.current = () -> slider("pro");
                cancelledAfterTap.stopAt = cancelledAfterTap.now();
                Thread.currentThread().interrupt();
            }
            if (x == 200) cancelledAfterTap.current = () -> slider("lower");
            if (x == CLOSE.cx()) cancelledAfterTap.current = () -> effort("lower");
        };
        equal(VDisplayHelper.EffortResult.NOT_CONFIRMED, VDisplayHelper.ensureVoiceEffortXhigh(cancelledAfterTap, 8000));
        equal(true, Thread.interrupted());
        equal(List.of(725, 200, CLOSE.cx()), cancelledAfterTap.taps);
        equal("lower", cancelledAfterTap.snapshot().effortLevel);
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
        fresh.onTap = (x, y) -> fresh.current = () -> effort("xhigh");
        long[] steps = new long[3];
        equal(true, VDisplayHelper.enterFreshChatVoice(fresh, 4000, starting::incrementAndGet, () -> {
            VDisplayHelper.UiSnapshot updated = home(false, false);
            updated.startBtn = updatedStart;
            fresh.current = () -> updated;
            return true;
        }, steps));
        equal(List.of(updatedStart.cx()), fresh.taps);
        equal(1, starting.get());
        equal(true, steps[1] >= 180 && steps[2] >= steps[1]);
    }

    public static final class FakePower {
        final List<String> calls = new ArrayList<>();
        int failEnable;
        int failDisable;

        public void setPowerMode(int mode, boolean enabled) {
            calls.add(mode + ":" + enabled);
            if (mode == (enabled ? failEnable : failDisable)) {
                throw new IllegalStateException("power call failed after being applied");
            }
        }
    }

    private static void performanceModes() throws Exception {
        Field setPowerMode = VDisplayHelper.class.getDeclaredField("sPmSetPowerMode");
        setPowerMode.setAccessible(true);
        Object previousMethod = setPowerMode.get(null);
        setPowerMode.set(null, FakePower.class.getMethod("setPowerMode", int.class, boolean.class));
        try {
            FakePower halfOpen = new FakePower();
            halfOpen.failEnable = 3;
            halfOpen.failDisable = 3;
            equal(0L, VDisplayHelper.PerfController.engage(halfOpen, 60000));
            equal(List.of("5:true", "3:true", "3:false", "5:false"), halfOpen.calls);

            FakePower firstMode = new FakePower();
            firstMode.failEnable = 5;
            equal(0L, VDisplayHelper.PerfController.engage(firstMode, 60000));
            equal(List.of("5:true", "5:false"), firstMode.calls);

            FakePower shared = new FakePower();
            long oldGen = VDisplayHelper.PerfController.engage(shared, 60000);
            long latestGen = VDisplayHelper.PerfController.engage(shared, 60000);
            equal(true, oldGen > 0 && latestGen > oldGen);
            VDisplayHelper.PerfController.release(oldGen);
            equal(List.of("5:true", "3:true", "5:true", "3:true"), shared.calls);
            VDisplayHelper.PerfController.release(latestGen);
            equal(List.of("5:true", "3:true", "5:true", "3:true", "3:false", "5:false"), shared.calls);
        } finally {
            VDisplayHelper.PerfController.forceReleaseAll();
            setPowerMode.set(null, previousMethod);
        }
    }

    public static final class Rect {
        public int left, top, right, bottom;
    }

    public static final class Node {
        final String label;
        final boolean visible;
        final List<Node> children;
        Node(String label, boolean visible, Node... children) {
            this.label = label;
            this.visible = visible;
            this.children = List.of(children);
        }
        public String pkg() { return "com.openai.chatgpt"; }
        public String desc() { return label; }
        public String text() { return ""; }
        public boolean visible() { return visible; }
        public boolean enabled() { return true; }
        public int count() { return children.size(); }
        public Node child(int i) { return children.get(i); }
        public void bounds(Rect rect) { rect.right = rect.bottom = 20; }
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

        VDisplayHelper.UiaSession uia = new VDisplayHelper.UiaSession();
        uia.mGetPkg = Node.class.getMethod("pkg");
        uia.mGetDesc = Node.class.getMethod("desc");
        uia.mGetText = Node.class.getMethod("text");
        uia.mIsVisibleToUser = Node.class.getMethod("visible");
        uia.mIsEnabled = Node.class.getMethod("enabled");
        uia.mGetChildCount = Node.class.getMethod("count");
        uia.mGetChild = Node.class.getMethod("child", int.class);
        uia.mGetBounds = Node.class.getMethod("bounds", Rect.class);
        uia.rectCtor = Rect.class.getConstructor();
        uia.fLeft = Rect.class.getField("left");
        uia.fTop = Rect.class.getField("top");
        uia.fRight = Rect.class.getField("right");
        uia.fBottom = Rect.class.getField("bottom");
        Node end = new Node("End voice", true);
        Node nested = end;
        for (int i = 0; i < 127; i++) nested = new Node("", false, nested);
        Node root = new Node("New chat", false, new Node("Start voice", false), nested);
        VDisplayHelper.UiSnapshot snap = new VDisplayHelper.UiSnapshot();
        uia.walkNode(root, snap, new ArrayList<>(), new ArrayList<>(), 0);
        equal(false, snap.inExistingChat);
        equal(true, snap.startBtn == null);
        equal(end, snap.endNode);
    }

    private static void safeTapAndHangup() throws Exception {
        VDisplayHelper.UiSnapshot snap = slider("lower");
        snap.closeBtn = null;
        FakeUi ui = new FakeUi(() -> snap);
        equal(true, VDisplayHelper.closeSlider(ui, snap));
        equal(List.of(150), ui.tapYs);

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
        boolean confirmed = VDisplayHelper.confirmHangup(() -> VDisplayHelper.VoiceService.ACTIVE,
                () -> true, () -> polls.incrementAndGet() > 3, deadline);
        equal("HANGUP_UNCONFIRMED", VDisplayHelper.hangupReason("STOP_REQUESTED", confirmed));
        equal("HANDOFF_TO_MAIN_DISPLAY", VDisplayHelper.exitReason("HANDOFF_TO_MAIN_DISPLAY", true, false));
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
        VDisplayHelper.LogMatch m0 = matcher.match("01-01 00:00:02.200 1000 1 1 I PowerManagerService: Waking up from Dozing (uid=10075, reason=WAKE_REASON_APPLICATION, details=WakeupService:)...", 17);
        equal("voice_pms_wakeup", m0.reason);
        equal("voice", m0.sourceKind);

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
        performanceModes();
        accessibility();
        safeTapAndHangup();
        daemonHelpers();
        voiceInteractionRepair();
        System.out.println("PASS: effort and cancellation, fresh-chat recheck and Breeno gate, power rollback and generation, display and accessibility, tap and hangup, daemon helpers, voice interaction repair");
    }
}
