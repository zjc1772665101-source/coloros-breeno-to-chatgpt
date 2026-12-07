import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public class VDisplayHelper {
    private static final int FLAG_PUBLIC = 1;
    private static final int FLAG_OWN_CONTENT_ONLY = 8;
    private static final int FLAG_SUPPORTS_TOUCH = 64;
    private static final int FLAG_ROTATES_WITH_CONTENT = 128;
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 256;
    private static final int FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 512;
    private static final int FLAG_TRUSTED = 1024;
    private static final int FLAG_OWN_DISPLAY_GROUP = 2048;
    private static final int FLAG_ALWAYS_UNLOCKED = 4096;
    private static final int FLAG_TOUCH_FEEDBACK_DISABLED = 8192;
    private static final int FLAG_OWN_FOCUS = 16384;
    private static final int FLAG_STEAL_TOP_FOCUS_DISABLED = 65536;

    private static final int PARTIAL_WAKE_LOCK = 1;
    private static final int POWER_MODE_FIXED_PERFORMANCE = 3;
    private static final int POWER_MODE_LAUNCH = 5;
    private static final int POWER_BOOST_INTERACTION = 0;
    private static final long PERF_BOOST_MAX_MS = 6500;
    private static final int SOURCE_TOUCHSCREEN = 0x00001002;
    private static final int ACTION_DOWN = 0;
    private static final int ACTION_UP = 1;
    private static final int ACTION_CANCEL = 3;
    private static final int TYPE_APPLICATION = 1;
    private static final long HANGUP_BUDGET_MS = 4400;
    private static final long EFFORT_RECOVERY_MS = 1200;
    private static final int INJECT_MODE_WAIT_FOR_FINISH = 2;
    private static final int ACTION_CLICK = 16;

    private static final String CHATGPT_PKG = "com.openai.chatgpt";
    private static final String CHATGPT_MAIN_COMPONENT = CHATGPT_PKG + "/.MainActivity";
    private static final String CHATGPT_ASSIST_COMPONENT = CHATGPT_PKG + "/com.openai.feature.assistant.impl.AssistantVoiceInteractionService";
    private static final String SPEECH_ASSIST_PKG = "com.heytap.speechassist";
    private static final String WAKEUP_PKG = "com.oplus.ovoicemanager.wakeup";
    private static final String GOOGLE_ASSIST_PKG = "com.google.android.googlequicksearchbox";
    private static final String GOOGLE_ASSIST_COMPONENT = GOOGLE_ASSIST_PKG + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    private static final String GEMINI_ENTRY_COMPONENT = "com.google.android.apps.bard/.shellapp.BardEntryPointActivity";
    private static final String ASSISTANT_ROLE = "android.app.role.ASSISTANT";
    private static final String NEW_CHAT_URL = "https://chatgpt.com/";
    private static final String VOICE_URL = "https://chatgpt.com/voice";
    private static final String CTRL_SOCKET_NAME = "breeno2chatgpt.ctrl";
    private static final int VOICE_SESSION_FLAGS = 4;

    private static final String VOICE_SERVICE = "com.openai.voice.webrtc.VoiceModeForegroundService";
    private static final BooleanSupplier NEVER_STOP = () -> false;

    private static volatile boolean sStopRequested = false;
    private static final Object sMainLooperLock = new Object();

    private static void ensureMainLooper() {
        synchronized (sMainLooperLock) {
            try {
                Class<?> looperCls = Class.forName("android.os.Looper");
                if (looperCls.getMethod("getMainLooper").invoke(null) != null) return;
                CountDownLatch ready = new CountDownLatch(1);
                Thread t = new Thread(() -> {
                    try {
                        looperCls.getMethod("prepareMainLooper").invoke(null);
                    } catch (Throwable ignored) {
                    } finally {
                        ready.countDown();
                    }
                    try {
                        looperCls.getMethod("loop").invoke(null);
                    } catch (Throwable ignored) {}
                }, "b2c-main-looper");
                t.setDaemon(true);
                t.start();
                ready.await(1500, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {}
        }
    }

    static final class Box {
        final int left, top, right, bottom;
        Box(int l, int t, int r, int b) { left = l; top = t; right = r; bottom = b; }
        int width() { return right - left; }
        int height() { return bottom - top; }
        int cx() { return (left + right) / 2; }
        int cy() { return (top + bottom) / 2; }
        boolean valid() { return right > left && bottom > top; }
    }

    static final class UiSnapshot {
        Box startBtn;
        Object startNode;
        Box newChatBtn;
        Object newChatNode;
        Box effortBtn;
        Object effortNode;
        String effortLevel = "unknown";
        Box sliderBar;
        Box closeBtn;
        Object closeNode;
        Box endBtn;
        Object endNode;
        String sliderLabelLevel = "";
        boolean inExistingChat;

        boolean inVoice() { return hasEffortControls() || endBtn != null; }
        boolean hasEffortControls() { return effortBtn != null || sliderBar != null; }

        void resolveSliderLabel(List<Box> boxes, List<String> levels) {
            if (sliderBar == null) return;
            String found = "";
            int maxGap = Math.max(sliderBar.height() * 4, 420);
            for (int i = 0; i < boxes.size(); i++) {
                Box label = boxes.get(i);
                int gap = sliderBar.top - label.bottom;
                if (gap < -30 || gap > maxGap || label.right < sliderBar.left || label.left > sliderBar.right) continue;
                String level = levels.get(i);
                if (!found.isEmpty() && !found.equals(level)) {
                    sliderLabelLevel = "ambiguous";
                    return;
                }
                found = level;
            }
            sliderLabelLevel = parseLevel(found);
        }
    }

    static final class UiaSession {
        Object handlerThread;
        Object uia;
        Method mGetWindowsOnAllDisplays;
        Method mWinGetRoot, mWinIsActive, mWinGetType, mWinGetLayer;
        Method mGetPkg;
        Method mGetDesc;
        Method mGetText;
        Method mIsEnabled;
        Method mIsVisibleToUser;
        Method mIsClickable;
        Method mPerformAction;
        Method mGetChildCount;
        Method mGetChild;
        Method mGetBounds;
        Constructor<?> rectCtor;
        Field fLeft, fTop, fRight, fBottom;
        Object reusableRect;
        final Object uiEventLock = new Object();
        volatile long uiEventSeq = 0;

        static UiaSession connect(BooleanSupplier stopped) throws Exception {
            for (int attempt = 0; ; attempt++) {
                if (stopped.getAsBoolean()) throw new InterruptedException("UiAutomation cancelled");
                UiaSession session = new UiaSession();
                try {
                    session.open();
                    if (stopped.getAsBoolean()) throw new InterruptedException("UiAutomation cancelled");
                    return session;
                } catch (InterruptedException e) {
                    session.close();
                    throw e;
                } catch (Exception e) {
                    session.close();
                    if (attempt >= 3) throw e;
                    Thread.sleep(150);
                }
            }
        }

        private void open() throws Exception {
            ensureMainLooper();

            Class<?> htCls = Class.forName("android.os.HandlerThread");
            handlerThread = htCls.getConstructor(String.class).newInstance("b2c-uia");
            htCls.getMethod("start").invoke(handlerThread);
            Object looper = htCls.getMethod("getLooper").invoke(handlerThread);

            Object conn = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance();
            Class<?> uiaCls = Class.forName("android.app.UiAutomation");
            for (Constructor<?> c : uiaCls.getDeclaredConstructors()) {
                c.setAccessible(true);
                Class<?>[] pt = c.getParameterTypes();
                if (pt.length == 2 && "android.os.Looper".equals(pt[0].getName())) {
                    uia = c.newInstance(looper, conn);
                    break;
                }
            }
            if (uia == null) throw new IllegalStateException("UiAutomation constructor not found");

            // FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES = 1，不干扰已有无障碍服务
            try {
                uiaCls.getMethod("connect", int.class).invoke(uia, 1);
            } catch (NoSuchMethodException e) {
                uiaCls.getMethod("connect").invoke(uia);
            }
            Object info = uiaCls.getMethod("getServiceInfo").invoke(uia);
            if (info != null) {
                Field fl = info.getClass().getField("flags");
                // FLAG_RETRIEVE_INTERACTIVE_WINDOWS(64) | FLAG_INCLUDE_NOT_IMPORTANT_VIEWS(2)
                fl.setInt(info, fl.getInt(info) | 64 | 2);
                uiaCls.getMethod("setServiceInfo", info.getClass()).invoke(uia, info);
            }

            mGetWindowsOnAllDisplays = uiaCls.getMethod("getWindowsOnAllDisplays");
            Class<?> winCls = Class.forName("android.view.accessibility.AccessibilityWindowInfo");
            mWinGetRoot = winCls.getMethod("getRoot");
            mWinIsActive = winCls.getMethod("isActive");
            mWinGetType = winCls.getMethod("getType");
            mWinGetLayer = winCls.getMethod("getLayer");
            Class<?> nodeCls = Class.forName("android.view.accessibility.AccessibilityNodeInfo");
            mGetPkg = nodeCls.getMethod("getPackageName");
            mGetDesc = nodeCls.getMethod("getContentDescription");
            mGetText = nodeCls.getMethod("getText");
            mIsEnabled = nodeCls.getMethod("isEnabled");
            mIsVisibleToUser = nodeCls.getMethod("isVisibleToUser");
            mIsClickable = nodeCls.getMethod("isClickable");
            mPerformAction = nodeCls.getMethod("performAction", int.class);
            mGetChildCount = nodeCls.getMethod("getChildCount");
            mGetChild = nodeCls.getMethod("getChild", int.class);
            Class<?> rectCls = Class.forName("android.graphics.Rect");
            mGetBounds = nodeCls.getMethod("getBoundsInScreen", rectCls);
            rectCtor = rectCls.getConstructor();
            fLeft = rectCls.getField("left");
            fTop = rectCls.getField("top");
            fRight = rectCls.getField("right");
            fBottom = rectCls.getField("bottom");
            reusableRect = rectCtor.newInstance();
            attachEventListener(uiaCls);
        }

        private void attachEventListener(Class<?> uiaCls) {
            try {
                Class<?> listenerCls = Class.forName("android.app.UiAutomation$OnAccessibilityEventListener");
                Class<?> eventCls = Class.forName("android.view.accessibility.AccessibilityEvent");
                Method mEventPkg = eventCls.getMethod("getPackageName");
                Object proxy = Proxy.newProxyInstance(listenerCls.getClassLoader(), new Class<?>[]{listenerCls}, (p, m, args) -> {
                    switch (m.getName()) {
                        case "equals": return p == args[0];
                        case "hashCode": return System.identityHashCode(p);
                        case "toString": return "b2c-uia-event-listener";
                        default: break;
                    }
                    if ("onAccessibilityEvent".equals(m.getName()) && args != null && args.length == 1 && args[0] != null) {
                        try {
                            Object pkg = mEventPkg.invoke(args[0]);
                            if (pkg != null && CHATGPT_PKG.contentEquals(pkg.toString())) {
                                synchronized (uiEventLock) {
                                    uiEventSeq++;
                                    uiEventLock.notifyAll();
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                    return null;
                });
                uiaCls.getMethod("setOnAccessibilityEventListener", listenerCls).invoke(uia, proxy);
            } catch (Throwable ignored) {}
        }

        void awaitUiEvent(long observedSeq, long maxMs, BooleanSupplier stopped) throws InterruptedException {
            if (maxMs <= 0 || stopped.getAsBoolean()) return;
            long end = nowMillis() + maxMs;
            synchronized (uiEventLock) {
                while (!stopped.getAsBoolean() && uiEventSeq == observedSeq) {
                    long rem = end - nowMillis();
                    if (rem <= 0) break;
                    uiEventLock.wait(Math.min(rem, 40));
                }
            }
        }

        synchronized void close() {
            if (uia != null) {
                try { uia.getClass().getMethod("disconnect").invoke(uia); } catch (Throwable ignored) {}
                uia = null;
            }
            if (handlerThread != null) {
                try { handlerThread.getClass().getMethod("quitSafely").invoke(handlerThread); } catch (Throwable ignored) {}
                handlerThread = null;
            }
        }

        private List<?> windows(int displayId) throws Exception {
            Object all = mGetWindowsOnAllDisplays.invoke(uia);
            Object list = all.getClass().getMethod("get", int.class).invoke(all, displayId);
            return list instanceof List ? (List<?>) list : java.util.Collections.emptyList();
        }

        private boolean chatGptRoot(Object root) throws Exception {
            return root != null && CHATGPT_PKG.contentEquals(String.valueOf(mGetPkg.invoke(root)));
        }

        synchronized boolean chatGptFocusedOnMain() {
            try {
                List<MainWindow> windows = new ArrayList<>();
                for (Object window : windows(0)) {
                    try {
                        int type = (Integer) mWinGetType.invoke(window);
                        // An IME can be focused while its application window stays active.
                        if (type != TYPE_APPLICATION) continue;
                        boolean active = (Boolean) mWinIsActive.invoke(window);
                        if (active) windows.add(new MainWindow(type, true, (Integer) mWinGetLayer.invoke(window),
                                chatGptRoot(mWinGetRoot.invoke(window))));
                    } catch (Exception ignored) {}
                }
                return focusedChatGptWindow(windows);
            } catch (Exception ignored) {}
            return false;
        }

        synchronized boolean tapLiveEnd(int displayId, long deadline) {
            if (Thread.currentThread().isInterrupted() || remainingMillis(deadline) == 0) return false;
            UiSnapshot live = snapshot(displayId);
            if (live.endBtn == null || Thread.currentThread().isInterrupted() || remainingMillis(deadline) == 0) return false;
            try {
                // AccessibilityNodeInfo.ACTION_CLICK
                if (Boolean.TRUE.equals(mPerformAction.invoke(live.endNode, 16))) return true;
            } catch (Exception ignored) {}
            return injectTap(displayId, live.endBtn.cx(), live.endBtn.cy(),
                    () -> remainingMillis(deadline) > 0, deadline);
        }

        synchronized UiSnapshot snapshot(int displayId) {
            UiSnapshot snap = new UiSnapshot();
            List<Box> labelBoxes = new ArrayList<>();
            List<String> labelLevels = new ArrayList<>();
            try {
                List<?> wins = windows(displayId);
                Object topAppRoot = null;
                int topAppLayer = Integer.MIN_VALUE;
                boolean topAppActive = false;
                List<Object> extraRoots = new ArrayList<>();
                for (Object window : wins) {
                    try {
                        int type = (Integer) mWinGetType.invoke(window);
                        if (type != TYPE_APPLICATION) continue;
                        Object root = mWinGetRoot.invoke(window);
                        if (!chatGptRoot(root)) continue;
                        boolean active = (Boolean) mWinIsActive.invoke(window);
                        int layer = (Integer) mWinGetLayer.invoke(window);
                        if (topAppRoot == null || (active && !topAppActive)
                                || (active == topAppActive && layer > topAppLayer)) {
                            topAppRoot = root;
                            topAppLayer = layer;
                            topAppActive = active;
                        } else if (active && layer >= topAppLayer) {
                            extraRoots.add(root);
                        }
                    } catch (Exception ignored) {}
                }
                if (topAppRoot != null) walkNode(topAppRoot, snap, labelBoxes, labelLevels, 0);
                for (Object extra : extraRoots) walkNode(extra, snap, labelBoxes, labelLevels, 0);
            } catch (Exception ignored) {}
            snap.resolveSliderLabel(labelBoxes, labelLevels);
            return snap;
        }

        void walkNode(Object node, UiSnapshot snap, List<Box> labelBoxes, List<String> labelLevels, int depth) throws Exception {
            if (node == null || depth > 128) return;
            CharSequence descCs = (CharSequence) mGetDesc.invoke(node);
            CharSequence txtCs = (CharSequence) mGetText.invoke(node);
            if (descCs != null || txtCs != null) {
                String desc = descCs == null ? "" : descCs.toString().trim();
                String txt = txtCs == null ? "" : txtCs.toString().trim();
                if (!desc.isEmpty() || !txt.isEmpty()) {
                    CharSequence pkgCs = (CharSequence) mGetPkg.invoke(node);
                    if (pkgCs != null && CHATGPT_PKG.equals(pkgCs.toString())
                            && (Boolean) mIsVisibleToUser.invoke(node) && (Boolean) mIsEnabled.invoke(node)) {
                        Box box = readBox(node);
                        if (box.valid()) {
                            String dl = desc.toLowerCase(Locale.ROOT);
                            String tl = txt.toLowerCase(Locale.ROOT);
                            if (dl.startsWith("调整强度") || dl.startsWith("adjust effort") || dl.startsWith("effort")) {
                                snap.effortBtn = box;
                                snap.effortNode = node;
                                snap.effortLevel = parseLevel(dl);
                            } else if (dl.equals("开始语音对话") || dl.equals("start voice")
                                    || dl.equals("start voice conversation") || dl.equals("start voice mode")
                                    || dl.equals("voice")) {
                                snap.startBtn = box;
                                snap.startNode = node;
                            } else if (dl.equals("新聊天") || dl.equals("新建聊天") || dl.equals("new chat")) {
                                snap.newChatBtn = box;
                                snap.newChatNode = node;
                                snap.inExistingChat = true;
                            } else if (dl.startsWith("调整智能级别") || dl.startsWith("adjust intelligence")) {
                                snap.sliderBar = box;
                            } else if (dl.equals("关闭") || dl.equals("close")) {
                                snap.closeBtn = box;
                                snap.closeNode = node;
                            } else if (snap.endBtn == null && (dl.equals("结束") || dl.equals("end")
                                    || dl.equals("end voice") || dl.equals("end voice mode"))) {
                                snap.endBtn = box;
                                snap.endNode = node;
                            } else if (dl.equals("编辑菜单") || dl.equals("edit menu")
                                    || dl.equals("朗读") || dl.equals("read aloud")
                                    || dl.equals("分享") || dl.equals("share")) {
                                snap.inExistingChat = true;
                            }
                            if (isSliderLabelText(tl)) {
                                labelBoxes.add(box);
                                labelLevels.add(tl.replace('\u00a0', ' ').replace("extra-high", "extra high"));
                            }
                        }
                    }
                }
            }
            int childCount = (Integer) mGetChildCount.invoke(node);
            for (int i = 0; i < childCount; i++) {
                Object child = mGetChild.invoke(node, i);
                if (child != null) walkNode(child, snap, labelBoxes, labelLevels, depth + 1);
            }
        }

        private Box readBox(Object node) throws Exception {
            Object r = reusableRect != null ? reusableRect : (reusableRect = rectCtor.newInstance());
            mGetBounds.invoke(node, r);
            return new Box(fLeft.getInt(r), fTop.getInt(r), fRight.getInt(r), fBottom.getInt(r));
        }
    }

    static final class MainWindow {
        final int type, layer;
        final boolean active, chatGpt;

        MainWindow(int type, boolean active, int layer, boolean chatGpt) {
            this.type = type;
            this.active = active;
            this.layer = layer;
            this.chatGpt = chatGpt;
        }
    }

    static boolean focusedChatGptWindow(List<MainWindow> windows) {
        MainWindow top = null;
        for (MainWindow window : windows) {
            if (window.type == TYPE_APPLICATION && window.active && (top == null || window.layer > top.layer)) {
                top = window;
            }
        }
        return top != null && top.chatGpt;
    }

    static String parseLevel(String s) {
        if (s == null || s.isEmpty()) return "unknown";
        String low = s.toLowerCase(Locale.ROOT).replace('\u00a0', ' ');
        if (PRO_LABEL.matcher(low).find()) return "pro";
        if (low.contains("极高") || low.contains("extra high") || low.contains("extra-high") || low.contains("xhigh")) {
            return "xhigh";
        }
        if (low.contains("即时") || low.contains("instant")
                || low.contains("低") || low.contains("low")
                || low.contains("中") || low.contains("medium") || low.contains("standard")
                || low.contains("高") || low.contains("high")) {
            return "lower";
        }
        return "unknown";
    }

    private static final Pattern PRO_LABEL = Pattern.compile("(?<![a-z])pro(?![a-z])");

    static boolean isSliderLabelText(String s) {
        if (s == null || s.isEmpty() || s.length() > 28) return false;
        String clean = s.replace('\u00a0', ' ').trim().toLowerCase(Locale.ROOT);
        return clean.matches("^([0-9]+(\\.[0-9]+)?\\s*)?(极高|pro|即时|低|中|高|instant|low|medium|standard|high|extra[ -]+high|xhigh)$");
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("Usage: VDisplayHelper <app_xhigh|voice_xhigh|vscreen|vscreen_test|daemon|ctrl> [args...]");
            System.exit(2);
        }
        String cmd = args[0];
        if ("app_xhigh".equals(cmd)) {
            int rc = runMainDisplayFlow(true);
            System.exit(rc);
        } else if ("voice_xhigh".equals(cmd)) {
            int rc = runMainDisplayFlow(false);
            System.exit(rc);
        } else if ("vscreen".equals(cmd) || "vscreen_test".equals(cmd)) {
            boolean testOnly = "vscreen_test".equals(cmd);
            String subMode = args.length > 1 ? args[1] : "app_xhigh";
            int w = args.length > 2 ? Integer.parseInt(args[2]) : 0;
            int h = args.length > 3 ? Integer.parseInt(args[3]) : 0;
            int dpi = args.length > 4 ? Integer.parseInt(args[4]) : 0;
            String stateDir = "/data/local/tmp/breeno2chatgpt.state/";
            String stateFile = args.length > 5 ? args[5] : stateDir + "vdisplay.state";
            String stopFile = args.length > 6 ? args[6] : stateDir + "vdisplay.stop";
            int rc = runVscreenSession(subMode, w, h, dpi, stateFile, stopFile, testOnly);
            System.exit(rc);
        } else if ("daemon".equals(cmd)) {
            String confFile = args.length > 1 ? args[1] : "/data/local/tmp/breeno2chatgpt.conf";
            String logFile = args.length > 2 ? args[2] : "/data/local/tmp/breeno2chatgpt.log";
            String pidFile = args.length > 3 ? args[3] : "/data/local/tmp/breeno2chatgpt.pid";
            String stateDir = args.length > 4 ? args[4] : "/data/local/tmp/breeno2chatgpt.state";
            String wakeupUid = args.length > 5 ? args[5] : "";
            int rc = runDaemonServer(confFile, logFile, pidFile, stateDir, wakeupUid);
            System.exit(rc);
        } else if ("ctrl".equals(cmd)) {
            if (args.length < 2) {
                System.err.println("Usage: VDisplayHelper ctrl <command> [arg]");
                System.exit(2);
            }
            StringBuilder line = new StringBuilder(args[1]);
            for (int i = 2; i < args.length; i++) line.append(' ').append(args[i]);
            int rc = runCtrlClient(line.toString());
            System.exit(rc);
        } else {
            System.err.println("Unknown command: " + cmd);
            System.exit(2);
        }
    }

    private static void log(String msg) {
        System.out.println("[VDisplayHelper] " + msg);
        System.out.flush();
    }

    private static volatile Object sCachedDm;
    private static volatile Object sCachedDmg;
    private static volatile Object sCachedPm;
    private static volatile Object sCachedWm;
    private static volatile Object sCachedAm;
    private static volatile Object sCachedAtm;
    private static volatile Object sCachedVis;
    private static volatile Object sCachedRole;
    private static volatile Method sPmSetPowerMode;
    private static volatile Method sPmSetPowerBoost;
    private static volatile Method sAmForceStop;
    private static volatile Method sAmGetServices;
    private static volatile Method sAtmStartActivityAsUser;
    private static volatile Method sVisShowSession;
    private static volatile Method sVisGetActiveService;
    private static volatile Method sRoleGetHolders;
    private static volatile Method sWmIsKeyguardLocked;
    private static volatile Method sDmgGetDisplayInfo;
    private static volatile Field sDisplayInfoState;
    private static volatile Field sRunningServiceField;
    private static volatile int[] sCachedHalfSpec;

    private static Object getDisplayManagerGlobal() throws Exception {
        if (sCachedDmg != null) return sCachedDmg;
        Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
        sCachedDmg = dmgCls.getMethod("getInstance").invoke(null);
        sDmgGetDisplayInfo = dmgCls.getMethod("getDisplayInfo", int.class);
        return sCachedDmg;
    }

    private static Object getIDisplayManager() throws Exception {
        if (sCachedDm != null) return sCachedDm;
        Object dmg = getDisplayManagerGlobal();
        Field f = dmg.getClass().getDeclaredField("mDm");
        f.setAccessible(true);
        sCachedDm = f.get(dmg);
        return sCachedDm;
    }

    private static Object getBinderService(String name, String stubClass) throws Exception {
        Class<?> smCls = Class.forName("android.os.ServiceManager");
        Object binder = smCls.getMethod("getService", String.class).invoke(null, name);
        if (binder == null) throw new IllegalStateException("service unavailable: " + name);
        return Class.forName(stubClass).getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
    }

    private static Object getIPowerManager() throws Exception {
        if (sCachedPm != null) return sCachedPm;
        Object pm = getBinderService("power", "android.os.IPowerManager$Stub");
        try { sPmSetPowerMode = pm.getClass().getMethod("setPowerMode", int.class, boolean.class); } catch (Throwable ignored) {}
        try { sPmSetPowerBoost = pm.getClass().getMethod("setPowerBoost", int.class, int.class); } catch (Throwable ignored) {}
        sCachedPm = pm;
        return pm;
    }

    private static Object getIWindowManager() throws Exception {
        if (sCachedWm != null) return sCachedWm;
        Object wm = getBinderService("window", "android.view.IWindowManager$Stub");
        try { sWmIsKeyguardLocked = wm.getClass().getMethod("isKeyguardLocked"); } catch (Throwable ignored) {}
        sCachedWm = wm;
        return wm;
    }

    private static Object getIActivityManager() throws Exception {
        if (sCachedAm != null) return sCachedAm;
        Object am = getBinderService("activity", "android.app.IActivityManager$Stub");
        try { sAmForceStop = am.getClass().getMethod("forceStopPackage", String.class, int.class); } catch (Throwable ignored) {}
        try { sAmGetServices = am.getClass().getMethod("getServices", int.class, int.class); } catch (Throwable ignored) {}
        sCachedAm = am;
        return am;
    }

    private static Object getIActivityTaskManager() throws Exception {
        if (sCachedAtm != null) return sCachedAtm;
        Object atm = getBinderService("activity_task", "android.app.IActivityTaskManager$Stub");
        try {
            sAtmStartActivityAsUser = atm.getClass().getMethod("startActivityAsUser",
                    Class.forName("android.app.IApplicationThread"), String.class, String.class,
                    Class.forName("android.content.Intent"), String.class, Class.forName("android.os.IBinder"),
                    String.class, int.class, int.class, Class.forName("android.app.ProfilerInfo"),
                    Class.forName("android.os.Bundle"), int.class);
        } catch (Throwable ignored) {}
        sCachedAtm = atm;
        return atm;
    }

    private static Object getIVoiceInteractionManagerService() throws Exception {
        if (sCachedVis != null) return sCachedVis;
        Object vis = getBinderService("voiceinteraction", "com.android.internal.app.IVoiceInteractionManagerService$Stub");
        try {
            sVisShowSession = vis.getClass().getMethod("showSessionFromSession",
                    Class.forName("android.os.IBinder"), Class.forName("android.os.Bundle"), int.class, String.class);
        } catch (Throwable ignored) {}
        try {
            sVisGetActiveService = vis.getClass().getMethod("getActiveServiceComponentName");
        } catch (Throwable ignored) {}
        sCachedVis = vis;
        return vis;
    }

    static String defaultVoiceInteractionComponent(String targetPkg) {
        if (GOOGLE_ASSIST_PKG.equals(targetPkg)) return GOOGLE_ASSIST_COMPONENT;
        if (CHATGPT_PKG.equals(targetPkg)) return CHATGPT_ASSIST_COMPONENT;
        return null;
    }

    static String parseVoiceInteractionComponent(String targetPkg, String pmQueryOutput) {
        if (targetPkg == null || targetPkg.isEmpty()) return null;
        if (pmQueryOutput != null && !pmQueryOutput.isEmpty()) {
            boolean inServiceInfo = false;
            String svcName = null;
            String svcPkg = null;
            boolean enabled = true;
            boolean hasBindPerm = false;
            String[] lines = pmQueryOutput.split("\n");
            for (int i = 0; i <= lines.length; i++) {
                String line = i < lines.length ? lines[i].trim() : "Service #END";
                if (line.startsWith("Service #") || line.startsWith("ApplicationInfo:")) {
                    if (inServiceInfo && targetPkg.equals(svcPkg) && svcName != null && !svcName.isEmpty()
                            && enabled && hasBindPerm) {
                        return targetPkg + "/" + svcName;
                    }
                    inServiceInfo = false;
                    if (line.startsWith("Service #")) {
                        svcName = null;
                        svcPkg = null;
                        enabled = true;
                        hasBindPerm = false;
                    }
                    continue;
                }
                if ("ServiceInfo:".equals(line)) {
                    inServiceInfo = true;
                    svcName = null;
                    svcPkg = null;
                    enabled = true;
                    hasBindPerm = false;
                    continue;
                }
                if (!inServiceInfo) continue;
                if (line.startsWith("name=")) {
                    svcName = line.substring("name=".length()).trim();
                } else if (line.startsWith("packageName=")) {
                    svcPkg = line.substring("packageName=".length()).trim();
                } else if (line.contains("enabled=false")) {
                    enabled = false;
                } else if (line.startsWith("permission=android.permission.BIND_VOICE_INTERACTION")) {
                    hasBindPerm = true;
                }
            }
        }
        return defaultVoiceInteractionComponent(targetPkg);
    }

    interface VoiceSessionOps {
        boolean isActiveFor(String targetPkg);
        boolean showSession();
        boolean repairBinding(String targetPkg);
        void sleepQuietly(long ms);
        boolean shouldStop();
    }

    static boolean invokeVoiceSessionWithRepair(String targetPkg, VoiceSessionOps ops) {
        boolean repaired = false;
        if (!ops.isActiveFor(targetPkg)) {
            repaired = ops.repairBinding(targetPkg);
        }
        if (ops.showSession()) return true;
        if (!repaired) {
            repaired = ops.repairBinding(targetPkg);
        }
        if (!repaired) return false;
        for (int attempt = 0; attempt < 8 && !ops.shouldStop(); attempt++) {
            ops.sleepQuietly(150);
            if (ops.showSession()) return true;
        }
        return false;
    }

    private static Object getIRoleManager() throws Exception {
        if (sCachedRole != null) return sCachedRole;
        Object role = getBinderService("role", "android.app.role.IRoleManager$Stub");
        try { sRoleGetHolders = role.getClass().getMethod("getRoleHoldersAsUser", String.class, int.class); } catch (Throwable ignored) {}
        sCachedRole = role;
        return role;
    }

    private static void prewarmServices() {
        try { getIPowerManager(); } catch (Throwable ignored) {}
        try { getIWindowManager(); } catch (Throwable ignored) {}
        try { getIDisplayManager(); } catch (Throwable ignored) {}
        try { getIActivityManager(); } catch (Throwable ignored) {}
        try { getIActivityTaskManager(); } catch (Throwable ignored) {}
        try { getIVoiceInteractionManagerService(); } catch (Throwable ignored) {}
        try { getIRoleManager(); } catch (Throwable ignored) {}
        try { resolveVirtualDisplaySpec(0, 0, 0); } catch (Throwable ignored) {}
    }

    static int[] computeHalfDisplaySpec(int lw, int lh, int ld) {
        if (lw < 480 || lh < 800 || ld < 160) return new int[]{720, 1600, 320};
        // 保持与主屏严格一致的逻辑 dp，同时将渲染像素降至 ~3/8（安全下限 460px / 200dpi）以加速 Compose 首帧。
        double scale = Math.max(0.375, Math.max(460.0 / lw, 200.0 / ld));
        if (scale > 0.5) scale = 0.5;
        int w = Math.max(460, ((int) Math.round(lw * scale)) & ~1);
        int h = Math.max(800, ((int) Math.round(lh * scale)) & ~1);
        int dpi = Math.max(160, (int) Math.round(ld * scale));
        return new int[]{w, h, dpi};
    }

    private static int[] resolveVirtualDisplaySpec(int reqW, int reqH, int reqDpi) {
        if (reqW > 0 && reqH > 0 && reqDpi > 0) return new int[]{reqW, reqH, reqDpi};
        if (sCachedHalfSpec != null) return sCachedHalfSpec;
        try {
            Object dmg = getDisplayManagerGlobal();
            Object info = sDmgGetDisplayInfo.invoke(dmg, 0);
            int lw = info.getClass().getField("logicalWidth").getInt(info);
            int lh = info.getClass().getField("logicalHeight").getInt(info);
            int ld = info.getClass().getField("logicalDensityDpi").getInt(info);
            sCachedHalfSpec = computeHalfDisplaySpec(lw, lh, ld);
            return sCachedHalfSpec;
        } catch (Throwable ignored) {
            return new int[]{720, 1600, 320};
        }
    }

    private static final ScheduledExecutorService sBoostTimer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "b2c-boost-guard");
        t.setDaemon(true);
        return t;
    });

    /**
     * 设备级瞬时性能 Boost 单一所有者（带世代令牌，避免旧会话定时回调误关新会话 Boost）。
     */
    static final class PerfController {
        private static final Object LOCK = new Object();
        private static long sCurrentGen = 0;
        private static boolean sLaunchAttempted;
        private static boolean sFixedPerformanceAttempted;
        private static Object sPower = null;
        private static ScheduledFuture<?> sGuard = null;

        static long engage(Object pm, long maxHoldMs) {
            if (pm == null) return 0;
            synchronized (LOCK) {
                long gen = ++sCurrentGen;
                if (sPower != null && sPower != pm) forceReleaseLocked();
                sPower = pm;
                if (sGuard != null) {
                    sGuard.cancel(false);
                    sGuard = null;
                }
                try {
                    if (sPmSetPowerMode != null) {
                        // An enable call can throw after the mode has changed.
                        sLaunchAttempted = true;
                        sPmSetPowerMode.invoke(pm, POWER_MODE_LAUNCH, true);
                        sFixedPerformanceAttempted = true;
                        sPmSetPowerMode.invoke(pm, POWER_MODE_FIXED_PERFORMANCE, true);
                    }
                    if (sPmSetPowerBoost != null) {
                        sPmSetPowerBoost.invoke(pm, POWER_BOOST_INTERACTION, (int) Math.min(maxHoldMs, 2500));
                    }
                    sGuard = sBoostTimer.schedule(() -> release(gen), maxHoldMs, TimeUnit.MILLISECONDS);
                    return gen;
                } catch (Throwable ignored) {
                    release(gen);
                    return 0;
                }
            }
        }

        static void release(long gen) {
            if (gen <= 0) return;
            synchronized (LOCK) {
                if (gen != sCurrentGen) return;
                forceReleaseLocked();
            }
        }

        static void forceReleaseAll() {
            synchronized (LOCK) {
                sCurrentGen++;
                forceReleaseLocked();
            }
        }

        private static void forceReleaseLocked() {
            if (sGuard != null) {
                sGuard.cancel(false);
                sGuard = null;
            }
            if (sFixedPerformanceAttempted) {
                sFixedPerformanceAttempted = false;
                try { sPmSetPowerMode.invoke(sPower, POWER_MODE_FIXED_PERFORMANCE, false); }
                catch (Throwable ignored) {}
            }
            if (sLaunchAttempted) {
                sLaunchAttempted = false;
                try { sPmSetPowerMode.invoke(sPower, POWER_MODE_LAUNCH, false); }
                catch (Throwable ignored) {}
            }
            sPower = null;
        }
    }

    private static boolean forceStopPackageFast(String pkg, BooleanSupplier stopped) {
        try {
            Object am = getIActivityManager();
            if (sAmForceStop != null) {
                sAmForceStop.invoke(am, pkg, 0);
                return true;
            }
        } catch (Throwable ignored) {}
        return execOut(stopped, "cmd", "activity", "force-stop", pkg).ok();
    }

    private static Object createCallback() throws Exception {
        Class<?> cbCls = Class.forName("android.hardware.display.DisplayManagerGlobal$VirtualDisplayCallback");
        for (Constructor<?> c : cbCls.getDeclaredConstructors()) {
            c.setAccessible(true);
            int n = c.getParameterTypes().length;
            if (n == 2) return c.newInstance(null, null);
            if (n == 1) return c.newInstance((Object) null);
        }
        throw new IllegalStateException("No VirtualDisplayCallback constructor");
    }

    private static Object createImageReader(int w, int h) throws Exception {
        return Class.forName("android.media.ImageReader")
                .getMethod("newInstance", int.class, int.class, int.class, int.class)
                .invoke(null, w, h, 1, 2);
    }

    private static Object getSurface(Object ir) throws Exception {
        return ir.getClass().getMethod("getSurface").invoke(ir);
    }

    private static void closeImageReader(Object ir) {
        if (ir == null) return;
        try { ir.getClass().getMethod("close").invoke(ir); } catch (Throwable ignored) {}
    }

    private static long uptimeMillis() throws ReflectiveOperationException {
        return (Long) Class.forName("android.os.SystemClock").getMethod("uptimeMillis").invoke(null);
    }

    private static int createVirtualDisplay(Object idm, Object cb, Object surface, int w, int h, int dpi) throws Exception {
        int flags = FLAG_PUBLIC
                | FLAG_OWN_CONTENT_ONLY
                | FLAG_SUPPORTS_TOUCH
                | FLAG_ROTATES_WITH_CONTENT
                | FLAG_DESTROY_CONTENT_ON_REMOVAL
                | FLAG_TRUSTED
                | FLAG_OWN_DISPLAY_GROUP
                | FLAG_ALWAYS_UNLOCKED
                | FLAG_TOUCH_FEEDBACK_DISABLED
                | FLAG_OWN_FOCUS
                | FLAG_STEAL_TOP_FOCUS_DISABLED;
        Class<?> bCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
        Object b = bCls.getConstructor(String.class, int.class, int.class, int.class)
                .newInstance("breeno2chatgpt-voice", w, h, dpi);
        bCls.getMethod("setFlags", int.class).invoke(b, flags);
        bCls.getMethod("setSurface", Class.forName("android.view.Surface")).invoke(b, surface);
        Object cfg = bCls.getMethod("build").invoke(b);
        return (Integer) idm.getClass().getMethod("createVirtualDisplay",
                Class.forName("android.hardware.display.VirtualDisplayConfig"),
                Class.forName("android.hardware.display.IVirtualDisplayCallback"),
                Class.forName("android.media.projection.IMediaProjection"),
                String.class).invoke(idm, cfg, cb, null, "com.android.shell");
    }

    private static void releaseVirtualDisplay(Object idm, Object cb) {
        if (idm == null || cb == null) return;
        try {
            idm.getClass().getMethod("releaseVirtualDisplay",
                    Class.forName("android.hardware.display.IVirtualDisplayCallback")).invoke(idm, cb);
        } catch (Throwable ignored) {}
    }

    private static Object acquirePartialWakeLock(Object pm) {
        if (pm == null) return null;
        try {
            Object token = Class.forName("android.os.Binder").getConstructor().newInstance();
            for (Method m : pm.getClass().getMethods()) {
                if (!"acquireWakeLock".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length < 4 || pt[1] != int.class || pt[2] != String.class || pt[3] != String.class) continue;
                Object[] params = new Object[pt.length];
                params[0] = token;
                params[1] = PARTIAL_WAKE_LOCK;
                params[2] = "breeno2chatgpt:vscreen";
                params[3] = "com.android.shell";
                for (int i = 4; i < pt.length; i++) {
                    if (pt[i] == int.class) params[i] = 0;
                    else if (pt[i] == boolean.class) params[i] = false;
                }
                m.invoke(pm, params);
                return token;
            }
        } catch (Exception e) {
            log("WAKELOCK_ACQUIRE_FAILED: " + e);
        }
        return null;
    }

    private static void releasePartialWakeLock(Object pm, Object token) {
        if (pm == null || token == null) return;
        try {
            pm.getClass().getMethod("releaseWakeLock", Class.forName("android.os.IBinder"), int.class)
                    .invoke(pm, token, 0);
        } catch (Throwable ignored) {}
    }

    private static void wakeVirtualDisplay(Object pm, int displayId) {
        if (displayId <= 0) return;
        if (pm == null) {
            log("WAKE_DISPLAY_FAILED display=" + displayId + ": power service unavailable");
            return;
        }
        try {
            pm.getClass().getMethod("wakeUpWithDisplayId",
                    long.class, int.class, String.class, String.class, int.class)
                    .invoke(pm, uptimeMillis(), 2, "breeno2chatgpt:vscreen", "com.android.shell", displayId);
        } catch (Exception e) {
            log("WAKE_DISPLAY_FAILED display=" + displayId + ": " + e);
        }
    }

    interface TapEvent {
        boolean send(int action) throws Exception;
    }

    static boolean dispatchTap(TapEvent event, BooleanSupplier mayTap, BooleanSupplier fallback) {
        if (!mayTap.getAsBoolean()) return false;
        boolean cancel = true;
        try {
            if (!event.send(ACTION_DOWN)) {
                cancel = false;
                return mayTap.getAsBoolean() && fallback.getAsBoolean();
            }
            Thread.sleep(18);
            if (!mayTap.getAsBoolean()) return false;
            boolean up = event.send(ACTION_UP);
            cancel = !up;
            return up;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        } finally {
            if (cancel) {
                try { event.send(ACTION_CANCEL); } catch (Exception ignored) {}
            }
        }
    }

    private static boolean injectTap(int displayId, float x, float y, BooleanSupplier mayTap, long deadline) {
        BooleanSupplier allowed = () -> !Thread.currentThread().isInterrupted()
                && remainingMillis(deadline) > 0 && mayTap.getAsBoolean();
        BooleanSupplier fallback = () -> execOut(() -> !allowed.getAsBoolean(), deadline,
                "input", "-d", String.valueOf(displayId), "tap",
                String.valueOf(Math.round(x)), String.valueOf(Math.round(y))).ok();
        if (!allowed.getAsBoolean()) return false;
        try {
            Class<?> meCls = Class.forName("android.view.MotionEvent");
            Class<?> ppCls = Class.forName("android.view.MotionEvent$PointerProperties");
            Class<?> pcCls = Class.forName("android.view.MotionEvent$PointerCoords");

            Object pp = ppCls.getDeclaredConstructor().newInstance();
            ppCls.getField("id").setInt(pp, 0);
            ppCls.getField("toolType").setInt(pp, 1);
            Object ppArr = Array.newInstance(ppCls, 1);
            Array.set(ppArr, 0, pp);

            Object pc = pcCls.getDeclaredConstructor().newInstance();
            pcCls.getField("x").setFloat(pc, x);
            pcCls.getField("y").setFloat(pc, y);
            pcCls.getField("pressure").setFloat(pc, 1.0f);
            pcCls.getField("size").setFloat(pc, 1.0f);
            Object pcArr = Array.newInstance(pcCls, 1);
            Array.set(pcArr, 0, pc);

            Method obtain = meCls.getMethod("obtain",
                    long.class, long.class, int.class, int.class,
                    ppArr.getClass(), pcArr.getClass(),
                    int.class, int.class, float.class, float.class,
                    int.class, int.class, int.class, int.class);
            Method setDisplayId = meCls.getMethod("setDisplayId", int.class);
            Method recycle = meCls.getMethod("recycle");

            Class<?> imgCls = Class.forName("android.hardware.input.InputManagerGlobal");
            Object img = imgCls.getMethod("getInstance").invoke(null);
            Method inject = imgCls.getMethod("injectInputEvent", Class.forName("android.view.InputEvent"), int.class);

            long downTime = uptimeMillis();
            return dispatchTap(action -> {
                Object event = obtain.invoke(null, downTime, uptimeMillis(), action, 1, ppArr, pcArr,
                        0, 0, 1.0f, 1.0f, 0, 0, SOURCE_TOUCHSCREEN, 0);
                try {
                    setDisplayId.invoke(event, displayId);
                    return (Boolean) inject.invoke(img, event, action == ACTION_CANCEL ? 0 : INJECT_MODE_WAIT_FOR_FINISH);
                } finally {
                    try { recycle.invoke(event); } catch (Exception ignored) {}
                }
            }, allowed, fallback);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return allowed.getAsBoolean() && fallback.getAsBoolean();
        }
    }

    static final class CommandResult {
        final int code;
        final String output;
        CommandResult(int code, String output) { this.code = code; this.output = output; }
        boolean ok() { return code == 0 && !output.contains("Error:") && !output.contains("Exception"); }
    }

    private static long nowMillis() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    private static long remainingMillis(long deadline) {
        return Math.max(0, deadline - nowMillis());
    }

    private static boolean awaitBounded(FutureTask<Boolean> task, long budget, String name) throws InterruptedException {
        Thread worker = new Thread(task, name);
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(budget, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
            log(name + ": " + e);
            return false;
        } finally {
            task.cancel(true);
        }
    }

    private static CommandResult execOut(BooleanSupplier stopped, String... cmd) {
        return execOut(stopped, nowMillis() + 5000, cmd);
    }

    private static CommandResult execOut(BooleanSupplier stopped, long deadline, String... cmd) {
        Process process = null;
        try {
            if (stopped.getAsBoolean()) return new CommandResult(-1, "cancelled");
            if (remainingMillis(deadline) == 0) return new CommandResult(-1, "timeout");
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            process = p;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            AtomicBoolean incomplete = new AtomicBoolean();
            Thread reader = new Thread(() -> {
                try (InputStream in = p.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        int count = Math.min(n, 262144 - output.size());
                        output.write(buffer, 0, count);
                        if (count < n) incomplete.set(true);
                    }
                } catch (IOException e) {
                    incomplete.set(true);
                }
            }, "b2c-command-output");
            reader.setDaemon(true);
            reader.start();
            while (!stopped.getAsBoolean() && remainingMillis(deadline) > 0) {
                if (p.waitFor(Math.min(100, remainingMillis(deadline)), TimeUnit.MILLISECONDS)) {
                    long joinMs = Math.min(200, remainingMillis(deadline));
                    if (joinMs > 0) reader.join(joinMs);
                    if (reader.isAlive() || incomplete.get()) return new CommandResult(-1, "incomplete output");
                    return new CommandResult(p.exitValue(), output.toString("UTF-8"));
                }
            }
            p.destroyForcibly();
            return new CommandResult(-1, stopped.getAsBoolean() ? "cancelled" : "timeout");
        } catch (Exception e) {
            if (process != null) process.destroyForcibly();
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return new CommandResult(-1, e.toString());
        }
    }

    enum VoiceService { ACTIVE, INACTIVE, UNKNOWN }

    private static final int MAX_RUNNING_SERVICES = 2000;

    private static VoiceService voiceService(BooleanSupplier stopped) {
        return voiceService(stopped, nowMillis() + 1500, true);
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline) {
        return voiceService(stopped, deadline, true);
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline, boolean verifyInactive) {
        if (stopped.getAsBoolean() || remainingMillis(deadline) == 0) return VoiceService.UNKNOWN;
        try {
            Object am = getIActivityManager();
            if (sAmGetServices != null) {
                Object list = sAmGetServices.invoke(am, MAX_RUNNING_SERVICES, 0);
                if (list instanceof List) {
                    List<?> items = (List<?>) list;
                    for (Object item : items) {
                        if (item == null) continue;
                        if (sRunningServiceField == null) sRunningServiceField = item.getClass().getField("service");
                        Object cn = sRunningServiceField.get(item);
                        if (cn != null && cn.toString().contains(VOICE_SERVICE)) return VoiceService.ACTIVE;
                    }
                    if (!verifyInactive && !items.isEmpty() && items.size() < MAX_RUNNING_SERVICES) {
                        return VoiceService.INACTIVE;
                    }
                }
            }
        } catch (Throwable ignored) {}
        CommandResult result = execOut(stopped, deadline, "dumpsys", "-t", "1", "activity", "services", CHATGPT_PKG);
        if (!result.ok() || result.output.contains("DUMP TIMEOUT") || result.output.contains("Permission Denial")
                || !result.output.contains("ACTIVITY MANAGER SERVICES")) return VoiceService.UNKNOWN;
        return result.output.contains(VOICE_SERVICE) ? VoiceService.ACTIVE : VoiceService.INACTIVE;
    }

    private static boolean isMainScreenUnlocked(BooleanSupplier stopped) {
        return isMainScreenUnlocked(stopped, nowMillis() + 2500);
    }

    private static boolean isMainScreenUnlocked(BooleanSupplier stopped, long deadline) {
        if (stopped.getAsBoolean() || remainingMillis(deadline) == 0) return false;
        boolean on;
        try {
            Object global = getDisplayManagerGlobal();
            Object info = sDmgGetDisplayInfo.invoke(global, 0);
            if (sDisplayInfoState == null) sDisplayInfoState = info.getClass().getField("state");
            // android.view.Display.STATE_ON
            on = sDisplayInfoState.getInt(info) == 2;
        } catch (Exception ignored) {
            CommandResult display = execOut(stopped, deadline, "dumpsys", "-t", "1", "display");
            on = display.ok() && mainDisplayOn(display.output);
        }
        if (!on || stopped.getAsBoolean() || remainingMillis(deadline) == 0) return false;
        try {
            Object wm = getIWindowManager();
            if (sWmIsKeyguardLocked != null) return !(Boolean) sWmIsKeyguardLocked.invoke(wm);
            return !(Boolean) wm.getClass().getMethod("isKeyguardLocked").invoke(wm);
        } catch (Exception ignored) {}
        CommandResult trust = execOut(stopped, deadline, "dumpsys", "-t", "1", "trust");
        if (!trust.ok() || !trust.output.matches("(?s).*\\(current\\)[^\\n]*deviceLocked=(0|false)([,\\s]|$).*")) {
            return false;
        }
        CommandResult policy = execOut(stopped, deadline, "dumpsys", "-t", "1", "window", "policy");
        return policy.ok() && keyguardHidden(policy.output);
    }

    static boolean mainDisplayOn(String dump) {
        boolean main = false;
        for (String line : dump.split("\n")) {
            String value = line.trim();
            if (value.matches("Display \\d+:") || value.matches("mDisplayId=\\d+")) {
                main = value.equals("Display 0:") || value.equals("mDisplayId=0");
            } else if (main && (value.startsWith("mBaseDisplayInfo=") || value.startsWith("mDisplayInfo="))) {
                return value.matches(".*\\bstate[= ]+ON(?:[, }].*|$)");
            }
        }
        return false;
    }

    static boolean keyguardHidden(String policy) {
        boolean hidden = false;
        int delegateIndent = -1;
        for (String line : policy.split("\n")) {
            String value = line.trim();
            if (value.isEmpty()) continue;
            int indent = line.indexOf(value);
            if (value.equals("KeyguardServiceDelegate") || value.equals("KeyguardServiceDelegate:")) {
                delegateIndent = indent;
                continue;
            }
            if (indent <= delegateIndent) delegateIndent = -1;
            if (value.matches("(mKeyguardShowing|mShowingLockscreen|mKeyguardOccluded|inputRestricted|mDreamingLockscreen)=true")
                    || (delegateIndent >= 0 && (value.equals("showing=true") || value.equals("screenState=SCREEN_STATE_OFF")))) {
                return false;
            }
            if (delegateIndent >= 0 && value.equals("showing=false")) hidden = true;
        }
        return hidden;
    }

    private static boolean mainChatGptFocused(BooleanSupplier stopped) {
        CommandResult result = execOut(stopped, "dumpsys", "-t", "1", "window", "displays");
        return result.ok() && mainChatGptFocused(result.output);
    }

    static boolean mainChatGptFocused(String output) {
        boolean main = false;
        for (String line : output.split("\n")) {
            if (line.contains("Display: mDisplayId=")) {
                main = line.matches(".*mDisplayId=0(\\s.*)?");
            } else if (main && line.contains("mCurrentFocus=") && line.contains(CHATGPT_PKG + "/")) {
                return true;
            }
        }
        return false;
    }

    interface VoiceUi {
        UiSnapshot snapshot();
        boolean tap(int x, int y);
        default boolean tapNode(Object node, Box box) { return box != null && tap(box.cx(), box.cy()); }
        boolean stopped();
        long now();
        void pause(long milliseconds) throws InterruptedException;
        default long eventSeq() { return 0; }
        default void waitChange(long sinceSeq, long milliseconds) throws InterruptedException { pause(milliseconds); }
        default VoiceUi forRecovery(long deadline) { return this; }
        default boolean endVoice() { return VDisplayHelper.tap(this, snapshot().endBtn); }
    }

    private static final class AndroidVoiceUi implements VoiceUi {
        final UiaSession uia;
        final int display;
        final Object power;
        final BooleanSupplier stop;
        final long deadline;

        AndroidVoiceUi(UiaSession uia, int display, Object power, BooleanSupplier stop) {
            this(uia, display, power, stop, Long.MAX_VALUE);
        }

        AndroidVoiceUi(UiaSession uia, int display, Object power, BooleanSupplier stop, long deadline) {
            this.uia = uia;
            this.display = display;
            this.power = power;
            this.stop = stop;
            this.deadline = deadline;
        }

        public UiSnapshot snapshot() { return stopped() ? new UiSnapshot() : uia.snapshot(display); }
        public boolean stopped() { return Thread.currentThread().isInterrupted() || stop.getAsBoolean() || now() >= deadline; }
        public long now() { return nowMillis(); }
        public long eventSeq() { return uia.uiEventSeq; }

        public void pause(long ms) throws InterruptedException {
            while (ms > 0 && !stopped()) {
                long step = Math.min(Math.min(200, ms), remainingMillis(deadline));
                if (step == 0) return;
                Thread.sleep(step);
                ms -= step;
            }
        }

        public void waitChange(long sinceSeq, long ms) throws InterruptedException {
            long bounded = Math.min(ms, remainingMillis(deadline));
            if (bounded <= 0 || stopped()) return;
            uia.awaitUiEvent(sinceSeq, bounded, this::stopped);
        }

        public boolean tap(int x, int y) {
            synchronized (uia) {
                if (stopped()) return false;
                long tapDeadline = Math.min(deadline, now() + 2500);
                return injectTap(display, x, y, () -> !stopped() && (display > 0
                        || (isMainScreenUnlocked(stop, tapDeadline) && uia.chatGptFocusedOnMain())), tapDeadline);
            }
        }

        public boolean tapNode(Object node, Box box) {
            synchronized (uia) {
                if (stopped()) return false;
                if (node != null && uia.mIsClickable != null
                        && (display > 0 || (isMainScreenUnlocked(stop, Math.min(deadline, now() + 2500))
                        && uia.chatGptFocusedOnMain()))) {
                    try {
                        if (Boolean.TRUE.equals(uia.mIsClickable.invoke(node))
                                && Boolean.TRUE.equals(uia.mPerformAction.invoke(node, ACTION_CLICK))) {
                            return true;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            return box != null && tap(box.cx(), box.cy());
        }

        public VoiceUi forRecovery(long recoveryDeadline) {
            return new AndroidVoiceUi(uia, display, power, NEVER_STOP, recoveryDeadline);
        }

        public boolean endVoice() {
            if (display == 0 && (!isMainScreenUnlocked(this::stopped, deadline) || !uia.chatGptFocusedOnMain())) return false;
            if (stopped() || !uia.tapLiveEnd(display, deadline)) return false;
            while (!stopped()) {
                if (voiceService(this::stopped, Math.min(deadline, now() + 500)) == VoiceService.INACTIVE) return true;
                try {
                    pause(150);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return false;
        }
    }

    private static boolean tap(VoiceUi ui, Box box) {
        return box != null && ui.tap(box.cx(), box.cy());
    }

    private static boolean tapSlider(VoiceUi ui, Box slider, int permille) {
        return ui.tap(Math.round(slider.left + slider.width() * (permille / 1000.0f)), slider.cy());
    }

    static boolean closeSlider(VoiceUi ui, UiSnapshot snap) {
        if (snap.closeBtn != null) return ui.tapNode(snap.closeNode, snap.closeBtn);
        Box bar = snap.sliderBar;
        return bar != null && ui.tap(bar.cx(), Math.max(120, Math.min(bar.top / 3, bar.top - 450)));
    }

    private static UiSnapshot awaitSlider(VoiceUi ui, long deadline) throws InterruptedException {
        UiSnapshot snap = ui.snapshot();
        while (!ui.stopped() && ui.now() < deadline && snap.sliderBar == null) {
            ui.pause(80);
            snap = ui.snapshot();
        }
        return snap;
    }

    private static final int SAFE_LOW_PERMILLE = 200;

    static int nextSliderPosition(String level, int current) {
        if ("pro".equals(level)) return current > 575 ? current - 50 : SAFE_LOW_PERMILLE;
        if ("lower".equals(level) && current < 765) return Math.min(765, current + 40);
        // Ambiguous or unavailable labels do not justify moving right toward Pro.
        return current;
    }

    enum EffortResult { XHIGH, NOT_CONFIRMED, UNSAFE }

    static EffortResult ensureVoiceEffortXhigh(VoiceUi ui, long timeoutMs) throws InterruptedException {
        AtomicBoolean mayBePro = new AtomicBoolean();
        boolean confirmed = false;
        boolean restored = true;
        try {
            confirmed = adjustVoiceEffort(ui, timeoutMs, mayBePro);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            if (!confirmed && mayBePro.get()) restored = recoverEffort(ui);
        }
        if (confirmed) return EffortResult.XHIGH;
        if (!restored) return EffortResult.UNSAFE;
        log("EFFORT_XHIGH_UNCONFIRMED");
        return EffortResult.NOT_CONFIRMED;
    }

    private static boolean adjustVoiceEffort(VoiceUi ui, long timeoutMs, AtomicBoolean mayBePro) throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        UiSnapshot snap = ui.snapshot();
        if ("pro".equals(snap.effortLevel) || "pro".equals(snap.sliderLabelLevel)) mayBePro.set(true);
        int position = 725;
        for (int attempt = 0; attempt < 5 && !ui.stopped() && ui.now() < deadline; attempt++) {
            while (!ui.stopped() && ui.now() < deadline && !snap.hasEffortControls()) {
                ui.pause(80);
                snap = ui.snapshot();
            }
            if (ui.stopped() || !snap.hasEffortControls()) break;
            String selected = snap.sliderBar == null ? snap.effortLevel : snap.sliderLabelLevel;
            if ("pro".equals(selected)) {
                mayBePro.set(true);
                position = nextSliderPosition(selected, position);
                if (position == SAFE_LOW_PERMILLE) break;
            }
            if (snap.sliderBar == null) {
                if ("xhigh".equals(selected)) {
                    log("EFFORT_CONFIRMED_XHIGH");
                    return true;
                }
                if (!ui.tapNode(snap.effortNode, snap.effortBtn)) break;
                snap = awaitSlider(ui, Math.min(deadline, ui.now() + 1800));
                if (snap.sliderBar == null) continue;
                if ("pro".equals(snap.sliderLabelLevel) && !"pro".equals(selected)) {
                    mayBePro.set(true);
                    position = nextSliderPosition("pro", position);
                    if (position == SAFE_LOW_PERMILLE) break;
                }
            }

            if (!"xhigh".equals(snap.sliderLabelLevel)) {
                // A changed layout can select Pro even if the injection reports failure.
                mayBePro.set(true);
                if (!tapSlider(ui, snap.sliderBar, position)) break;
                ui.pause(160);
                snap = ui.snapshot();
            }
            if (snap.sliderBar != null && "pro".equals(snap.sliderLabelLevel)) continue;
            if (snap.sliderBar != null && "lower".equals(snap.sliderLabelLevel)) {
                position = nextSliderPosition("lower", position);
                continue;
            }

            // Multiple labels can be visible on the slider. Verify the actual selection on the dashboard.
            if (snap.sliderBar != null && closeSlider(ui, snap)) {
                long verify = Math.min(deadline, ui.now() + 1000);
                while (!ui.stopped() && ui.now() < verify) {
                    ui.pause(80);
                    snap = ui.snapshot();
                    if (snap.sliderBar == null && snap.effortBtn != null) break;
                }
            }
            if (!ui.stopped() && snap.sliderBar == null && "xhigh".equals(snap.effortLevel)) {
                log("EFFORT_CONFIRMED_XHIGH");
                return true;
            }
            if (snap.sliderBar == null && "lower".equals(snap.effortLevel)) {
                position = nextSliderPosition("lower", position);
            }
        }
        return false;
    }

    private static boolean recoverEffort(VoiceUi ui) throws InterruptedException {
        boolean interrupted = Thread.interrupted();
        long deadline = ui.now() + EFFORT_RECOVERY_MS;
        VoiceUi recovery = ui.forRecovery(deadline);
        FutureTask<Boolean> task = new FutureTask<>(() -> {
            if (restoreSafeEffort(recovery, recovery.snapshot(), deadline - 350)) return true;
            log(recovery.endVoice() ? "EFFORT_PRO_HANGUP" : "EFFORT_PRO_UNCONFIRMED");
            // A hung up call must never become ACTIVE.
            return false;
        });
        try {
            return awaitBounded(task, EFFORT_RECOVERY_MS, "b2c-effort-recovery");
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static boolean restoreSafeEffort(VoiceUi ui, UiSnapshot snap, long deadline) throws InterruptedException {
        for (int attempt = 0; attempt < 2 && !ui.stopped() && ui.now() < deadline; attempt++) {
            if (snap.sliderBar == null && "lower".equals(snap.effortLevel)) return true;
            if (snap.sliderBar == null && tap(ui, snap.effortBtn)) {
                snap = awaitSlider(ui, Math.min(deadline, ui.now() + 400));
            }
            if (snap.sliderBar != null && tapSlider(ui, snap.sliderBar, SAFE_LOW_PERMILLE)) {
                ui.pause(220);
                snap = ui.snapshot();
                if (snap.sliderBar != null) {
                    closeSlider(ui, snap);
                    ui.pause(220);
                    snap = ui.snapshot();
                }
                if (snap.sliderBar == null && "lower".equals(snap.effortLevel)) {
                    log("EFFORT_RESTORED_SAFE_LOWER");
                    return true;
                }
            } else {
                ui.pause(110);
                snap = ui.snapshot();
            }
        }
        return false;
    }

    private static boolean startActivityDirect(int display, String componentPkg, String componentCls, String viewUrl) {
        try {
            Object atm = getIActivityTaskManager();
            if (sAtmStartActivityAsUser == null) return false;
            Class<?> intentCls = Class.forName("android.content.Intent");
            Object intent;
            if (viewUrl != null) {
                Class<?> uriCls = Class.forName("android.net.Uri");
                Object uri = uriCls.getMethod("parse", String.class).invoke(null, viewUrl);
                intent = intentCls.getConstructor(String.class, uriCls).newInstance("android.intent.action.VIEW", uri);
                if (componentPkg != null) intentCls.getMethod("setPackage", String.class).invoke(intent, componentPkg);
            } else {
                Class<?> cnCls = Class.forName("android.content.ComponentName");
                intent = intentCls.getConstructor().newInstance();
                Object comp = cnCls.getConstructor(String.class, String.class).newInstance(componentPkg, componentCls);
                intentCls.getMethod("setComponent", cnCls).invoke(intent, comp);
            }
            // FLAG_ACTIVITY_NEW_TASK (0x10000000) | FLAG_ACTIVITY_NO_ANIMATION (0x00010000)
            intentCls.getMethod("addFlags", int.class).invoke(intent, display > 0 ? 0x10010000 : 0x10000000);
            Object bundle = null;
            if (display > 0) {
                Class<?> aoCls = Class.forName("android.app.ActivityOptions");
                Object ao = aoCls.getMethod("makeBasic").invoke(null);
                aoCls.getMethod("setLaunchDisplayId", int.class).invoke(ao, display);
                bundle = aoCls.getMethod("toBundle").invoke(ao);
            }
            int rc = (Integer) sAtmStartActivityAsUser.invoke(atm, null, "com.android.shell", null,
                    intent, null, null, null, 0, 0, null, bundle, 0);
            return rc >= 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean startChatGpt(int display, String url, BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) return false;
        if (NEW_CHAT_URL.equals(url)) {
            if (startActivityDirect(display, CHATGPT_PKG, CHATGPT_PKG + ".MainActivity", null)) return true;
            List<String> direct = new ArrayList<>(java.util.Arrays.asList("cmd", "activity", "start-activity"));
            if (display > 0) {
                direct.add("--display");
                direct.add(Integer.toString(display));
            }
            java.util.Collections.addAll(direct, "-n", CHATGPT_MAIN_COMPONENT);
            CommandResult directResult = execOut(stopped, direct.toArray(new String[0]));
            if (directResult.ok()) return true;
        } else {
            if (startActivityDirect(display, CHATGPT_PKG, null, url)) return true;
        }
        List<String> args = new ArrayList<>(java.util.Arrays.asList("cmd", "activity", "start-activity"));
        if (display > 0) {
            args.add("--display");
            args.add(Integer.toString(display));
        }
        java.util.Collections.addAll(args, "-a", "android.intent.action.VIEW", "-d", url, CHATGPT_PKG);
        CommandResult result = execOut(stopped, args.toArray(new String[0]));
        if (!result.ok()) log("START_FAILED rc=" + result.code + " " + result.output.trim());
        return result.ok();
    }

    private static final long FRESH_HOME_STABLE_MS = 180;

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice) throws InterruptedException {
        return enterFreshChatVoice(ui, timeoutMs, startingVoice, null, null);
    }

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice,
                                       BooleanSupplier beforeTapStart, long[] stepTimesOut) throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        boolean clickedStart = false;
        long retryAt = 0;
        long homeSince = -1;
        int homeFrames = 0;
        while (!ui.stopped() && ui.now() < deadline) {
            long seqBefore = ui.eventSeq();
            UiSnapshot snap = ui.snapshot();
            long now = ui.now();
            if (snap.newChatBtn != null || snap.inExistingChat) {
                clickedStart = false;
                homeSince = -1;
                homeFrames = 0;
                if (!snap.inVoice() && now >= retryAt && ui.tapNode(snap.newChatNode, snap.newChatBtn)) {
                    retryAt = ui.now() + 500;
                    ui.waitChange(ui.eventSeq(), 80);
                    continue;
                }
            } else if (snap.inVoice()) {
                homeSince = -1;
                homeFrames = 0;
                if (clickedStart && snap.hasEffortControls()) {
                    if (stepTimesOut != null && stepTimesOut.length >= 3 && stepTimesOut[2] == 0) {
                        stepTimesOut[2] = now;
                    }
                    return true;
                }
            } else {
                if (snap.startBtn == null) {
                    homeSince = -1;
                    homeFrames = 0;
                } else {
                    if (homeSince < 0) {
                        homeSince = now;
                        if (stepTimesOut != null && stepTimesOut.length >= 1 && stepTimesOut[0] == 0) {
                            stepTimesOut[0] = now;
                        }
                    }
                    homeFrames++;
                    long stableElapsed = now - homeSince;
                    if (now >= retryAt && homeFrames >= 2 && stableElapsed >= FRESH_HOME_STABLE_MS) {
                        if (beforeTapStart != null && !beforeTapStart.getAsBoolean()) {
                            log("FRESH_BREENO_STOP_FAILED");
                            return false;
                        }
                        if (ui.stopped()) return false;
                        UiSnapshot latest = ui.snapshot();
                        if (ui.stopped() || ui.now() >= deadline) return false;
                        if (latest.newChatBtn != null || latest.inExistingChat || latest.inVoice() || latest.startBtn == null) {
                            homeSince = -1;
                            homeFrames = 0;
                            continue;
                        }
                        startingVoice.run();
                        if (stepTimesOut != null && stepTimesOut.length >= 2 && stepTimesOut[1] == 0) {
                            stepTimesOut[1] = ui.now();
                        }
                        if (ui.tapNode(latest.startNode, latest.startBtn)) {
                            clickedStart = true;
                            homeSince = -1;
                            homeFrames = 0;
                            retryAt = ui.now() + 1400;
                            ui.waitChange(ui.eventSeq(), 40);
                            continue;
                        }
                    } else if (homeSince >= 0 && stableElapsed < FRESH_HOME_STABLE_MS) {
                        long rem = FRESH_HOME_STABLE_MS - stableElapsed;
                        ui.waitChange(seqBefore, Math.min(40, Math.max(10, rem)));
                        continue;
                    }
                }
            }
            ui.waitChange(seqBefore, 40);
        }
        if (!ui.stopped()) log("FRESH_VOICE_UNCONFIRMED: no verified new chat voice UI");
        return false;
    }

    private static int runMainDisplayFlow(boolean appMode) {
        return runMainDisplayFlow(appMode, () -> sStopRequested, true);
    }

    private static int runMainDisplayFlow(boolean appMode, BooleanSupplier externalStop, boolean installHook) {
        BooleanSupplier stopped = () -> sStopRequested || externalStop.getAsBoolean();
        AtomicBoolean cleaned = new AtomicBoolean();
        CountDownLatch finished = new CountDownLatch(1);
        UiaSession[] session = new UiaSession[1];
        Runnable cleanup = () -> {
            synchronized (session) {
                if (cleaned.compareAndSet(false, true) && session[0] != null) session[0].close();
            }
        };
        if (installHook) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                sStopRequested = true;
                try { finished.await(1400, TimeUnit.MILLISECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }, "b2c-main-cleanup"));
        }
        FutureTask<UiaSession> uiaTask = null;
        try {
            if (!isMainScreenUnlocked(stopped)) {
                log("MAIN_LOCKED_FALLBACK_VOICE");
                return startChatGpt(0, VOICE_URL, stopped) ? 0 : 1;
            }
            uiaTask = new FutureTask<>(() -> {
                UiaSession connected = UiaSession.connect(stopped);
                synchronized (session) {
                    if (cleaned.get() || stopped.getAsBoolean()) {
                        connected.close();
                        throw new InterruptedException("UiAutomation cancelled");
                    }
                    session[0] = connected;
                }
                return connected;
            });
            Thread uiaThread = new Thread(uiaTask, "b2c-main-uia-connect");
            uiaThread.setDaemon(true);
            uiaThread.start();
            if (!startChatGpt(0, appMode ? NEW_CHAT_URL : VOICE_URL, stopped)) return 1;
            UiaSession automation = uiaTask.get();
            VoiceUi ui = new AndroidVoiceUi(automation, 0, null, stopped);
            if (appMode && !enterFreshChatVoice(ui, 8000, () -> {})) return 1;
            return ensureVoiceEffortXhigh(ui, appMode ? 8000 : 10000) == EffortResult.XHIGH ? 0 : 1;
        } catch (Exception e) {
            log("MAIN_FLOW_ERROR: " + e);
            return 1;
        } finally {
            if (uiaTask != null) uiaTask.cancel(true);
            try { cleanup.run(); } finally { finished.countDown(); }
        }
    }

    static boolean confirmHangup(Supplier<VoiceService> service, BooleanSupplier tapEnd,
                                 BooleanSupplier expired, long deadline) throws InterruptedException {
        int attempts = 0;
        long nextTap = 0;
        while (!expired.getAsBoolean()) {
            if (service.get() == VoiceService.INACTIVE) return !expired.getAsBoolean();
            if (expired.getAsBoolean()) break;
            if (attempts < 2 && nowMillis() >= nextTap) {
                boolean clicked = tapEnd.getAsBoolean();
                attempts++;
                nextTap = nowMillis() + (clicked ? 700 : 200);
            }
            long pause = Math.min(150, remainingMillis(deadline));
            if (pause > 0) Thread.sleep(pause);
        }
        return false;
    }

    static String exitReason(String reason, boolean stopped, boolean signal) {
        if (!"HANDOFF_TO_MAIN_DISPLAY".equals(reason) && stopped && !signal) return "STOP_REQUESTED";
        return reason;
    }

    static String hangupReason(String reason, boolean confirmed) {
        return confirmed ? reason : "HANGUP_UNCONFIRMED";
    }

    private static final class VscreenSession {
        final File stateFile, stopMarker;
        final int pid;
        final long started;
        final long generation;
        final BooleanSupplier stateWriteAllowed;
        final AtomicBoolean cancelRequested = new AtomicBoolean();
        final AtomicBoolean cleanupStarted = new AtomicBoolean();
        final CountDownLatch finished = new CountDownLatch(1);
        final CountDownLatch opened = new CountDownLatch(1);
        Object dm, callback, power, wakeLock, reader, imageThread;
        long boostGen;
        UiaSession uia;
        int display = -1;
        volatile String state = "STARTING";
        volatile boolean mayOwnVoice;
        volatile String reason = "ERROR";

        VscreenSession(String statePath, String stopPath) throws Exception {
            this(statePath, stopPath, 0, () -> true);
        }

        VscreenSession(String statePath, String stopPath, long generation, BooleanSupplier stateWriteAllowed) throws Exception {
            stateFile = new File(statePath).getAbsoluteFile();
            stopMarker = new File(stopPath);
            this.generation = generation;
            this.stateWriteAllowed = stateWriteAllowed == null ? () -> true : stateWriteAllowed;
            pid = (Integer) Class.forName("android.os.Process").getMethod("myPid").invoke(null);
            started = (Long) Class.forName("android.os.SystemClock").getMethod("elapsedRealtime").invoke(null) / 1000;
        }

        synchronized void attachResources(Object pm, Object wl, long bg) {
            if (pm != null) this.power = pm;
            if (wl != null) this.wakeLock = wl;
            if (bg > 0) this.boostGen = bg;
        }

        void requestStop() {
            cancelRequested.set(true);
        }

        boolean isDone() {
            return finished.getCount() == 0;
        }

        boolean inGracePeriod() {
            try {
                long nowSec = (Long) Class.forName("android.os.SystemClock").getMethod("elapsedRealtime").invoke(null) / 1000;
                long age = nowSec - started;
                return "STARTING".equals(state) && age >= 0 && age < 8;
            } catch (Throwable ignored) {
                return false;
            }
        }

        boolean stopped() {
            if (sStopRequested || cancelRequested.get()) return true;
            try {
                return stopMarker.exists() && new String(Files.readAllBytes(stopMarker.toPath()), StandardCharsets.UTF_8)
                        .trim().equals(Integer.toString(pid));
            } catch (IOException ignored) {
                return false;
            }
        }

        void publish(String nextState) throws IOException {
            state = nextState;
            if (!stateWriteAllowed.getAsBoolean()) return;
            File temporary = new File(stateFile + ".tmp." + pid + "." + generation + "." + Thread.currentThread().getId());
            String contents = "STATE=" + nextState + "\nPID=" + pid + "\nDISPLAY=" + Math.max(display, 0)
                    + "\nSTARTED=" + started + "\nREASON=" + reason + "\n";
            Files.write(temporary.toPath(), contents.getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }

        synchronized void open(int w, int h, int dpi) throws Exception {
            try {
                if (stopped()) return;
                reason = "INITIALIZING";
                if (power == null) power = getIPowerManager();
                if (wakeLock == null) wakeLock = acquirePartialWakeLock(power);
                if (boostGen <= 0) boostGen = PerfController.engage(power, PERF_BOOST_MAX_MS);
                publish("STARTING");
                dm = getIDisplayManager();
                callback = createCallback();
                reader = createImageReader(w, h);
                Class<?> ht = Class.forName("android.os.HandlerThread");
                imageThread = ht.getConstructor(String.class).newInstance("b2c-image-drain");
                ht.getMethod("start").invoke(imageThread);
                Class<?> handler = Class.forName("android.os.Handler");
                Object drainHandler = handler.getConstructor(Class.forName("android.os.Looper"))
                        .newInstance(ht.getMethod("getLooper").invoke(imageThread));
                drainImages(reader, drainHandler);
                display = createVirtualDisplay(dm, callback, getSurface(reader), w, h, dpi);
                if (display <= 0) throw new IllegalStateException("CREATE_FAILED display=" + display);
                publish("STARTING");
                wakeVirtualDisplay(power, display);
            } finally {
                opened.countDown();
            }
        }

        UiaSession openUia() throws Exception {
            if (stopped() || cleanupStarted.get()) throw new InterruptedException("virtual display cancelled");
            UiaSession connected = UiaSession.connect(this::stopped);
            synchronized (this) {
                if (stopped() || cleanupStarted.get()) {
                    connected.close();
                    throw new InterruptedException("virtual display cancelled");
                }
                uia = connected;
                return connected;
            }
        }

        synchronized boolean activate(EffortResult effort) throws IOException {
            if (stopped() || cleanupStarted.get()) return false;
            reason = effort == EffortResult.XHIGH ? "CONNECTED" : "EFFORT_XHIGH_UNCONFIRMED";
            publish("ACTIVE");
            if (uia != null) {
                uia.close();
                uia = null;
            }
            if (boostGen > 0) {
                PerfController.release(boostGen);
                boostGen = 0;
            }
            releasePartialWakeLock(power, wakeLock);
            wakeLock = null;
            return true;
        }

        private boolean hangup() throws InterruptedException {
            long deadline = nowMillis() + HANGUP_BUDGET_MS;
            BooleanSupplier expired = () -> Thread.currentThread().isInterrupted() || remainingMillis(deadline) == 0;
            UiaSession[] automation = {uia};
            uia = null;
            FutureTask<Boolean> task = new FutureTask<>(() -> confirmHangup(
                    () -> voiceService(expired, Math.min(deadline, nowMillis() + 850)),
                    () -> {
                        try {
                            if (expired.getAsBoolean()) return false;
                            if (automation[0] == null) automation[0] = UiaSession.connect(expired);
                            if (expired.getAsBoolean()) return false;
                            return automation[0].tapLiveEnd(display, deadline);
                        } catch (Exception e) {
                            log("HANGUP_TAP_FAILED: " + e);
                            return false;
                        }
                    }, expired, deadline)) {
                @Override public void run() {
                    try {
                        super.run();
                    } finally {
                        if (automation[0] != null) automation[0].close();
                    }
                }
            };
            return awaitBounded(task, remainingMillis(deadline), "b2c-hangup");
        }

        synchronized void cleanup(boolean shouldHangup) {
            if (!cleanupStarted.compareAndSet(false, true)) return;
            publishCleanup("STOPPING");
            try {
                if (boostGen > 0) {
                    PerfController.release(boostGen);
                    boostGen = 0;
                }
                if (shouldHangup && display > 0 && mayOwnVoice) reason = hangupReason(reason, hangup());
            } catch (Exception e) {
                reason = "HANGUP_UNCONFIRMED";
                log("HANGUP_ERROR: " + e);
            } finally {
                if (uia != null) {
                    uia.close();
                    uia = null;
                }
                releaseVirtualDisplay(dm, callback);
                closeImageReader(reader);
                if (imageThread != null) {
                    try { imageThread.getClass().getMethod("quitSafely").invoke(imageThread); }
                    catch (Exception e) { log("IMAGE_THREAD_CLOSE_FAILED: " + e); }
                }
                if (boostGen > 0) {
                    PerfController.release(boostGen);
                    boostGen = 0;
                }
                releasePartialWakeLock(power, wakeLock);
                wakeLock = null;
                publishCleanup("ENDED");
                log("RELEASED reason=" + reason);
            }
        }

        private void publishCleanup(String nextState) {
            try { publish(nextState); } catch (IOException e) { log("STATE_WRITE_FAILED: " + e); }
        }
    }

    private static void drainImages(Object reader, Object handler) throws Exception {
        Class<?> listener = Class.forName("android.media.ImageReader$OnImageAvailableListener");
        Method acquire = reader.getClass().getMethod("acquireLatestImage");
        Method close = Class.forName("android.media.Image").getMethod("close");
        Object proxy = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, (p, m, args) -> {
            switch (m.getName()) {
                case "equals": return p == args[0];
                case "hashCode": return System.identityHashCode(p);
                case "toString": return "VDisplay ImageReader listener";
                default: break;
            }
            if (m.getName().equals("onImageAvailable")) {
                try {
                    Object image = acquire.invoke(reader);
                    if (image != null) close.invoke(image);
                } catch (ReflectiveOperationException ignored) {
                    // ImageReader can be closed while a callback is queued.
                }
            }
            return null;
        });
        reader.getClass().getMethod("setOnImageAvailableListener", listener, Class.forName("android.os.Handler"))
                .invoke(reader, proxy, handler);
    }

    private static int runVscreenSession(String mode, int w, int h, int dpi, String state, String stop, boolean testOnly) {
        final VscreenSession session;
        try {
            session = new VscreenSession(state, stop);
        } catch (Exception e) {
            log("SESSION_INIT_ERROR: " + e);
            return 1;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            try {
                if (session.finished.await(1250, TimeUnit.MILLISECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason) && !session.cleanupStarted.get()) session.reason = "SIGNAL";
            session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason));
            PerfController.forceReleaseAll();
        }, "b2c-vscreen-cleanup"));
        return executeVscreenSession(session, mode, w, h, dpi, testOnly, true, nowMillis(), false, 0, null);
    }

    private static int executeVscreenSession(VscreenSession session, String mode, int reqW, int reqH, int reqDpi,
                                             boolean testOnly, boolean ensureAppOps, long triggerStartMs,
                                             boolean stopBreenoAsync, long breenoDelayMs,
                                             java.util.function.Consumer<String> timingSink) {
        long t0 = triggerStartMs > 0 ? triggerStartMs : nowMillis();
        FutureTask<UiaSession> uiaTask = null;
        CountDownLatch breenoLatch = null;
        AtomicBoolean breenoOk = new AtomicBoolean();
        try {
            int[] spec = resolveVirtualDisplaySpec(reqW, reqH, reqDpi);
            session.open(spec[0], spec[1], spec[2]);
            long tOpen = nowMillis() - t0;
            if (session.stopped()) return 0;
            int display = session.display;
            if (ensureAppOps) {
                Thread appOpsThread = new Thread(
                        () -> execOut(session::stopped, "cmd", "appops", "set", CHATGPT_PKG, "PLAY_AUDIO", "allow"),
                        "b2c-appops");
                appOpsThread.setDaemon(true);
                appOpsThread.start();
            }
            uiaTask = new FutureTask<>(session::openUia);
            Thread uiaThread = new Thread(uiaTask, "b2c-vscreen-uia-connect");
            uiaThread.setDaemon(true);
            uiaThread.start();
            boolean appMode = !"voice_xhigh".equals(mode);
            // /voice can start the service asynchronously, even during a stop request.
            session.mayOwnVoice = !appMode;
            if (!appMode && stopBreenoAsync) {
                // /voice 直接拉起语音，需尽早并行杀小布释放麦克风。
                breenoLatch = spawnAsyncStopBreeno(breenoDelayMs, session::stopped, breenoOk);
            }
            if (!startChatGpt(display, appMode ? NEW_CHAT_URL : VOICE_URL, session::stopped)) {
                session.reason = "START_FAILED";
                return 1;
            }
            long tStart = nowMillis() - t0;
            if (appMode && stopBreenoAsync) {
                // 主路径先零阻塞启动 ChatGPT，紧接着并行杀小布，彻底隐藏 500ms FloatSpeechActivity 超时！
                breenoLatch = spawnAsyncStopBreeno(breenoDelayMs, session::stopped, breenoOk);
            }
            UiaSession automation = uiaTask.get();
            long tUia = nowMillis() - t0;
            VoiceUi ui = new AndroidVoiceUi(automation, display, session.power, session::stopped);
            long[] freshSteps = new long[3];
            final CountDownLatch waitBreeno = breenoLatch;
            BooleanSupplier awaitBreenoBeforeMic = () -> {
                if (waitBreeno == null) return true;
                try {
                    return waitBreeno.await(1500, TimeUnit.MILLISECONDS) && breenoOk.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            };
            if (appMode && !enterFreshChatVoice(ui, 9000, () -> session.mayOwnVoice = true, awaitBreenoBeforeMic, freshSteps)) {
                session.reason = "FRESH_VOICE_UNCONFIRMED";
                return 1;
            }
            long tFresh = nowMillis() - t0;
            EffortResult effort = ensureVoiceEffortXhigh(ui, 9000);
            long tEffort = nowMillis() - t0;
            log("XHIGH_READY=" + (effort == EffortResult.XHIGH));
            if (effort == EffortResult.UNSAFE) {
                session.reason = "EFFORT_PRO_UNCONFIRMED";
                return 1;
            }
            if (session.stopped()) return 0;
            long connectDeadline = ui.now() + 5000;
            int connectPoll = 0;
            while (!session.stopped() && ui.now() < connectDeadline) {
                boolean verify = (connectPoll % 12 == 0) || (connectDeadline - ui.now() < 600);
                connectPoll++;
                if (voiceService(session::stopped, Math.min(connectDeadline, ui.now() + 1500), verify) == VoiceService.ACTIVE) {
                    boolean inVoiceNow = (connectPoll == 1 && effort == EffortResult.XHIGH) || ui.snapshot().inVoice();
                    if (inVoiceNow) {
                        if (testOnly) {
                            long tActive = nowMillis() - t0;
                            String timingMsg = formatTiming(spec, t0, tOpen, tStart, tUia, freshSteps, tFresh, tEffort, tActive);
                            log(timingMsg);
                            if (timingSink != null) timingSink.accept(timingMsg);
                            session.reason = "TEST_COMPLETE";
                            return effort == EffortResult.XHIGH ? 0 : 1;
                        }
                        if (!session.activate(effort)) return 0;
                        long tActive = nowMillis() - t0;
                        String timingMsg = formatTiming(spec, t0, tOpen, tStart, tUia, freshSteps, tFresh, tEffort, tActive);
                        log(timingMsg);
                        if (timingSink != null) timingSink.accept(timingMsg);
                        return keepVscreenAlive(session);
                    }
                }
                ui.pause(25);
            }
            session.reason = "VOICE_NOT_STARTED";
            return 1;
        } catch (Exception e) {
            if (session.stopped()) return 0;
            session.reason = "ERROR";
            log("VSCREEN_ERROR: " + e);
            return 1;
        } finally {
            if (uiaTask != null) uiaTask.cancel(true);
            if (!session.cleanupStarted.get()) session.reason = exitReason(session.reason, session.stopped(), sStopRequested);
            try {
                session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason));
            } finally {
                session.finished.countDown();
            }
        }
    }

    private static CountDownLatch spawnAsyncStopBreeno(long delayMs, BooleanSupplier stopped, AtomicBoolean okOut) {
        CountDownLatch latch = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try {
                if (delayMs > 0) Thread.sleep(delayMs);
                boolean ok = forceStopPackageFast(SPEECH_ASSIST_PKG, stopped);
                okOut.set(ok);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                okOut.set(false);
            } finally {
                latch.countDown();
            }
        }, "b2c-stop-breeno");
        t.setDaemon(true);
        t.start();
        return latch;
    }

    private static String formatTiming(int[] spec, long t0, long tOpen, long tStart, long tUia,
                                       long[] freshSteps, long tFresh, long tEffort, long tActive) {
        StringBuilder sb = new StringBuilder();
        sb.append("TIMING spec=").append(spec[0]).append('x').append(spec[1]).append('@').append(spec[2])
                .append(" open=").append(tOpen).append("ms")
                .append(" start=").append(tStart).append("ms")
                .append(" uia=").append(tUia).append("ms");
        if (freshSteps != null && freshSteps[0] > 0) {
            sb.append(" home=").append(freshSteps[0] - t0).append("ms");
        }
        if (freshSteps != null && freshSteps[1] > 0) {
            sb.append(" tap=").append(freshSteps[1] - t0).append("ms");
        }
        sb.append(" fresh=").append(tFresh).append("ms")
                .append(" effort=").append(tEffort).append("ms")
                .append(" active=").append(tActive).append("ms");
        return sb.toString();
    }

    private static int keepVscreenAlive(VscreenSession session) throws InterruptedException {
        int inactive = 0;
        for (int ticks = 0; !session.stopped(); ticks++) {
            if (ticks == 10) {
                ticks = 0;
                if (isMainScreenUnlocked(session::stopped) && mainChatGptFocused(session::stopped) && !session.stopped()) {
                    session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                    return 0;
                }
                if (voiceService(session::stopped) == VoiceService.INACTIVE) {
                    if (++inactive >= 2) {
                        session.reason = "VOICE_ENDED";
                        return 0;
                    }
                } else {
                    inactive = 0;
                }
            }
            Thread.sleep(200);
        }
        return 0;
    }

    // ==================== 常驻休眠守护引擎（零 JVM 冷启 + 全 Binder 直连） ====================

    static final class RouteConfig {
        String voiceUnlocked = "chatgpt_voice";
        String voiceLocked = "chatgpt_session";
        String powerUnlocked = "chatgpt_voice";
        String powerLocked = "chatgpt_session";
        double handoffDelay = 0.25;
        String voiceXhighMode = "app_xhigh";

        static String normalizeTarget(String val, String fallback) {
            if (val == null || val.isEmpty()) return fallback;
            switch (val) {
                case "chatgpt_session":
                case "gemini_session":
                case "chatgpt_voice":
                case "chatgpt_vscreen":
                case "off":
                    return val;
                case "gemini":
                    return "gemini_session";
                default:
                    return fallback;
            }
        }

        static String lockedDefault(String val) {
            if (val == null || val.isEmpty() || "chatgpt_voice".equals(val)) return "chatgpt_session";
            return normalizeTarget(val, "chatgpt_session");
        }

        static boolean validDelay(String s) {
            return s != null && s.matches("0\\.0[5-9]|0\\.[1-9]|0\\.[1-9][0-9]|1\\.[0-9]|1\\.[0-9][0-9]|2\\.0|2\\.00");
        }

        static RouteConfig parse(String content) {
            String voiceTarget = "", powerTarget = "", launchMode = "", interceptPower = "1";
            String vu = "", vl = "", pu = "", pl = "", delay = "0.25", xhigh = "app_xhigh";
            if (content != null) {
                for (String rawLine : content.split("\n")) {
                    String line = rawLine.trim();
                    int eq = line.indexOf('=');
                    if (eq <= 0 || line.startsWith("#")) continue;
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if ((v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2)
                            || (v.startsWith("'") && v.endsWith("'") && v.length() >= 2)) {
                        v = v.substring(1, v.length() - 1);
                    }
                    switch (k) {
                        case "VOICE_TARGET": voiceTarget = v; break;
                        case "POWER_TARGET": powerTarget = v; break;
                        case "LAUNCH_MODE": launchMode = v; break;
                        case "INTERCEPT_POWER_LONG_PRESS": interceptPower = v; break;
                        case "VOICE_UNLOCKED_TARGET": vu = v; break;
                        case "VOICE_LOCKED_TARGET": vl = v; break;
                        case "POWER_UNLOCKED_TARGET": pu = v; break;
                        case "POWER_LOCKED_TARGET": pl = v; break;
                        case "HANDOFF_DELAY": delay = v; break;
                        case "VOICE_XHIGH_MODE": xhigh = v; break;
                        default: break;
                    }
                }
            }
            if (voiceTarget.isEmpty()) voiceTarget = launchMode;
            if (powerTarget.isEmpty()) powerTarget = "0".equals(interceptPower) ? "off" : launchMode;
            RouteConfig cfg = new RouteConfig();
            cfg.voiceUnlocked = normalizeTarget(vu.isEmpty() ? voiceTarget : vu, "chatgpt_voice");
            cfg.powerUnlocked = normalizeTarget(pu.isEmpty() ? powerTarget : pu, "chatgpt_voice");
            cfg.voiceLocked = normalizeTarget(vl.isEmpty() ? lockedDefault(voiceTarget) : vl, "chatgpt_session");
            cfg.powerLocked = normalizeTarget(pl.isEmpty() ? lockedDefault(powerTarget) : pl, "chatgpt_session");
            cfg.handoffDelay = validDelay(delay) ? Double.parseDouble(delay) : 0.25;
            cfg.voiceXhighMode = ("app_xhigh".equals(xhigh) || "voice_xhigh".equals(xhigh) || "off".equals(xhigh))
                    ? xhigh : "app_xhigh";
            return cfg;
        }
    }

    static final class LogMatch {
        final String reason;
        final String sourceKind;
        LogMatch(String reason, String sourceKind) {
            this.reason = reason;
            this.sourceKind = sourceKind;
        }
    }

    static final class LogMatcher {
        private final String wakeupUid;
        private final String logcatSince;
        long lastWakeMarker = 0;
        long powerPassthroughUntil = 0;

        LogMatcher(String wakeupUid, String logcatSince) {
            this.wakeupUid = wakeupUid == null ? "" : wakeupUid.trim();
            this.logcatSince = logcatSince;
        }

        private static boolean afterCursor(String ts, String since) {
            if (since == null || since.isEmpty()) return true;
            String sinceMonth = since.length() >= 2 ? since.substring(0, 2) : "";
            String dayMonth = ts.length() >= 2 ? ts.substring(0, 2) : "";
            if ("12".equals(sinceMonth) && "01".equals(dayMonth)) return true;
            if ("01".equals(sinceMonth) && "12".equals(dayMonth)) return false;
            return ts.compareTo(since) > 0;
        }

        LogMatch match(String line, long nowSec) {
            if (line == null) return null;
            if (!line.contains(WAKEUP_PKG) && !line.contains(SPEECH_ASSIST_PKG)
                    && !line.contains("PowerKey:onLongPress") && !line.contains("Detect long press KEYCODE_POWER")
                    && !line.contains("WakeupService")) {
                return null;
            }
            String[] parts = line.trim().split("\\s+", 7);
            if (parts.length < 7) return null;
            String day = parts[0], time = parts[1], sender = parts[2], record = parts[6];
            if (!day.matches("\\d\\d-\\d\\d") || !time.matches("\\d\\d:\\d\\d:\\d\\d\\.\\d\\d\\d")) return null;
            int colon = record.indexOf(':');
            if (colon <= 0) return null;
            String tag = record.substring(0, colon);
            if (!"ActivityTaskManager".equals(tag) && !"ActivityManager".equals(tag)
                    && !"PowerManagerService".equals(tag) && !"KEYLOG_SinglePowerKeyMonitor".equals(tag)) {
                return null;
            }
            if (!afterCursor(day + " " + time, logcatSince)) return null;
            String msg = record.substring(colon + 1);
            boolean isSystem = "1000".equals(sender) || "system".equals(sender);
            if (!isSystem) {
                if (!wakeupUid.isEmpty() && wakeupUid.equals(sender) && msg.contains(WAKEUP_PKG)) {
                    lastWakeMarker = nowSec;
                }
                return null;
            }
            String matched = null;
            if ("PowerManagerService".equals(tag) && !wakeupUid.isEmpty()
                    && msg.contains("Waking up") && msg.contains("uid=" + wakeupUid) && msg.contains("WakeupService")) {
                matched = "voice_pms_wakeup";
            } else if (msg.contains("Pkg=" + SPEECH_ASSIST_PKG) && msg.contains("LaunchedFromPackage=" + WAKEUP_PKG)) {
                matched = "voice_atm_theme";
            } else if (msg.contains("ACTIVATE_SPEECH_ASSIST") && msg.contains(SPEECH_ASSIST_PKG + "/.core.SpeechService")) {
                String padded = msg + " ";
                if (padded.contains("callingPackage: android ") || padded.contains("callingPackage: android,")) {
                    matched = "power_speech_service";
                }
                long diff = nowSec - lastWakeMarker;
                if ((!"power_speech_service".equals(matched) || nowSec >= powerPassthroughUntil)
                        && lastWakeMarker > 0 && diff >= 0 && diff <= 2) {
                    matched = "voice_speech_service";
                }
            } else if (msg.contains("PowerKey:onLongPress") || msg.contains("Detect long press KEYCODE_POWER")) {
                lastWakeMarker = 0;
                powerPassthroughUntil = nowSec + 2;
                matched = "power_long_press";
            } else if (!wakeupUid.isEmpty() && msg.contains(SPEECH_ASSIST_PKG) && msg.contains("from uid " + wakeupUid + " ")) {
                matched = "voice_atm_uid";
            } else if (msg.contains(WAKEUP_PKG)) {
                lastWakeMarker = nowSec;
            }
            if (matched == null) return null;
            lastWakeMarker = 0;
            return new LogMatch(matched, matched.startsWith("voice_") ? "voice" : "power");
        }
    }

    private static final class DaemonServer {
        final File confFile, logFile, pidFile, stateDir, vdisplayStateFile, vdisplayStopFile;
        final int myPid, myUid;
        final Object dispatchLock = new Object();
        final Object logLock = new Object();
        final AtomicLong sessionGenSeq = new AtomicLong(0);
        final AtomicReference<VscreenSession> activeVscreen = new AtomicReference<>();
        final AtomicReference<AtomicBoolean> activeMainFlowCancel = new AtomicReference<>();
        final AtomicReference<Thread> activeMainFlowThread = new AtomicReference<>();
        final ExecutorService logExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "b2c-log-writer");
            t.setDaemon(true);
            return t;
        });
        final ExecutorService dispatchExecutor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4),
                r -> {
                    Thread t = new Thread(r, "b2c-dispatch");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy());
        volatile String wakeupUid;
        volatile long confMtime = -1;
        volatile RouteConfig cachedConfig = new RouteConfig();
        volatile Process logcatProcess;
        volatile Object ctrlServerSocket;
        int logWriteCount = 0;
        long lastVoiceTriggerSec = -10;
        long lastPowerTriggerSec = -10;

        DaemonServer(String confPath, String logPath, String pidPath, String stateDirPath, String wakeupUid) throws Exception {
            this.confFile = new File(confPath);
            this.logFile = new File(logPath);
            this.pidFile = new File(pidPath);
            this.stateDir = new File(stateDirPath);
            this.vdisplayStateFile = new File(stateDir, "vdisplay.state");
            this.vdisplayStopFile = new File(stateDir, "vdisplay.stop");
            this.wakeupUid = wakeupUid == null ? "" : wakeupUid.trim();
            Class<?> procCls = Class.forName("android.os.Process");
            this.myPid = (Integer) procCls.getMethod("myPid").invoke(null);
            this.myUid = (Integer) procCls.getMethod("myUid").invoke(null);
        }

        private long monoSec() {
            try {
                return (Long) Class.forName("android.os.SystemClock").getMethod("elapsedRealtime").invoke(null) / 1000L;
            } catch (Throwable ignored) {
                return TimeUnit.NANOSECONDS.toSeconds(System.nanoTime());
            }
        }

        private void atomicWriteFile(File file, String content) {
            try {
                File parent = file.getParentFile();
                if (parent != null) parent.mkdirs();
                File tmp = new File(file.getAbsolutePath() + ".tmp." + myPid + "." + Thread.currentThread().getId());
                Files.write(tmp.toPath(), content.getBytes(StandardCharsets.UTF_8));
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (Throwable ignored) {}
        }

        void logMain(String msg) {
            final String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            final String entry = "[" + ts + "] " + msg + "\n";
            try {
                logExecutor.execute(() -> writeMainLogEntry(entry));
            } catch (Throwable ignored) {
                writeMainLogEntry(entry);
            }
        }

        void logMainSync(String msg) {
            final String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            writeMainLogEntry("[" + ts + "] " + msg + "\n");
        }

        private void writeMainLogEntry(String entry) {
            synchronized (logLock) {
                try {
                    try (FileOutputStream fos = new FileOutputStream(logFile, true)) {
                        fos.write(entry.getBytes(StandardCharsets.UTF_8));
                    }
                    if (++logWriteCount >= 30) {
                        logWriteCount = 0;
                        List<String> lines = Files.readAllLines(logFile.toPath(), StandardCharsets.UTF_8);
                        if (lines.size() > 300) {
                            List<String> tail = lines.subList(lines.size() - 150, lines.size());
                            StringBuilder sb = new StringBuilder();
                            for (String l : tail) sb.append(l).append('\n');
                            atomicWriteFile(logFile, sb.toString());
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }

        private RouteConfig getConfig() {
            long m = confFile.exists() ? confFile.lastModified() : -2;
            if (m != confMtime) {
                try {
                    String text = confFile.exists() ? new String(Files.readAllBytes(confFile.toPath()), StandardCharsets.UTF_8) : "";
                    cachedConfig = RouteConfig.parse(text);
                    confMtime = m;
                } catch (Throwable ignored) {}
            }
            return cachedConfig;
        }

        private String readWakeupUidIfNeeded() {
            if (!wakeupUid.isEmpty()) return wakeupUid;
            CommandResult r = execOut(() -> sStopRequested, nowMillis() + 1500, "cmd", "package", "list", "packages", "-U", WAKEUP_PKG);
            if (r.ok()) {
                for (String line : r.output.split("\n")) {
                    if (line.startsWith("package:" + WAKEUP_PKG + " ")) {
                        int idx = line.indexOf("uid:");
                        if (idx > 0) {
                            String uid = line.substring(idx + 4).trim().split("\\s+")[0];
                            if (uid.matches("[0-9]+")) { wakeupUid = uid; break; }
                        }
                    }
                }
            }
            return wakeupUid;
        }

        private boolean ensureAssistantRoleFast(String targetPkg) {
            try {
                Object role = getIRoleManager();
                if (sRoleGetHolders != null) {
                    Object list = sRoleGetHolders.invoke(role, ASSISTANT_ROLE, 0);
                    if (list instanceof List && ((List<?>) list).contains(targetPkg)) return true;
                }
            } catch (Throwable ignored) {}
            logMain("热切系统默认数字助理 -> " + targetPkg);
            if (!execOut(() -> sStopRequested, nowMillis() + 1500, "cmd", "role", "add-role-holder", "--user", "0", ASSISTANT_ROLE, targetPkg).ok()) {
                logMain("未确认默认数字助理：" + targetPkg);
                return false;
            }
            long deadline = nowMillis() + 1500;
            while (!sStopRequested && nowMillis() < deadline) {
                try {
                    Object role = getIRoleManager();
                    if (sRoleGetHolders != null) {
                        Object list = sRoleGetHolders.invoke(role, ASSISTANT_ROLE, 0);
                        if (list instanceof List && ((List<?>) list).contains(targetPkg)) return true;
                    }
                } catch (Throwable ignored) {}
                try { Thread.sleep(80); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            logMain("未确认默认数字助理：" + targetPkg);
            return false;
        }

        private boolean isActiveVoiceServiceFor(String targetPkg) {
            try {
                Object vis = getIVoiceInteractionManagerService();
                if (sVisGetActiveService != null) {
                    Object comp = sVisGetActiveService.invoke(vis);
                    if (comp == null) return false;
                    Object pkg = comp.getClass().getMethod("getPackageName").invoke(comp);
                    return targetPkg.equals(pkg);
                }
            } catch (Throwable ignored) {}
            // 反射不可用时不阻断快路径，由 showSession 失败后再触发自愈
            return true;
        }

        private boolean showVoiceSessionOnce() {
            try {
                Object vis = getIVoiceInteractionManagerService();
                if (sVisShowSession != null) {
                    return Boolean.TRUE.equals(sVisShowSession.invoke(vis, null, null, VOICE_SESSION_FLAGS, null));
                }
            } catch (Throwable ignored) {}
            CommandResult r = execOut(() -> sStopRequested, nowMillis() + 3000,
                    "service", "call", "voiceinteraction", "3", "null", "i32", "0", "i32", String.valueOf(VOICE_SESSION_FLAGS), "i32", "-1");
            return r.ok() && r.output.contains("00000000 00000001");
        }

        private boolean repairVoiceInteractionBinding(String targetPkg) {
            CommandResult q = execOut(() -> sStopRequested, nowMillis() + 1500,
                    "pm", "query-services", "-a", "android.service.voice.VoiceInteractionService", targetPkg);
            String component = parseVoiceInteractionComponent(targetPkg, q.ok() ? q.output : "");
            if (component == null || component.isEmpty()) {
                logMain("无法解析 VoiceInteractionService 组件：" + targetPkg);
                return false;
            }
            logMain("检测到 VoiceInteractionService 未绑定，自动修复 -> " + component);
            execOut(() -> sStopRequested, nowMillis() + 1500, "settings", "put", "secure", "assistant", component);
            CommandResult putVis = execOut(() -> sStopRequested, nowMillis() + 1500,
                    "settings", "put", "secure", "voice_interaction_service", component);
            if (!putVis.ok()) {
                logMain("写入 voice_interaction_service 失败：" + component);
                return false;
            }
            long deadline = nowMillis() + 1200;
            while (!sStopRequested && nowMillis() < deadline) {
                if (sVisGetActiveService != null && isActiveVoiceServiceFor(targetPkg)) return true;
                try { Thread.sleep(80); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            return true;
        }

        private boolean invokeVoiceSessionFast(String targetPkg) {
            if (!ensureAssistantRoleFast(targetPkg)) return false;
            boolean ok = invokeVoiceSessionWithRepair(targetPkg, new VoiceSessionOps() {
                @Override public boolean isActiveFor(String pkg) { return isActiveVoiceServiceFor(pkg); }
                @Override public boolean showSession() { return showVoiceSessionOnce(); }
                @Override public boolean repairBinding(String pkg) { return repairVoiceInteractionBinding(pkg); }
                @Override public void sleepQuietly(long ms) {
                    try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                @Override public boolean shouldStop() { return sStopRequested || Thread.currentThread().isInterrupted(); }
            });
            if (!ok) logMain("原生 VoiceSession 未返回 true");
            return ok;
        }

        private void cancelMainFlow() {
            AtomicBoolean prev = activeMainFlowCancel.getAndSet(null);
            if (prev != null) prev.set(true);
            Thread prevThread = activeMainFlowThread.getAndSet(null);
            if (prevThread != null && prevThread.isAlive()) {
                try { prevThread.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }

        private String stopActiveVscreen() {
            VscreenSession cur = activeVscreen.get();
            if (cur == null || cur.isDone()) return "VDISPLAY_IDLE";
            cur.requestStop();
            boolean done = false;
            try {
                done = cur.finished.await(6600, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!done) return "VDISPLAY_STOP_UNCONFIRMED";
            activeVscreen.compareAndSet(cur, null);
            return "HANGUP_UNCONFIRMED".equals(cur.reason) ? "VDISPLAY_STOP_UNCONFIRMED" : "VDISPLAY_STOPPED";
        }

        private long readTriggerTs(String kind) {
            try {
                File f = new File(stateDir, "last_trigger." + kind + ".ts");
                if (!f.exists()) return -10;
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                return s.matches("[0-9]+") ? Long.parseLong(s) : -10;
            } catch (Throwable ignored) {
                return -10;
            }
        }

        private void writeTriggerTs(String kind, long sec) {
            atomicWriteFile(new File(stateDir, "last_trigger." + kind + ".ts"), Long.toString(sec));
        }

        private void removeOwnedPidFile() {
            try {
                if (pidFile.exists() && new String(Files.readAllBytes(pidFile.toPath()), StandardCharsets.UTF_8)
                        .trim().equals(String.valueOf(myPid))) {
                    pidFile.delete();
                }
            } catch (Throwable ignored) {}
        }

        private boolean handleTrigger(String reasonTag, String sourceKind, String explicitTarget, long triggerStartMs) {
            synchronized (dispatchLock) {
                Object pm = null;
                Object wl = null;
                long boostGen = 0;
                boolean transferredLocks = false;
                try {
                    // 先从内存缓存解析路由；若为 off 直接放行，绝不触碰 WakeLock 与 PerfBoost！
                    RouteConfig cfg = getConfig();
                    String target = explicitTarget;
                    String screenState = "any";
                    if (target == null || target.isEmpty() || "voice".equals(target) || "power".equals(target)) {
                        String kind = ("voice".equals(target) || "power".equals(target)) ? target : sourceKind;
                        String u = "power".equals(kind) ? cfg.powerUnlocked : cfg.voiceUnlocked;
                        String l = "power".equals(kind) ? cfg.powerLocked : cfg.voiceLocked;
                        if (u.equals(l)) {
                            target = u;
                        } else if (isMainScreenUnlocked(() -> sStopRequested, nowMillis() + 800)) {
                            screenState = "unlocked";
                            target = u;
                        } else {
                            screenState = "locked";
                            target = l;
                        }
                    } else {
                        target = RouteConfig.normalizeTarget(target, "off");
                    }
                    if ("off".equals(target)) return true;

                    // 确认有效路由后立刻接牢 PARTIAL_WAKE_LOCK 与单所有者瞬时 PerfController！
                    try {
                        pm = getIPowerManager();
                        wl = acquirePartialWakeLock(pm);
                        boostGen = PerfController.engage(pm, PERF_BOOST_MAX_MS);
                    } catch (Throwable ignored) {}

                    logMain("命中 [" + reasonTag + ":" + screenState + "] -> 停止小布并拉起 " + target + " (delay=" + String.format(Locale.US, "%.2f", cfg.handoffDelay) + "s)");
                    cancelMainFlow();

                    boolean earlyPmsWakeup = "voice_pms_wakeup".equals(reasonTag);
                    long breenoDelayMs = earlyPmsWakeup ? 100L : 0L;

                    if ("chatgpt_vscreen".equals(target)) {
                        VscreenSession cur = activeVscreen.get();
                        if (cur != null && !cur.isDone()) {
                            if (cur.cleanupStarted.get()) {
                                // 上一轮正在清理，必须先确认结束，绝不重叠启动新虚拟屏
                                if ("VDISPLAY_STOP_UNCONFIRMED".equals(stopActiveVscreen())) {
                                    logMain("转发失败 (chatgpt_vscreen: 上一轮挂断未确认)");
                                    return false;
                                }
                            } else if (cur.inGracePeriod()) {
                                forceStopPackageFast(SPEECH_ASSIST_PKG, () -> sStopRequested);
                                logMain("虚拟屏建连中，忽略 8 秒保护期内的重复触发");
                                return true;
                            } else {
                                forceStopPackageFast(SPEECH_ASSIST_PKG, () -> sStopRequested);
                                logMain("再次触发 -> 结束虚拟屏（" + cur.state + "）");
                                String stopRes = stopActiveVscreen();
                                logMain("转发完成 (chatgpt_vscreen)");
                                return !"VDISPLAY_STOP_UNCONFIRMED".equals(stopRes);
                            }
                        }
                        final String vmode = "voice_xhigh".equals(cfg.voiceXhighMode) ? "voice_xhigh" : "app_xhigh";
                        atomicWriteFile(vdisplayStopFile, "");
                        int[] spec = resolveVirtualDisplaySpec(0, 0, 0);
                        logMain("启动虚拟屏（" + spec[0] + "x" + spec[1] + "@" + spec[2] + ", " + vmode + ", 热引擎）");
                        final long gen = sessionGenSeq.incrementAndGet();
                        final VscreenSession next = new VscreenSession(
                                vdisplayStateFile.getAbsolutePath(), vdisplayStopFile.getAbsolutePath(),
                                gen, () -> sessionGenSeq.get() == gen);
                        // 发布会话前先交付 WakeLock 与 Boost 所有权，杜绝快速取消时的泄漏空档！
                        next.attachResources(pm, wl, boostGen);
                        activeVscreen.set(next);
                        Thread worker = new Thread(() -> {
                            int rc = 1;
                            try {
                                rc = executeVscreenSession(next, vmode, spec[0], spec[1], spec[2], false, false,
                                        triggerStartMs, true, breenoDelayMs,
                                        tMsg -> logMain("虚拟屏就绪（" + tMsg + "）"));
                            } finally {
                                activeVscreen.compareAndSet(next, null);
                                if (rc != 0 && !"STOP_REQUESTED".equals(next.reason)
                                        && !"HANDOFF_TO_MAIN_DISPLAY".equals(next.reason)
                                        && !"VOICE_ENDED".equals(next.reason)) {
                                    logMain("虚拟屏异常结束（reason=" + next.reason + "）");
                                }
                            }
                        }, "b2c-vscreen-worker");
                        worker.setDaemon(true);
                        try {
                            worker.start();
                            transferredLocks = true;
                        } catch (Throwable startErr) {
                            activeVscreen.compareAndSet(next, null);
                            next.cleanup(false);
                            transferredLocks = true;
                            throw startErr;
                        }
                        boolean openedOk = next.opened.await(2500, TimeUnit.MILLISECONDS) && next.display > 0;
                        if (!openedOk) {
                            logMain("转发失败 (chatgpt_vscreen)");
                            return false;
                        }
                        logMain("转发完成 (chatgpt_vscreen)");
                        return true;
                    }

                    // 切向非虚拟屏目标时先释放已有虚拟屏
                    if ("VDISPLAY_STOP_UNCONFIRMED".equals(stopActiveVscreen())) {
                        logMain("转发失败 (" + target + ")");
                        return false;
                    }
                    if (breenoDelayMs > 0) Thread.sleep(breenoDelayMs);
                    if (!forceStopPackageFast(SPEECH_ASSIST_PKG, () -> sStopRequested)) {
                        logMain("转发失败 (" + target + ": 停止小布失败)");
                        return false;
                    }
                    long delayMs = Math.round(cfg.handoffDelay * 1000.0);
                    if (delayMs > 0) Thread.sleep(delayMs);

                    boolean ok = true;
                    if ("chatgpt_session".equals(target)) {
                        if (!invokeVoiceSessionFast(CHATGPT_PKG)) {
                            ok = startChatGpt(0, VOICE_URL, () -> sStopRequested);
                        }
                    } else if ("gemini_session".equals(target)) {
                        if (!invokeVoiceSessionFast(GOOGLE_ASSIST_PKG)) {
                            ok = startActivityDirect(0, "com.google.android.apps.bard",
                                    "com.google.android.apps.bard.shellapp.BardEntryPointActivity", null)
                                    || execOut(() -> sStopRequested, "cmd", "activity", "start-activity", "-n", GEMINI_ENTRY_COMPONENT).ok();
                        }
                    } else if ("chatgpt_voice".equals(target)) {
                        if ("off".equals(cfg.voiceXhighMode)) {
                            ok = startChatGpt(0, VOICE_URL, () -> sStopRequested);
                        } else {
                            final boolean appMode = "app_xhigh".equals(cfg.voiceXhighMode);
                            final AtomicBoolean flowCancel = new AtomicBoolean(false);
                            activeMainFlowCancel.set(flowCancel);
                            Thread worker = new Thread(() -> {
                                int rc = runMainDisplayFlow(appMode, flowCancel::get, false);
                                logMain("ChatGPT 全屏辅助操作结束（" + cfg.voiceXhighMode + ", rc=" + rc + "）");
                            }, "b2c-main-xhigh");
                            worker.setDaemon(true);
                            activeMainFlowThread.set(worker);
                            worker.start();
                        }
                    }
                    logMain((ok ? "转发完成 (" : "转发失败 (") + target + ")");
                    return ok;
                } catch (Throwable t) {
                    logMain("转发异常：" + t);
                    return false;
                } finally {
                    if (!transferredLocks) {
                        if (boostGen > 0) PerfController.release(boostGen);
                        releasePartialWakeLock(pm, wl);
                    }
                }
            }
        }

        private boolean startCtrlSocket() {
            Object boundServer = null;
            Throwable lastErr = null;
            for (int attempt = 0; attempt < 6; attempt++) {
                try {
                    Class<?> lssCls = Class.forName("android.net.LocalServerSocket");
                    boundServer = lssCls.getConstructor(String.class).newInstance(CTRL_SOCKET_NAME);
                    ctrlServerSocket = boundServer;
                    lastErr = null;
                    break;
                } catch (Throwable e) {
                    lastErr = e;
                    try { Thread.sleep(100); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
            if (boundServer == null) {
                log("CTRL_SOCKET_BIND_ERR: " + lastErr);
                return false;
            }
            final Object server = boundServer;
            Thread t = new Thread(() -> {
                try {
                    Class<?> lssCls = server.getClass();
                    Method mAccept = lssCls.getMethod("accept");
                    Class<?> lsCls = Class.forName("android.net.LocalSocket");
                    Method mSetTimeout = lsCls.getMethod("setSoTimeout", int.class);
                    Method mCreds = lsCls.getMethod("getPeerCredentials");
                    Method mIn = lsCls.getMethod("getInputStream");
                    Method mOut = lsCls.getMethod("getOutputStream");
                    Method mClose = lsCls.getMethod("close");
                    while (!sStopRequested) {
                        Object client;
                        try {
                            client = mAccept.invoke(server);
                        } catch (Throwable e) {
                            if (sStopRequested) break;
                            continue;
                        }
                        try {
                            mSetTimeout.invoke(client, 3000);
                            Object creds = mCreds.invoke(client);
                            int peerUid = (Integer) creds.getClass().getMethod("getUid").invoke(creds);
                            if (peerUid != myUid && peerUid != 0) continue;
                            String cmdLine = readBoundedLine((InputStream) mIn.invoke(client), 256);
                            if (cmdLine == null) continue;
                            cmdLine = cmdLine.trim();
                            PrintWriter pw = new PrintWriter(new OutputStreamWriter((OutputStream) mOut.invoke(client), StandardCharsets.UTF_8), true);
                            if ("PING".equals(cmdLine)) {
                                pw.println("PONG pid=" + myPid);
                            } else if ("STOP_VDISPLAY".equals(cmdLine)) {
                                String res = stopActiveVscreen();
                                pw.println(res);
                            } else if (cmdLine.startsWith("TEST ")) {
                                String arg = cmdLine.substring(5).trim();
                                boolean ok = handleTrigger("manual_test", "power".equals(arg) ? "power" : "voice", arg, nowMillis());
                                pw.println(ok ? ("TEST_DONE (target=" + arg + ")") : ("ERR test_failed target=" + arg));
                            } else if ("SHUTDOWN".equals(cmdLine)) {
                                sStopRequested = true;
                                dispatchExecutor.shutdownNow();
                                cancelMainFlow();
                                stopActiveVscreen();
                                PerfController.forceReleaseAll();
                                Process lp = logcatProcess;
                                if (lp != null) lp.destroyForcibly();
                                closeCtrlSocket();
                                removeOwnedPidFile();
                                pw.println("SHUTDOWN_OK");
                                break;
                            } else {
                                pw.println("ERR unknown");
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            try { mClose.invoke(client); } catch (Throwable ignored) {}
                        }
                    }
                } catch (Throwable e) {
                    log("CTRL_SOCKET_ERR: " + e);
                } finally {
                    closeCtrlSocket();
                }
            }, "b2c-ctrl-server");
            t.setDaemon(true);
            t.start();
            return true;
        }

        private static String readBoundedLine(InputStream in, int maxBytes) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') break;
                if (buf.size() < maxBytes) buf.write(b);
            }
            if (b == -1 && buf.size() == 0) return null;
            return buf.toString("UTF-8");
        }

        private void closeCtrlSocket() {
            Object s = ctrlServerSocket;
            ctrlServerSocket = null;
            if (s != null) {
                try { s.getClass().getMethod("close").invoke(s); } catch (Throwable ignored) {}
            }
        }

        int run() {
            stateDir.mkdirs();
            prewarmServices();
            // 后台一次性预配置 PLAY_AUDIO 与 Doze 白名单，唤醒热路径 0 子进程开销！
            Thread prep = new Thread(() -> {
                execOut(() -> sStopRequested, nowMillis() + 3000, "cmd", "appops", "set", CHATGPT_PKG, "PLAY_AUDIO", "allow");
                execOut(() -> sStopRequested, nowMillis() + 3000, "dumpsys", "deviceidle", "whitelist", "+" + CHATGPT_PKG);
            }, "b2c-daemon-prep");
            prep.setDaemon(true);
            prep.start();

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                sStopRequested = true;
                dispatchExecutor.shutdownNow();
                cancelMainFlow();
                stopActiveVscreen();
                PerfController.forceReleaseAll();
                Process lp = logcatProcess;
                if (lp != null) lp.destroyForcibly();
                closeCtrlSocket();
                removeOwnedPidFile();
                logExecutor.shutdown();
                try { logExecutor.awaitTermination(300, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
                logMainSync("守护进程停止 (PID=" + myPid + ")");
            }, "b2c-daemon-shutdown"));

            ensureMainLooper();
            if (!startCtrlSocket()) {
                log("DAEMON_ABORT: ctrl socket bind failed");
                return 1;
            }
            readWakeupUidIfNeeded();
            boolean pidPublished = false;

            while (!sStopRequested) {
                readWakeupUidIfNeeded();
                lastVoiceTriggerSec = readTriggerTs("voice");
                lastPowerTriggerSec = readTriggerTs("power");
                String nowStr = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
                String floor = nowStr.substring(0, nowStr.indexOf('.'));
                LogMatcher matcher = new LogMatcher(wakeupUid, nowStr);
                Process p = null;
                try {
                    p = new ProcessBuilder(
                            "logcat", "-b", "system", "-b", "main", "-v", "uid",
                            "-T", floor + ".000",
                            "-s", "ActivityTaskManager:D", "ActivityManager:I",
                            "PowerManagerService:I", "KEYLOG_SinglePowerKeyMonitor:V"
                    ).redirectErrorStream(true).start();
                    logcatProcess = p;
                    if (!pidPublished) {
                        atomicWriteFile(pidFile, String.valueOf(myPid));
                        pidPublished = true;
                        logMain("守护进程已启动 (PID=" + myPid + ", WAKEUP_UID=" + (wakeupUid.isEmpty() ? "unknown" : wakeupUid) + ", 常驻热引擎)");
                    }
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while (!sStopRequested && (line = br.readLine()) != null) {
                            long nowSec = monoSec();
                            LogMatch m = matcher.match(line, nowSec);
                            if (m == null) continue;
                            long last = "voice".equals(m.sourceKind) ? lastVoiceTriggerSec : lastPowerTriggerSec;
                            long elapsed = nowSec - last;
                            if (elapsed >= 0 && elapsed < 3) continue;
                            if ("voice".equals(m.sourceKind)) lastVoiceTriggerSec = nowSec;
                            else lastPowerTriggerSec = nowSec;
                            writeTriggerTs(m.sourceKind, nowSec);
                            final long eventStartMs = nowMillis();
                            final String matchReason = m.reason;
                            final String matchKind = m.sourceKind;
                            dispatchExecutor.execute(() -> {
                                if (sStopRequested || nowMillis() - eventStartMs > 2500) return;
                                handleTrigger(matchReason, matchKind, null, eventStartMs);
                                long doneSec = monoSec();
                                if ("voice".equals(matchKind)) lastVoiceTriggerSec = doneSec;
                                else lastPowerTriggerSec = doneSec;
                                writeTriggerTs(matchKind, doneSec);
                            });
                        }
                    }
                } catch (Throwable e) {
                    if (!sStopRequested) log("DAEMON_LOGCAT_ERR: " + e);
                } finally {
                    logcatProcess = null;
                    if (p != null) p.destroyForcibly();
                }
                if (!sStopRequested) {
                    logMain("logcat 监听断开，1 秒后自动重连");
                    try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
                }
            }
            return 0;
        }
    }

    private static int runDaemonServer(String confFile, String logFile, String pidFile, String stateDir, String wakeupUid) {
        try {
            return new DaemonServer(confFile, logFile, pidFile, stateDir, wakeupUid).run();
        } catch (Throwable e) {
            log("DAEMON_FATAL: " + e);
            return 1;
        }
    }

    // 返回码：0=成功，1=服务端已受理但执行失败/超时（调用方不应重复派发），2=未连上控制口或对端校验失败（可安全回退）
    private static int runCtrlClient(String command) {
        Object sock = null;
        boolean connected = false;
        try {
            int myUid = (Integer) Class.forName("android.os.Process").getMethod("myUid").invoke(null);
            Class<?> lsCls = Class.forName("android.net.LocalSocket");
            Class<?> addrCls = Class.forName("android.net.LocalSocketAddress");
            sock = lsCls.getConstructor().newInstance();
            Object addr = addrCls.getConstructor(String.class).newInstance(CTRL_SOCKET_NAME);
            lsCls.getMethod("connect", addrCls).invoke(sock, addr);
            Object creds = lsCls.getMethod("getPeerCredentials").invoke(sock);
            int peerUid = (Integer) creds.getClass().getMethod("getUid").invoke(creds);
            if (peerUid != myUid && peerUid != 0) return 2;
            lsCls.getMethod("setSoTimeout", int.class).invoke(sock, 8000);
            OutputStream os = (OutputStream) lsCls.getMethod("getOutputStream").invoke(sock);
            os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            connected = true;
            BufferedReader br = new BufferedReader(new InputStreamReader(
                    (InputStream) lsCls.getMethod("getInputStream").invoke(sock), StandardCharsets.UTF_8));
            String resp = br.readLine();
            if (resp != null) System.out.println(resp);
            return resp != null && !resp.startsWith("ERR") ? 0 : 1;
        } catch (Throwable e) {
            return connected ? 1 : 2;
        } finally {
            if (sock != null) {
                try { sock.getClass().getMethod("close").invoke(sock); } catch (Throwable ignored) {}
            }
        }
    }
}
