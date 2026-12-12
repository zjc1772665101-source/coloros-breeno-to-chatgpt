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
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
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
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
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
    private static final long FRESH_VOICE_WITHOUT_EFFORT_MS = 1800;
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
    private static final String DOT_SERVICE = "com.openai.feature.codex.voice.AgentVoiceForegroundService";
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
        boolean contains(Box b) {
            return left <= b.left && top <= b.top && right >= b.right && bottom >= b.bottom;
        }
        boolean intersectsScreen(int w, int h) {
            return (w <= 0 || h <= 0) || (right > 0 && left < w && bottom > 0 && top < h);
        }
    }

    static final class UiSnapshot {
        Object dotDial, dotEnd;
        Box dotDialBox, dotEndBox;
        boolean dotTab, dotOptions, dotMinimize, duplicateDial, duplicateEnd;

        boolean canDialDot() {
            return complete && windowId >= 0 && dotTab && dotOptions && dotDial != null
                    && !duplicateDial && !dotMinimize && dotEnd == null;
        }

        boolean canHangupDot() {
            return complete && windowId >= 0 && dotMinimize && dotEnd != null && !duplicateEnd;
        }
        boolean complete = true;
        int windowId = -1;
        long windowEpoch;
        long contentSequence;
        int visited;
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
        Box doneBtn;
        Object doneNode;
        Box endBtn;
        Object endNode;
        String sliderLabelLevel = "";
        boolean inExistingChat;
        boolean hasVoiceMarker;
        boolean hasConfigTitle;
        boolean hasReasoningEffortLabel;
        boolean sawPro;
        boolean conflictingEffort;
        boolean voiceEnd;
        boolean legacyEffort;
        Object sliderXhighNode;
        Box sliderXhighBox;
        boolean multipleXhighChoices;
        final boolean sameWindow(UiSnapshot other) {
            return windowId == other.windowId && windowEpoch == other.windowEpoch;
        }

        boolean inVoice() { return hasEffortControls() || endBtn != null || hasVoiceMarker; }
        boolean hasEffortControls() { return effortBtn != null || sliderBar != null; }
        boolean hasEffortConfigPanel() { return sliderBar == null && hasConfigTitle && hasReasoningEffortLabel; }
        boolean showsPro() { return sawPro || "pro".equals(effortLevel) || "pro".equals(sliderLabelLevel); }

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

    enum ScanMode { FULL, HOME, VOICE, DOT }

    static final class UiaReflection {
        final Method windows, displayWindows, root, active, type, layer, windowId, nodeWindowId;
        final Method pkg, desc, text, enabled, visible, clickable, parent, action, count, child, bounds;
        final Constructor<?> rect;
        final Field left, top, right, bottom;

        UiaReflection(Class<?> uia, Class<?> displays, Class<?> win, Class<?> node, Class<?> rectType)
                throws ReflectiveOperationException {
            windows = uia.getMethod("getWindowsOnAllDisplays");
            displayWindows = displays.getMethod("get", int.class);
            root = win.getMethod("getRoot");
            active = win.getMethod("isActive");
            type = win.getMethod("getType");
            layer = win.getMethod("getLayer");
            windowId = win.getMethod("getId");
            pkg = node.getMethod("getPackageName");
            desc = node.getMethod("getContentDescription");
            text = node.getMethod("getText");
            enabled = node.getMethod("isEnabled");
            visible = node.getMethod("isVisibleToUser");
            clickable = node.getMethod("isClickable");
            parent = node.getMethod("getParent");
            action = node.getMethod("performAction", int.class);
            count = node.getMethod("getChildCount");
            child = node.getMethod("getChild", int.class);
            nodeWindowId = node.getMethod("getWindowId");
            bounds = node.getMethod("getBoundsInScreen", rectType);
            rect = rectType.getConstructor();
            left = rectType.getField("left");
            top = rectType.getField("top");
            right = rectType.getField("right");
            bottom = rectType.getField("bottom");
        }
    }

    private static final class AndroidUiaReflection {
        final UiaReflection scan;
        final Constructor<?> handler, connection, automation;
        final Method getLooper, quit, connect, disconnect, getInfo, setInfo, clearCache;
        final Field flags;
        final Class<?> listener;
        final Method setListener, eventPkg, eventDisplay, eventType, eventWindow;

        AndroidUiaReflection() throws ReflectiveOperationException {
            Class<?> ht = Class.forName("android.os.HandlerThread");
            Class<?> con = Class.forName("android.app.UiAutomationConnection");
            Class<?> ui = Class.forName("android.app.UiAutomation");
            Class<?> info = Class.forName("android.accessibilityservice.AccessibilityServiceInfo");
            scan = new UiaReflection(ui, Class.forName("android.util.SparseArray"),
                    Class.forName("android.view.accessibility.AccessibilityWindowInfo"),
                    Class.forName("android.view.accessibility.AccessibilityNodeInfo"), Class.forName("android.graphics.Rect"));
            handler = ht.getConstructor(String.class);
            connection = con.getConstructor();
            Constructor<?> found = null;
            for (Constructor<?> candidate : ui.getDeclaredConstructors()) {
                Class<?>[] params = candidate.getParameterTypes();
                if (params.length == 2 && "android.os.Looper".equals(params[0].getName())
                        && params[1].isAssignableFrom(con)) {
                    candidate.setAccessible(true);
                    found = candidate;
                    break;
                }
            }
            if (found == null) throw new NoSuchMethodException("UiAutomation constructor");
            automation = found;
            getLooper = ht.getMethod("getLooper");
            quit = ht.getMethod("quitSafely");
            Method withFlags = optionalMethod(ui, "connect", int.class);
            connect = withFlags == null ? ui.getMethod("connect") : withFlags;
            disconnect = ui.getMethod("disconnect");
            getInfo = ui.getMethod("getServiceInfo");
            setInfo = ui.getMethod("setServiceInfo", info);
            clearCache = ui.getMethod("clearCache");
            flags = info.getField("flags");
            listener = Class.forName("android.app.UiAutomation$OnAccessibilityEventListener");
            setListener = ui.getMethod("setOnAccessibilityEventListener", listener);
            Class<?> event = Class.forName("android.view.accessibility.AccessibilityEvent");
            eventPkg = event.getMethod("getPackageName");
            eventDisplay = event.getMethod("getDisplayId");
            eventType = event.getMethod("getEventType");
            eventWindow = event.getMethod("getWindowId");
        }

        private static Method optionalMethod(Class<?> type, String name, Class<?>... params) {
            try { return type.getMethod(name, params); }
            catch (ReflectiveOperationException | SecurityException ignored) { return null; }
        }

    }

    static final class UiaSession {
        private static AndroidUiaReflection cachedAndroid;
        private static synchronized AndroidUiaReflection androidReflection() throws ReflectiveOperationException {
            if (cachedAndroid == null) cachedAndroid = new AndroidUiaReflection();
            return cachedAndroid;
        }

        Thread handlerThread;
        Object uia;
        UiaReflection reflection;
        private AndroidUiaReflection android;
        Object reusableRect;
        volatile int targetDisplayId = -1;
        volatile int targetWindowId = -1;
        volatile long windowEpoch;
        private boolean wideTree;
        private UiSnapshot lastSnapshot;
        private static final int WINDOW_EVENTS = 0x20 | 0x400000;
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
                    for (int waited = 0; waited < 150 && !stopped.getAsBoolean(); waited += 30) {
                        Thread.sleep(30);
                    }
                }
            }
        }

        private void open() throws Exception {
            ensureMainLooper();
            android = androidReflection();
            reflection = android.scan;
            handlerThread = (Thread) android.handler.newInstance("b2c-uia");
            handlerThread.setPriority(Thread.MAX_PRIORITY);
            handlerThread.start();
            uia = android.automation.newInstance(android.getLooper.invoke(handlerThread), android.connection.newInstance());

            // FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES = 1，不干扰已有无障碍服务
            if (android.connect.getParameterCount() == 1) android.connect.invoke(uia, 1);
            else android.connect.invoke(uia);
            configure(true);
            reusableRect = reflection.rect.newInstance();
            attachEventListener();
        }

        private void configure(boolean wide) throws Exception {
            Object info = android.getInfo.invoke(uia);
            if (info == null) throw new IllegalStateException("UiAutomation service info unavailable");
            // 保留原有 flags 与默认 eventTypes（覆盖收窄 eventTypes 会导致 Android 关闭 AccessibilityCache，
            // 使每次 getChild(i) 退化为跨进程同步 Binder IPC，单次遍历暴慢 10x+）；事件过滤在 listener 中完成。
            int curFlags = android.flags.getInt(info);
            int targetFlags = (curFlags & ~2) | 64 | (wide ? 2 : 0);
            android.flags.setInt(info, targetFlags);
            android.setInfo.invoke(uia, info);
            Object applied = android.getInfo.invoke(uia);
            if (applied == null || (android.flags.getInt(applied) & 66) != (64 | (wide ? 2 : 0))) {
                throw new IllegalStateException("UiAutomation flags were not applied");
            }
            wideTree = wide;
        }

        static boolean eventOnTarget(int display, int window, int sourceDisplay, int sourceWindow) {
            return display >= 0 && (sourceDisplay >= 0 ? sourceDisplay == display
                    : window >= 0 && window == sourceWindow);
        }

        private void attachEventListener() throws Exception {
            Class<?> listenerCls = android.listener;
            Object proxy = Proxy.newProxyInstance(listenerCls.getClassLoader(), new Class<?>[]{listenerCls}, (p, m, args) -> {
                    switch (m.getName()) {
                        case "equals": return p == args[0];
                        case "hashCode": return System.identityHashCode(p);
                        case "toString": return "b2c-uia-event-listener";
                        default: break;
                    }
                    if ("onAccessibilityEvent".equals(m.getName()) && args != null && args.length == 1 && args[0] != null) {
                        try {
                            Object event = args[0];
                            Object pkg = android.eventPkg.invoke(event);
                            int type = (Integer) android.eventType.invoke(event);
                            boolean windowEvent = (type & WINDOW_EVENTS) != 0;
                            boolean contentEvent = (type & 0x800) != 0;
                            if ((windowEvent || (contentEvent && CHATGPT_PKG.equals(String.valueOf(pkg))))
                                    && eventOnTarget(targetDisplayId, targetWindowId,
                                    (Integer) android.eventDisplay.invoke(event), (Integer) android.eventWindow.invoke(event))) {
                                synchronized (uiEventLock) {
                                    if (windowEvent) windowEpoch++;
                                    uiEventSeq++;
                                    uiEventLock.notifyAll();
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                    return null;
            });
            android.setListener.invoke(uia, proxy);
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

        synchronized boolean close() {
            boolean closed = true;
            if (uia != null) {
                try { android.disconnect.invoke(uia); uia = null; }
                catch (Exception e) { log("UIA_DISCONNECT_FAILED: " + e); closed = false; }
            }
            if (handlerThread != null) {
                try {
                    android.quit.invoke(handlerThread);
                    handlerThread.join(300);
                    if (handlerThread.isAlive()) {
                        try { handlerThread.getClass().getMethod("quit").invoke(handlerThread); } catch (Throwable ignored) {}
                        handlerThread.join(250);
                    }
                    if (handlerThread.isAlive()) {
                        log("UIA_THREAD_CLOSE_TIMEOUT");
                        closed = false;
                    } else handlerThread = null;
                } catch (Exception e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    log("UIA_THREAD_CLOSE_FAILED: " + e);
                    closed = false;
                }
            }
            return closed;
        }

        private List<?> windows(int displayId, FreshDiag diag) throws Exception {
            long started = diag == null ? 0 : System.nanoTime();
            Object all;
            try {
                all = reflection.windows.invoke(uia);
            } finally {
                if (diag != null) diag.winMax = Math.max(diag.winMax, System.nanoTime() - started);
            }
            Object list = reflection.displayWindows.invoke(all, displayId);
            return list instanceof List ? (List<?>) list : java.util.Collections.emptyList();
        }

        private boolean chatGptRoot(Object root) throws Exception {
            return root != null && CHATGPT_PKG.contentEquals(String.valueOf(reflection.pkg.invoke(root)));
        }

        synchronized boolean chatGptFocusedOnMain() {
            try {
                List<MainWindow> windows = new ArrayList<>();
                for (Object window : windows(0, null)) {
                    try {
                        int type = (Integer) reflection.type.invoke(window);
                        // An IME can be focused while its application window stays active.
                        if (type != TYPE_APPLICATION) continue;
                        boolean active = (Boolean) reflection.active.invoke(window);
                        if (active) windows.add(new MainWindow(type, true, (Integer) reflection.layer.invoke(window),
                                chatGptRoot(reflection.root.invoke(window))));
                    } catch (Exception ignored) {}
                }
                return focusedChatGptWindow(windows);
            } catch (Exception ignored) {}
            return false;
        }

        synchronized boolean tapLiveEnd(int displayId, int ownerWindowId, long deadline) {
            if (Thread.currentThread().isInterrupted() || remainingMillis(deadline) == 0) return false;
            UiSnapshot live = snapshot(displayId, ScanMode.FULL, 0, 0,
                    () -> Thread.currentThread().isInterrupted() || remainingMillis(deadline) == 0);
            if (!live.complete || live.windowId != ownerWindowId || live.startBtn != null || live.inExistingChat
                    || live.endBtn == null || !(live.voiceEnd || live.hasVoiceMarker || live.hasEffortControls())
                    || !stillCurrent(live, displayId) || Thread.currentThread().isInterrupted()
                    || remainingMillis(deadline) == 0) return false;
            try {
                if (Boolean.TRUE.equals(reflection.clickable.invoke(live.endNode))) {
                    try { reflection.action.invoke(live.endNode, ACTION_CLICK); }
                    catch (ReflectiveOperationException e) { log("HANGUP_CLICK_REPLY_UNKNOWN: " + e); }
                    return true; // A false action reply can still mean the click was delivered.
                }
                BooleanSupplier allowed = () -> remainingMillis(deadline) > 0 && !Thread.currentThread().isInterrupted()
                        && stillCurrent(live, displayId);
                if (clickAncestor(live.endNode, live.endBtn, Math.max(200, live.endBtn.width() * 6),
                        Math.max(200, live.endBtn.height() * 6), allowed, () -> stillCurrent(live, displayId)) != null) {
                    return true;
                }
                return injectTap(displayId, live.endBtn.cx(), live.endBtn.cy(), allowed, deadline);
            } catch (Exception ignored) {}
            return false;
        }

        private Object topWindow(int displayId, FreshDiag diag) throws Exception {
            List<?> wins = windows(displayId, diag);
            if (diag != null && diag.firstWin == -1 && !wins.isEmpty()) diag.firstWin = nowMillis() - diag.t0;
            Object frontApp = null;
            int frontLayer = Integer.MIN_VALUE, activeOtherLayer = Integer.MIN_VALUE;
            int activeApps = 0;
            boolean tied = false;
            for (Object win : wins) {
                int type = (Integer) reflection.type.invoke(win);
                int layer = (Integer) reflection.layer.invoke(win);
                boolean active = (Boolean) reflection.active.invoke(win);
                if (type != TYPE_APPLICATION) {
                    if (active && type != 2) activeOtherLayer = Math.max(activeOtherLayer, layer); // IME
                    continue;
                }
                if (active) activeApps++;
                if (layer > frontLayer) {
                    frontLayer = layer;
                    frontApp = win;
                    tied = false;
                } else if (layer == frontLayer) tied = true;
            }
            if (frontApp == null || tied || activeOtherLayer >= frontLayer) return null;
            if (displayId == 0) {
                return activeApps == 1 && Boolean.TRUE.equals(reflection.active.invoke(frontApp)) ? frontApp : null;
            }
            if (activeApps > 1) return null;
            if (activeApps == 1 && !Boolean.TRUE.equals(reflection.active.invoke(frontApp))) return null;
            return frontApp;
        }

        private boolean stillCurrent(UiSnapshot snap, int displayId) {
            if (snap == null || snap.windowId < 0) return false;
            try {
                Object top = topWindow(displayId, null);
                return top != null && (Integer) reflection.windowId.invoke(top) == snap.windowId;
            } catch (Exception ignored) {
                return false;
            }
        }

        synchronized UiSnapshot freshSnapshot(int displayId, ScanMode mode, int w, int h,
                                              BooleanSupplier stopped, FreshDiag diag) {
            try {
                if (android != null) android.clearCache.invoke(uia);
                return snapshot(displayId, mode, w, h, stopped, diag);
            } catch (Exception e) {
                log("UIA_FRESH_QUERY_FAILED: " + e);
                return lastSnapshot = incompleteSnapshot();
            }
        }

        synchronized UiSnapshot expandedSnapshot(int displayId, ScanMode mode, int w, int h,
                                                 BooleanSupplier stopped, FreshDiag diag) {
            try {
                if (android != null) {
                    if (!wideTree) configure(true);
                    android.clearCache.invoke(uia);
                }
                return snapshot(displayId, mode, w, h, stopped, diag);
            } catch (Exception e) {
                log("UIA_EXPANDED_QUERY_FAILED: " + e);
                return lastSnapshot = incompleteSnapshot();
            }
        }

        private static UiSnapshot incompleteSnapshot() {
            UiSnapshot snap = new UiSnapshot();
            snap.complete = false;
            return snap;
        }

        UiSnapshot snapshot(int displayId) {
            return snapshot(displayId, ScanMode.FULL, 0, 0, null);
        }

        UiSnapshot snapshot(int displayId, ScanMode mode, int screenW, int screenH, BooleanSupplier stopped) {
            return snapshot(displayId, mode, screenW, screenH, stopped, null);
        }

        synchronized UiSnapshot snapshot(int displayId, ScanMode mode, int screenW, int screenH,
                                         BooleanSupplier stopped, FreshDiag diag) {
            targetDisplayId = displayId;
            long started = diag == null ? 0 : System.nanoTime();
            long rootNs = -1;
            UiSnapshot snap = new UiSnapshot();
            lastSnapshot = snap;
            snap.windowEpoch = windowEpoch;
            snap.contentSequence = uiEventSeq;
            long scanDeadline = nowMillis() + 1500;
            BooleanSupplier mayStop = () -> nowMillis() >= scanDeadline
                    || (stopped != null && stopped.getAsBoolean());
            List<Box> labelBoxes = new ArrayList<>();
            List<String> labelLevels = new ArrayList<>();
            boolean walkedRoot = false;
            try {
                try {
                    if (scanStopped(snap, mayStop)) return snap;
                    Object top = topWindow(displayId, diag);
                    if (top == null || scanStopped(snap, mayStop)) return lastSnapshot = incompleteSnapshot();
                    snap.windowId = (Integer) reflection.windowId.invoke(top);
                    targetWindowId = snap.windowId;
                    long rootStart = diag == null ? 0 : System.nanoTime();
                    Object root = reflection.root.invoke(top);
                    if (diag != null) rootNs = System.nanoTime() - rootStart;
                    if (chatGptRoot(root) && (Integer) reflection.nodeWindowId.invoke(root) == snap.windowId) {
                        if (diag != null && diag.firstRoot == -1) diag.firstRoot = nowMillis() - diag.t0;
                        long walkStart = diag == null ? 0 : System.nanoTime();
                        try {
                            walkNode(root, snap, labelBoxes, labelLevels, 0, mode, screenW, screenH, mayStop);
                            walkedRoot = true;
                        } finally {
                            if (diag != null) diag.walkMax = Math.max(diag.walkMax, System.nanoTime() - walkStart);
                        }
                    } else snap.complete = false;
                } catch (Exception ignored) {
                    snap.complete = false;
                    if (diag != null) diag.snapErr++;
                }
                if (snap.complete && !stillCurrent(snap, displayId)) snap.complete = false;
                scanStopped(snap, mayStop);
                snap.resolveSliderLabel(labelBoxes, labelLevels);
                return snap;
            } finally {
                if (diag != null) {
                    long ended = System.nanoTime();
                    diag.recordSnapshot(lastSnapshot, walkedRoot, ended, ended - started, rootNs);
                }
            }
        }

        void walkNode(Object node, UiSnapshot snap, List<Box> labelBoxes, List<String> labelLevels, int depth) throws Exception {
            walkNode(node, snap, labelBoxes, labelLevels, depth, ScanMode.FULL, 0, 0, null);
        }

        private static boolean scanStopped(UiSnapshot snap, BooleanSupplier stopped) {
            if (stopped == null || !stopped.getAsBoolean()) return false;
            snap.complete = false;
            return true;
        }

        private static boolean scanVeto(UiSnapshot snap, ScanMode mode) {
            return (mode == ScanMode.HOME && snap.inVoice()) || (mode == ScanMode.VOICE && snap.showsPro());
        }

        void walkNode(Object node, UiSnapshot snap, List<Box> labelBoxes, List<String> labelLevels, int depth,
                      ScanMode mode, int screenW, int screenH, BooleanSupplier stopped) throws Exception {
            if (scanStopped(snap, stopped)) return;
            if (node == null || depth > 128 || ++snap.visited > 1600
                    || (snap.windowId >= 0 && (Integer) reflection.nodeWindowId.invoke(node) != snap.windowId)) {
                snap.complete = false;
                return;
            }

            String desc = normalizedLabel(reflection.desc.invoke(node));
            String text = mode == ScanMode.DOT ? "" : normalizedLabel(reflection.text.invoke(node));
            if (mode == ScanMode.DOT && ("dot".equalsIgnoreCase(desc) || "打开助手选项".equals(desc) || "通话".equals(desc)
                    || "结束".equals(desc) || "最小化通话".equals(desc)) && chatGptRoot(node)
                    && Boolean.TRUE.equals(reflection.visible.invoke(node))
                    && Boolean.TRUE.equals(reflection.enabled.invoke(node))) {
                readBounds(node);
                Box b = boundsBox();
                if (b.valid() && b.intersectsScreen(screenW, screenH)) {
                    if ("通话".equals(desc)) {
                        snap.duplicateDial |= snap.dotDial != null;
                        snap.dotDial = node;
                        snap.dotDialBox = b;
                    } else if ("结束".equals(desc)) {
                        snap.duplicateEnd |= snap.dotEnd != null && snap.dotEnd != node;
                        snap.dotEnd = node;
                        snap.dotEndBox = b;
                    } else if ("最小化通话".equals(desc)) snap.dotMinimize = true;
                    else if ("打开助手选项".equals(desc)) snap.dotOptions = true;
                    else snap.dotTab = true;
                }
            }
            Marker fromDesc = mode == ScanMode.DOT ? Marker.NONE : descMarker(desc);
            Marker fromText = textMarker(text);
            if ((fromDesc != Marker.NONE || fromText != Marker.NONE) && chatGptRoot(node)
                    && (Boolean) reflection.visible.invoke(node)) {
                // A visible old-chat marker vetoes the homepage even if its geometry is stale.
                if (fromDesc == Marker.NEW_CHAT || fromDesc == Marker.OLD_CHAT) snap.inExistingChat = true;
                readBounds(node);
                Box box = boundsBox();
                // Compose does not guarantee that an ancestor's bounds contain its descendants.
                if (box.valid() && box.intersectsScreen(screenW, screenH)) {
                    if (Boolean.TRUE.equals(reflection.enabled.invoke(node))) {
                        recordMarker(snap, fromDesc, node, box, desc);
                        recordMarker(snap, fromText, node, box, text);
                        if (fromText == Marker.SLIDER_LABEL) {
                            labelBoxes.add(box);
                            labelLevels.add(text.replace('\u00a0', ' ').replace("extra-high", "extra high"));
                            if ("xhigh".equals(parseLevel(text)) && Boolean.TRUE.equals(reflection.clickable.invoke(node))) {
                                snap.multipleXhighChoices |= snap.sliderXhighNode != null;
                                snap.sliderXhighNode = node;
                                snap.sliderXhighBox = box;
                            }
                        }
                    } else if (fromDesc == Marker.EFFORT && PRO_LABEL.matcher(desc).find()) {
                        snap.sawPro = true;
                    }
                }
            }
            int childCount = (Integer) reflection.count.invoke(node);
            for (int i = 0; i < childCount; i++) {
                if (!snap.complete || scanStopped(snap, stopped)) break;
                if (scanVeto(snap, mode)) {
                    snap.complete = false;
                    break;
                }
                Object child = reflection.child.invoke(node, i);
                if (child == null) continue;
                walkNode(child, snap, labelBoxes, labelLevels, depth + 1, mode, screenW, screenH, stopped);
            }
        }

        private enum Marker { NONE, EFFORT, START, NEW_CHAT, SLIDER, CLOSE, END, VOICE, OLD_CHAT,
            CONFIG, REASONING_EFFORT, DONE, SLIDER_LABEL }

        private static String normalizedLabel(Object label) {
            return label == null ? "" : label.toString().trim().toLowerCase(Locale.ROOT);
        }

        private static Marker descMarker(String desc) {
            switch (desc) {
                case "": return Marker.NONE;
                case "开始语音对话": case "start voice": case "start voice conversation":
                case "start voice mode": return Marker.START;
                case "新聊天": case "新建聊天": case "new chat": return Marker.NEW_CHAT;
                case "关闭": case "close": return Marker.CLOSE;
                case "结束": case "end": case "结束语音": case "结束语音对话":
                case "end voice": case "end voice mode": case "end voice conversation": return Marker.END;
                case "关闭麦克风": case "开启麦克风": case "语音设置": case "切换专注模式":
                case "mute microphone": case "unmute microphone": case "voice settings":
                case "switch to focus mode": return Marker.VOICE;
                case "编辑菜单": case "edit menu": case "朗读": case "read aloud":
                case "分享": case "share": return Marker.OLD_CHAT;
                default:
                    if (desc.startsWith("调整智能级别") || desc.startsWith("adjust intelligence")) return Marker.SLIDER;
                    return isNormalizedEffortDesc(desc) ? Marker.EFFORT : Marker.NONE;
            }
        }

        private static Marker textMarker(String text) {
            switch (text) {
                case "配置": case "configuration": case "configure": return Marker.CONFIG;
                case "推理强度": case "reasoning effort": return Marker.REASONING_EFFORT;
                case "完成": case "done": return Marker.DONE;
                default: return isSliderLabelText(text) ? Marker.SLIDER_LABEL : Marker.NONE;
            }
        }

        private static void recordMarker(UiSnapshot snap, Marker marker, Object node, Box box, String label) {
            switch (marker) {
                case EFFORT:
                    String level = parseEffortButtonLevel(label);
                    if (snap.effortNode != null && !snap.effortLevel.equals(level)) snap.conflictingEffort = true;
                    snap.sawPro |= "pro".equals(level);
                    if (!"pro".equals(snap.effortLevel)) {
                        snap.effortBtn = box;
                        snap.effortNode = node;
                        snap.effortLevel = level;
                        snap.legacyEffort = label.startsWith("调整强度") || label.startsWith("adjust effort");
                    }
                    break;
                case START:
                    if (snap.startNode != null && snap.startNode != node) snap.complete = false;
                    snap.startBtn = box; snap.startNode = node; break;
                case NEW_CHAT:
                    if (snap.newChatNode != null && snap.newChatNode != node) snap.complete = false;
                    snap.newChatBtn = box; snap.newChatNode = node; snap.inExistingChat = true; break;
                case SLIDER: snap.sliderBar = box; break;
                case CLOSE: snap.closeBtn = box; snap.closeNode = node; break;
                case END:
                    boolean specific = label.contains("voice") || label.contains("语音");
                    if (snap.endBtn == null || (specific && !snap.voiceEnd)) {
                        snap.endBtn = box; snap.endNode = node; snap.voiceEnd = specific;
                    } else if (specific == snap.voiceEnd && node != snap.endNode) snap.complete = false;
                    break;
                case VOICE: snap.hasVoiceMarker = true; break;
                case OLD_CHAT: snap.inExistingChat = true; break;
                case CONFIG: snap.hasConfigTitle = true; break;
                case REASONING_EFFORT: snap.hasReasoningEffortLabel = true; break;
                case DONE: snap.doneBtn = box; snap.doneNode = node; break;
                default: break;
            }
        }

        boolean clickAncestor(Object node, int screenWidth, int screenHeight) throws Exception {
            readBounds(node);
            return Boolean.TRUE.equals(clickAncestor(node, boundsBox(), screenWidth, screenHeight, () -> true, () -> true));
        }

        private Boolean clickAncestor(Object node, Box original, int screenWidth, int screenHeight,
                                      BooleanSupplier allowed, BooleanSupplier sameWindow) throws Exception {
            int win = (Integer) reflection.nodeWindowId.invoke(node);
            for (int level = 1; level <= 5; level++) {
                if (!allowed.getAsBoolean()) return null;
                node = reflection.parent.invoke(node);
                if (node == null || (Integer) reflection.nodeWindowId.invoke(node) != win || !chatGptRoot(node)) return null;
                if (!Boolean.TRUE.equals(reflection.clickable.invoke(node))
                        || !Boolean.TRUE.equals(reflection.enabled.invoke(node))
                        || !Boolean.TRUE.equals(reflection.visible.invoke(node))) continue;
                readBounds(node);
                Box box = boundsBox();
                if (box.valid() && box.contains(original) && box.width() <= Math.min(screenWidth * 0.8, original.width() * 3)
                        && box.height() <= Math.min(screenHeight * 0.8, original.height() * 3)
                        && box.cx() >= 0 && box.cx() < screenWidth && box.cy() >= 0 && box.cy() < screenHeight) {
                    if (!allowed.getAsBoolean() || !sameWindow.getAsBoolean()) return null;
                    try { return Boolean.TRUE.equals(reflection.action.invoke(node, ACTION_CLICK)); }
                    catch (ReflectiveOperationException e) { return false; }
                }
            }
            return null;
        }

        private void readBounds(Object node) throws Exception {
            if (reusableRect == null) reusableRect = reflection.rect.newInstance();
            reflection.bounds.invoke(node, reusableRect);
        }

        private Box boundsBox() throws IllegalAccessException {
            Object r = reusableRect;
            return new Box(reflection.left.getInt(r), reflection.top.getInt(r),
                    reflection.right.getInt(r), reflection.bottom.getInt(r));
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

    private static final Pattern EFFORT_FIELD = Pattern.compile("(?:强度|(?<![a-z])(?:effort|strength))\\s*[:：]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WORK_EFFORT = Pattern.compile(
            "^\\s*(?:模型|model)\\s*[:：]\\s*gpt-6\\.2 sol\\s*[,，]\\s*(?:强度|effort|strength)\\s*[:：]\\s*(.+?)\\s*[.。]?\\s*$",
            Pattern.CASE_INSENSITIVE);

    static boolean isEffortButtonDesc(String desc) {
        return desc != null && isNormalizedEffortDesc(desc.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean isNormalizedEffortDesc(String low) {
        return low.startsWith("调整强度") || low.startsWith("adjust effort") || low.startsWith("effort")
                || ((low.indexOf(':') >= 0 || low.indexOf('：') >= 0) && EFFORT_FIELD.matcher(low).find());
    }

    static String parseEffortButtonLevel(String desc) {
        if (desc == null) return "unknown";
        if (PRO_LABEL.matcher(desc).find()) return "pro";
        Matcher work = WORK_EFFORT.matcher(desc);
        if (work.matches()) {
            String value = work.group(1).trim();
            return isSliderLabelText(value) ? parseLevel(value) : "unknown";
        }
        String legacy = desc.toLowerCase(Locale.ROOT).trim().replaceFirst(
                "^(?:调整强度|adjust effort|effort)[.。:：]\\s*(?:已选择|selected\\s+)?\\s*", "")
                .replaceFirst("[.。]$", "");
        return isSliderLabelText(legacy) ? parseLevel(legacy) : "unknown";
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

    private static final Pattern PRO_LABEL = Pattern.compile("(?<![a-z])pro(?![a-z])", Pattern.CASE_INSENSITIVE);
    private static final Pattern SLIDER_LABEL = Pattern.compile(
            "^([0-9]+(\\.[0-9]+)?\\s*)?(极高|pro|即时|低|中|高|instant|low|medium|standard|high|extra[ -]+high|xhigh)$");

    static boolean isSliderLabelText(String s) {
        if (s == null || s.isEmpty() || s.length() > 28) return false;
        String clean = s.replace('\u00a0', ' ').trim().toLowerCase(Locale.ROOT);
        return SLIDER_LABEL.matcher(clean).matches();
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
    private static volatile Method sPmSetPowerModeChecked;
    private static volatile Method sPmSetPowerBoost;
    private static volatile Method sAmForceStop;
    private static volatile Method sAmGetServices;
    private static volatile Method sAtmStartActivityAsUser;
    private static volatile Method sAtmGetTasks;
    private static volatile Method sVisShowSession;
    private static volatile Method sVisGetActiveService;
    private static volatile Method sRoleGetHolders;
    private static volatile Method sWmIsKeyguardLocked;
    private static volatile Method sDmgGetDisplayInfo;
    private static volatile Field sDisplayInfoState;
    private static volatile int[] sCachedHalfSpec;

    private static Object getDisplayManagerGlobal() throws Exception {
        if (sCachedDmg != null) return sCachedDmg;
        Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
        sCachedDmg = dmgCls.getMethod("getInstance").invoke(null);
        sDmgGetDisplayInfo = dmgCls.getMethod("getDisplayInfo", int.class);
        return sCachedDmg;
    }

    private static int displayState(int displayId) throws Exception {
        Object global = getDisplayManagerGlobal();
        Object info = sDmgGetDisplayInfo.invoke(global, displayId);
        if (sDisplayInfoState == null) sDisplayInfoState = info.getClass().getField("state");
        return sDisplayInfoState.getInt(info);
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
        try { sPmSetPowerModeChecked = pm.getClass().getMethod("setPowerModeChecked", int.class, boolean.class); } catch (Throwable ignored) {}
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
        try { sAtmGetTasks = atm.getClass().getMethod("getTasks", int.class, boolean.class, boolean.class, int.class); }
        catch (ReflectiveOperationException ignored) {}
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
            // Earlier first retries, preserving the original 1.2 s recovery window.
            ops.sleepQuietly(attempt == 0 ? 40 : attempt == 1 ? 80 : 180);
            if (ops.shouldStop()) return false;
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
        private static boolean sInteractionAttempted;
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
                if (sPmSetPowerModeChecked != null || sPmSetPowerMode != null) {
                    // An enable call can throw after the mode has changed.
                    sLaunchAttempted = true;
                    setMode(pm, POWER_MODE_LAUNCH, true);
                    sFixedPerformanceAttempted = true;
                    setMode(pm, POWER_MODE_FIXED_PERFORMANCE, true);
                }
                if (sPmSetPowerBoost != null) {
                    sInteractionAttempted = true;
                    setInteraction(pm, (int) Math.min(maxHoldMs, PERF_BOOST_MAX_MS));
                }
                try {
                    sGuard = sBoostTimer.schedule(() -> release(gen), maxHoldMs, TimeUnit.MILLISECONDS);
                    return gen;
                } catch (Throwable ignored) {
                    release(gen);
                    return 0;
                }
            }
        }

        static boolean release(long gen) {
            if (gen <= 0) return true;
            synchronized (LOCK) {
                return gen != sCurrentGen || forceReleaseLocked();
            }
        }

        static boolean forceReleaseAll() {
            synchronized (LOCK) {
                sCurrentGen++;
                return forceReleaseLocked();
            }
        }

        private static boolean setMode(Object power, int mode, boolean enabled) {
            try {
                Method method = sPmSetPowerModeChecked != null ? sPmSetPowerModeChecked : sPmSetPowerMode;
                Object result = method.invoke(power, mode, enabled);
                // 关闭模式时，系统若因模式已自动过期而返回 false（无异常），不应视为释放失败
                if (!enabled) return true;
                return !Boolean.FALSE.equals(result);
            } catch (Exception e) { return false; }
        }

        private static void setInteraction(Object power, int durationMs) {
            try { sPmSetPowerBoost.invoke(power, POWER_BOOST_INTERACTION, durationMs); }
            catch (Throwable ignored) {}
        }

        private static boolean forceReleaseLocked() {
            if (sGuard != null) {
                sGuard.cancel(false);
                sGuard = null;
            }
            if (sInteractionAttempted) {
                sInteractionAttempted = false;
                setInteraction(sPower, -1); // A negative duration cancels the timed hint.
            }
            if (sFixedPerformanceAttempted) sFixedPerformanceAttempted = !setMode(sPower, POWER_MODE_FIXED_PERFORMANCE, false);
            if (sLaunchAttempted) sLaunchAttempted = !setMode(sPower, POWER_MODE_LAUNCH, false);
            boolean released = !sFixedPerformanceAttempted && !sLaunchAttempted;
            if (released) sPower = null;
            return released;
        }
    }

    private static boolean forceStopPackageFast(String pkg, BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) return false;
        try {
            Object am = getIActivityManager();
            if (sAmForceStop != null && !stopped.getAsBoolean()) {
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
                .invoke(null, w, h, 1, 3);
    }

    private static Object getSurface(Object ir) throws Exception {
        return ir.getClass().getMethod("getSurface").invoke(ir);
    }

    private static boolean closeImageReader(Object ir) {
        if (ir == null) return true;
        try { ir.getClass().getMethod("close").invoke(ir); return true; }
        catch (Exception e) { log("IMAGE_READER_CLOSE_FAILED: " + e); return false; }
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

    private static boolean releaseVirtualDisplay(Object idm, Object cb) {
        if (idm == null || cb == null) return true;
        try {
            idm.getClass().getMethod("releaseVirtualDisplay",
                    Class.forName("android.hardware.display.IVirtualDisplayCallback")).invoke(idm, cb);
            return true;
        } catch (Exception e) { log("DISPLAY_RELEASE_FAILED: " + e); return false; }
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

    private static boolean releasePartialWakeLock(Object pm, Object token) {
        if (pm == null || token == null) return true;
        try {
            pm.getClass().getMethod("releaseWakeLock", Class.forName("android.os.IBinder"), int.class)
                    .invoke(pm, token, 0);
            return true;
        } catch (Exception e) { log("WAKELOCK_RELEASE_FAILED: " + e); return false; }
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

    private static final class RunningServiceFields {
        static final Class<?> TYPE = type();
        static final Field COMPONENT = field("service"), UID = field("uid"), PID = field("pid"),
                FOREGROUND = field("foreground"), STARTED = field("started"), RESTARTING = field("restarting"),
                ACTIVE_SINCE = field("activeSince");
        private static Class<?> type() {
            try { return Class.forName("android.app.ActivityManager$RunningServiceInfo"); }
            catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
        }
        private static Field field(String name) {
            try { return TYPE.getField(name); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
    }

    static boolean voiceServiceComponent(String value) {
        return serviceComponent(value, VOICE_SERVICE);
    }

    private static boolean serviceComponent(String value, String service) {
        return (CHATGPT_PKG + "/" + service).equals(value)
                || ("ComponentInfo{" + CHATGPT_PKG + "/" + service + "}").equals(value);
    }

    private static VoiceService voiceService(BooleanSupplier stopped) {
        return voiceService(stopped, nowMillis() + 1500, true);
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline) {
        return voiceService(stopped, deadline, true);
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline, boolean verifyInactive) {
        return voiceService(stopped, deadline, verifyInactive, null);
    }

    static final class VoiceRun {
        final int pid;
        final long activeSince;
        VoiceRun(int pid, long activeSince) { this.pid = pid; this.activeSince = activeSince; }
        boolean sameRun(VoiceRun other) {
            return other != null && pid == other.pid && activeSince == other.activeSince;
        }
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline, boolean verifyInactive,
                                             Consumer<VoiceRun> activeRun) {
        return voiceService(stopped, deadline, verifyInactive, activeRun, VOICE_SERVICE);
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline, boolean verifyInactive,
                                             Consumer<VoiceRun> activeRun, String service) {
        if (stopped.getAsBoolean() || remainingMillis(deadline) == 0) return VoiceService.UNKNOWN;
        try {
            Object am = getIActivityManager();
            if (sAmGetServices != null) {
                Object list = sAmGetServices.invoke(am, MAX_RUNNING_SERVICES, 0);
                if (list instanceof List) {
                    List<?> items = (List<?>) list;
                    boolean matching = false;
                    for (Object item : items) {
                        if (item == null) continue;
                        Object cn = RunningServiceFields.COMPONENT.get(item);
                        if (!serviceComponent(String.valueOf(cn), service) || RunningServiceFields.UID.getInt(item) / 100000 != 0) continue;
                        matching = true;
                        int pid = RunningServiceFields.PID.getInt(item);
                        if (pid > 0 && RunningServiceFields.FOREGROUND.getBoolean(item)
                                && RunningServiceFields.STARTED.getBoolean(item)
                                && RunningServiceFields.RESTARTING.getLong(item) == 0) {
                            if (activeRun != null) activeRun.accept(new VoiceRun(pid, RunningServiceFields.ACTIVE_SINCE.getLong(item)));
                            return VoiceService.ACTIVE;
                        }
                    }
                    if (matching || items.size() >= MAX_RUNNING_SERVICES) return VoiceService.UNKNOWN;
                    if (!verifyInactive && !items.isEmpty()) {
                        return VoiceService.INACTIVE;
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (!verifyInactive) return VoiceService.UNKNOWN;
        CommandResult result = execOut(stopped, deadline, "dumpsys", "-t", "1", "activity", "services", CHATGPT_PKG);
        if (!result.ok() || result.output.contains("DUMP TIMEOUT") || result.output.contains("Permission Denial")
                || !result.output.contains("ACTIVITY MANAGER SERVICES")) return VoiceService.UNKNOWN;
        return result.output.contains(service) ? VoiceService.UNKNOWN : VoiceService.INACTIVE;
    }

    private static boolean isMainScreenUnlocked(BooleanSupplier stopped) {
        return isMainScreenUnlocked(stopped, nowMillis() + 2500);
    }

    private static boolean isMainScreenUnlocked(BooleanSupplier stopped, long deadline) {
        if (stopped.getAsBoolean() || remainingMillis(deadline) == 0) return false;
        boolean on;
        try {
            // android.view.Display.STATE_ON
            on = displayState(0) == 2;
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

    enum TapResult { NOT_SUBMITTED, SUBMITTED, UNKNOWN }

    interface VoiceUi {
        UiSnapshot snapshot();
        default UiSnapshot snapshot(ScanMode mode) { return snapshot(); }
        default UiSnapshot recheckHome() { return snapshot(ScanMode.HOME); }
        default VoiceService probeVoiceService() { return VoiceService.UNKNOWN; }
        boolean tap(int x, int y);
        default boolean tapNode(Object node, Box box) { return box != null && tap(box.cx(), box.cy()); }
        default boolean tapChoice(Object node, Box box) { return tapNode(node, box); }
        default TapResult startVoice(Object node, Box box) {
            return tapNode(node, box) ? TapResult.SUBMITTED : TapResult.UNKNOWN;
        }
        boolean stopped();
        long now();
        void pause(long milliseconds) throws InterruptedException;
        default long eventSeq() { return 0; }
        default void waitChange(long sinceSeq, long milliseconds) throws InterruptedException { pause(milliseconds); }
    }

    private static final class AndroidVoiceUi implements VoiceUi {
        final UiaSession uia;
        final int display;
        final int screenW, screenH;
        final BooleanSupplier stop;
        final long deadline;
        FreshDiag freshDiag;
        VoiceRun observedVoiceRun;
        long nextExpandedScan;

        AndroidVoiceUi(UiaSession uia, int display, int screenW, int screenH, BooleanSupplier stop, long deadline) {
            this.uia = uia;
            this.display = display;
            this.screenW = screenW;
            this.screenH = screenH;
            this.stop = stop;
            this.deadline = deadline;
            uia.targetDisplayId = display;
        }

        public UiSnapshot snapshot() { return snapshot(ScanMode.FULL); }
        public UiSnapshot snapshot(ScanMode mode) {
            UiSnapshot snap = uia.snapshot(display, mode, screenW, screenH, this::stopped, freshDiag);
            boolean missing;
            if (mode == ScanMode.DOT) {
                missing = !snap.canDialDot() && !snap.canHangupDot();
            } else if (mode == ScanMode.HOME) {
                missing = snap.startBtn == null && snap.newChatBtn == null && !snap.inVoice();
            } else {
                missing = snap.effortBtn == null && !snap.hasEffortControls() && !snap.showsPro();
            }
            if (snap.windowId >= 0 && missing && !stopped()) {
                if (nextExpandedScan == 0) nextExpandedScan = now() + 1500;
                if (now() >= nextExpandedScan) {
                    nextExpandedScan = now() + 1500;
                    return uia.expandedSnapshot(display, mode, screenW, screenH, this::stopped, freshDiag);
                }
            } else if (!missing) {
                nextExpandedScan = 0;
            }
            return snap;
        }
        public UiSnapshot recheckHome() {
            return uia.snapshot(display, ScanMode.HOME, screenW, screenH, this::stopped, freshDiag);
        }
        public VoiceService probeVoiceService() {
            observedVoiceRun = null;
            return voiceService(this::stopped, deadline, false, run -> observedVoiceRun = run);
        }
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
            return dispatchNode(node, box, false) == TapResult.SUBMITTED;
        }

        public boolean tapChoice(Object node, Box box) {
            return dispatchNode(node, box, true) == TapResult.SUBMITTED;
        }

        public TapResult startVoice(Object node, Box box) {
            return dispatchNode(node, box, false);
        }

        private TapResult dispatchNode(Object node, Box box, boolean exactAction) {
            synchronized (uia) {
                UiSnapshot origin = uia.lastSnapshot;
                if (node == null || box == null || origin == null || !origin.complete) return TapResult.NOT_SUBMITTED;
                long tapDeadline = Math.min(deadline, now() + 2500);
                BooleanSupplier allowed = () -> !stopped() && uia.stillCurrent(origin, display)
                        && (display > 0 || isMainScreenUnlocked(stop, tapDeadline));
                try {
                    if ((Integer) uia.reflection.nodeWindowId.invoke(node) != origin.windowId || !allowed.getAsBoolean()) {
                        return TapResult.NOT_SUBMITTED;
                    }
                    if (Boolean.TRUE.equals(uia.reflection.clickable.invoke(node))) {
                        if (stopped()) return TapResult.NOT_SUBMITTED;
                        try {
                            return Boolean.TRUE.equals(uia.reflection.action.invoke(node, ACTION_CLICK))
                                    ? TapResult.SUBMITTED : TapResult.UNKNOWN;
                        } catch (ReflectiveOperationException e) {
                            return TapResult.UNKNOWN;
                        }
                    }
                    if (exactAction) return TapResult.NOT_SUBMITTED;
                    int width = screenW, height = screenH;
                    if (width <= 0 || height <= 0) {
                        Object info = sDmgGetDisplayInfo.invoke(getDisplayManagerGlobal(), display);
                        width = info.getClass().getField("logicalWidth").getInt(info);
                        height = info.getClass().getField("logicalHeight").getInt(info);
                    }
                    Boolean ancestor = uia.clickAncestor(node, box, width, height,
                            () -> !stopped() && uia.stillCurrent(origin, display), allowed);
                    if (ancestor != null) return ancestor ? TapResult.SUBMITTED : TapResult.UNKNOWN;
                    if (box.cx() < 0 || box.cx() >= width || box.cy() < 0 || box.cy() >= height || !allowed.getAsBoolean()) {
                        return TapResult.NOT_SUBMITTED;
                    }
                    return injectTap(display, box.cx(), box.cy(), allowed, tapDeadline) ? TapResult.SUBMITTED : TapResult.UNKNOWN;
                } catch (Exception e) { return TapResult.NOT_SUBMITTED; }
            }
        }
    }

    static boolean closeSlider(VoiceUi ui, UiSnapshot snap) {
        return snap.complete && snap.closeBtn != null && ui.tapNode(snap.closeNode, snap.closeBtn);
    }

    enum EffortResult { XHIGH, NOT_CONFIRMED, UNSAFE }

    private static boolean confirmedXhigh(UiSnapshot snap) {
        return snap.complete && snap.sliderBar == null && !snap.hasConfigTitle && !snap.hasReasoningEffortLabel
                && "xhigh".equals(snap.effortLevel) && !snap.showsPro() && !snap.conflictingEffort
                && snap.startBtn == null && !snap.inExistingChat;
    }

    static EffortResult ensureVoiceEffortXhigh(VoiceUi ui, long timeoutMs) throws InterruptedException {
        return ensureVoiceEffortXhigh(ui, timeoutMs, null);
    }

    static EffortResult ensureVoiceEffortXhigh(VoiceUi ui, long timeoutMs, UiSnapshot initialSnap) throws InterruptedException {
        return adjustVoiceEffort(ui, timeoutMs, initialSnap);
    }

    private static EffortResult adjustVoiceEffort(VoiceUi ui, long timeoutMs, UiSnapshot initialSnap)
            throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        UiSnapshot snap = initialSnap == null ? ui.snapshot() : initialSnap;
        boolean openedPanel = false, selected = false, closedPanel = false;
        while (!ui.stopped() && ui.now() < deadline) {
            long seqBefore = snap.contentSequence > 0 ? snap.contentSequence : ui.eventSeq();
            if (snap.showsPro()) {
                if (snap.hasEffortConfigPanel()) closeEffortConfig(ui, snap);
                else if (snap.sliderBar != null) closeSlider(ui, snap);
                log("EFFORT_PRO_UNCONFIRMED");
                return EffortResult.UNSAFE;
            }
            if (confirmedXhigh(snap) && (initialSnap == null || snap.windowId == initialSnap.windowId)) {
                log("EFFORT_CONFIRMED_XHIGH");
                return EffortResult.XHIGH;
            }
            if (snap.complete) {
                if (initialSnap != null && snap.windowId != initialSnap.windowId) break;
                if (snap.hasEffortConfigPanel() || snap.sliderBar != null) {
                    if (closedPanel) break;
                    seqBefore = ui.eventSeq();
                    if (!selected && knownLegacyXhighChoice(snap)) {
                        selected = true;
                        ui.tapChoice(snap.sliderXhighNode, snap.sliderXhighBox);
                    } else {
                        closedPanel = true;
                        if (snap.hasEffortConfigPanel()) closeEffortConfig(ui, snap);
                        else closeSlider(ui, snap);
                    }
                } else if (snap.effortBtn != null) {
                    if (openedPanel || closedPanel || !snap.legacyEffort || !"lower".equals(snap.effortLevel)) break;
                    openedPanel = true;
                    seqBefore = ui.eventSeq();
                    ui.tapNode(snap.effortNode, snap.effortBtn);
                    ui.pause(160);
                }
            }
            ui.waitChange(seqBefore, 80);
            if (ui.stopped() || ui.now() >= deadline) break;
            snap = ui.snapshot();
        }
        log("EFFORT_XHIGH_UNCONFIRMED");
        return EffortResult.NOT_CONFIRMED;
    }

    private static boolean knownLegacyXhighChoice(UiSnapshot snap) {
        return snap.sliderBar != null && snap.sliderXhighNode != null && !snap.multipleXhighChoices
                && "lower".equals(snap.sliderLabelLevel) && !snap.hasConfigTitle && !snap.hasReasoningEffortLabel
                && snap.sliderBar.contains(snap.sliderXhighBox);
    }

    private static void closeEffortConfig(VoiceUi ui, UiSnapshot snap) {
        if (!snap.complete) return;
        boolean closeDispatched = snap.doneBtn != null ? ui.tapNode(snap.doneNode, snap.doneBtn)
                : snap.closeBtn != null && ui.tapNode(snap.closeNode, snap.closeBtn);
        log("EFFORT_CONFIG_PANEL: closeDispatched=" + closeDispatched);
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
            // NEW_TASK | MULTIPLE_TASK | EXCLUDE_FROM_RECENTS | NO_ANIMATION: 隔离主屏任务且不堆积最近任务卡片。
            intentCls.getMethod("addFlags", int.class).invoke(intent, display > 0 ? 0x18810000 : 0x10000000);
            Object bundle = null;
            if (display > 0) {
                Class<?> aoCls = Class.forName("android.app.ActivityOptions");
                Object ao = aoCls.getMethod("makeBasic").invoke(null);
                aoCls.getMethod("setLaunchDisplayId", int.class).invoke(ao, display);
                bundle = aoCls.getMethod("toBundle").invoke(ao);
            }
            int rc = (Integer) sAtmStartActivityAsUser.invoke(atm, null, "com.android.shell", null,
                    intent, null, null, null, 0, 0, null, bundle, 0);
            return display > 0 ? rc == 0 : rc >= 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean startChatGpt(int display, String url, BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) return false;
        if (display > 0) return startActivityDirect(display, CHATGPT_PKG,
                NEW_CHAT_URL.equals(url) ? CHATGPT_PKG + ".MainActivity" : null,
                NEW_CHAT_URL.equals(url) ? null : url);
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

    private static List<Integer> taskIds(int display, boolean onlyChatGpt) throws Exception {
        Object atm = getIActivityTaskManager();
        if (sAtmGetTasks == null) throw new IllegalStateException("Task inspection unavailable");
        List<?> tasks = (List<?>) sAtmGetTasks.invoke(atm, 128, false, false, display);
        if (tasks == null || tasks.size() >= 128) throw new IllegalStateException("Task inspection incomplete");
        List<Integer> ids = new ArrayList<>();
        for (Object task : tasks) {
            Class<?> type = task.getClass();
            if (display >= 0 && type.getField("displayId").getInt(task) != display) continue;
            if (onlyChatGpt && (!chatGptComponent(type.getField("baseActivity").get(task))
                    || !chatGptComponent(type.getField("topActivity").get(task)))) continue;
            ids.add(type.getField("taskId").getInt(task));
        }
        return ids;
    }

    private static boolean chatGptComponent(Object component) throws ReflectiveOperationException {
        return component != null && CHATGPT_PKG.equals(component.getClass().getMethod("getPackageName").invoke(component));
    }

    static int freshTaskId(List<Integer> previous, List<Integer> target) {
        return target.size() == 1 && !previous.contains(target.get(0)) ? target.get(0) : -1;
    }

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice) throws InterruptedException {
        return enterFreshChatVoice(ui, timeoutMs, startingVoice, null, null);
    }

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice,
                                       BooleanSupplier beforeTapStart, long[] stepTimesOut) throws InterruptedException {
        return enterFreshChatVoice(ui, timeoutMs, startingVoice, beforeTapStart, stepTimesOut, null);
    }

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice,
                                       BooleanSupplier beforeTapStart, long[] stepTimesOut,
                                       FreshDiag diag) throws InterruptedException {
        return enterFreshChatVoice(ui, timeoutMs, startingVoice, beforeTapStart, stepTimesOut, diag, null);
    }

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice,
                                       BooleanSupplier beforeTapStart, long[] stepTimesOut,
                                       FreshDiag diag, UiSnapshot[] lastVoiceSnapOut) throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        boolean tapAttempted = false;
        boolean ownsVoice = false;
        UiSnapshot submittedFrom = null;
        boolean sawHome = false;
        long retryAt = 0;
        long voiceSince = -1;
        UiSnapshot lastVoice = null;
        UiSnapshot snap = new UiSnapshot();
        long observeUntil = deadline;
        while (!ui.stopped() && ui.now() < observeUntil) {
            long seqBefore = ui.eventSeq();
            if (tapAttempted) {
                VoiceService service = ui.probeVoiceService();
                if (service == VoiceService.ACTIVE && diag != null && diag.tVoiceSvc == -1) {
                    diag.tVoiceSvc = ui.now() - diag.t0;
                }
            }
            long scanStart = ui.now();
            snap = ui.snapshot(tapAttempted ? ScanMode.VOICE : ScanMode.HOME);
            long now = ui.now();
            long scanTime = now - scanStart;
            if (ui.stopped()) break;
            if (tapAttempted) {
                // A voice control on the launched display can prove a tap whose dispatch returned false.
                boolean pro = snap.showsPro();
                if (pro && diag != null) diag.sawPro = true;
                if (pro && !snap.complete) {
                    snap = ui.snapshot(ScanMode.FULL);
                    if (ui.stopped()) break;
                    now = ui.now();
                }
                boolean sameDisplayWindow = submittedFrom.windowId == snap.windowId;
                if (sameDisplayWindow && snap.complete && snap.startBtn == null && !snap.inExistingChat
                        && (snap.voiceEnd || snap.hasVoiceMarker || snap.hasEffortControls())) {
                    if (lastVoiceSnapOut != null) lastVoiceSnapOut[0] = snap;
                    if (!ownsVoice) {
                        startingVoice.run();
                        ownsVoice = true;
                    }
                    if (voiceSince < 0 && now < deadline) {
                        voiceSince = now;
                        observeUntil = Math.max(deadline, now + FRESH_VOICE_WITHOUT_EFFORT_MS + 80);
                    }
                    lastVoice = snap;
                } else {
                    voiceSince = -1;
                    lastVoice = null;
                }
                if (pro) break;
                if (voiceSince >= 0 && lastVoice != null
                        && (lastVoice.hasEffortControls() || now - voiceSince >= FRESH_VOICE_WITHOUT_EFFORT_MS)) {
                    if (stepTimesOut != null && stepTimesOut.length >= 3 && stepTimesOut[2] == 0) stepTimesOut[2] = now;
                    if (lastVoiceSnapOut != null) lastVoiceSnapOut[0] = lastVoice;
                    if (!lastVoice.hasEffortControls()) log("FRESH_VOICE_WITHOUT_EFFORT: voice UI observed");
                    return true;
                }
            } else if (snap.newChatBtn != null) {
                if (snap.complete && !snap.inVoice() && now < deadline && now >= retryAt) {
                    ui.tapNode(snap.newChatNode, snap.newChatBtn);
                    retryAt = ui.now() + 500;
                    if (diag != null) {
                        if (diag.newChatTaps == 0) diag.firstNewChatTap = now - diag.t0;
                        diag.newChatTaps++;
                    }
                    if (scanTime > 80) ui.pause(80);
                    else ui.waitChange(seqBefore, 80);
                    continue;
                }
            } else if (cleanHome(snap)) {
                UiSnapshot firstHome = snap;
                long homeSince = now;
                sawHome = true;
                if (stepTimesOut != null && stepTimesOut.length >= 1 && stepTimesOut[0] == 0) stepTimesOut[0] = homeSince;
                long readyAt = homeSince + FRESH_HOME_STABLE_MS;
                ui.pause(Math.min(readyAt, deadline) - homeSince);
                if (ui.stopped() || ui.now() >= deadline) break;
                if (beforeTapStart != null && !beforeTapStart.getAsBoolean()) {
                    log("FRESH_BREENO_STOP_FAILED");
                    break;
                }
                if (ui.stopped() || ui.now() >= deadline) break;
                long recheckStart = ui.now();
                snap = ui.recheckHome();
                if (ui.stopped() || ui.now() >= deadline) break;
                if (!cleanHome(snap) || !firstHome.sameWindow(snap)) {
                    if (ui.now() - recheckStart > 80) ui.pause(80);
                    continue;
                }

                VoiceService serviceBeforeTap = ui.probeVoiceService();
                if (ui.stopped() || ui.now() >= deadline) break;
                if (serviceBeforeTap != VoiceService.INACTIVE) {
                    log("FRESH_VOICE_BASELINE=" + serviceBeforeTap);
                    break;
                }
                long tapSeq = ui.eventSeq();
                long tapStarted = ui.now();
                TapResult tapResult = ui.startVoice(snap.startNode, snap.startBtn);
                if (tapResult == TapResult.NOT_SUBMITTED) continue;
                tapAttempted = true;
                submittedFrom = snap;
                if (diag != null) diag.tapAttempted = true;
                if (stepTimesOut != null && stepTimesOut.length >= 2) stepTimesOut[1] = tapStarted;
                if (diag != null) {
                    diag.tapDone = ui.now() - diag.t0;
                    diag.tapDispatched = tapResult == TapResult.SUBMITTED;
                }
                ui.waitChange(tapSeq, 60);
                continue;
            }
            if (tapAttempted && voiceSince >= 0) ui.waitChange(seqBefore, 120);
            else if (scanTime > 120) ui.pause(40);
            else ui.waitChange(seqBefore, 35);
        }
        log("FRESH_VOICE_UNCONFIRMED: sawHome=" + sawHome + " tapAttempted=" + tapAttempted
                + " startBtn=" + (snap.startBtn != null) + " endBtn=" + (snap.endBtn != null)
                + " effortBtn=" + (snap.effortBtn != null) + " sliderBar=" + (snap.sliderBar != null)
                + " inVoice=" + snap.inVoice() + " inExistingChat=" + snap.inExistingChat
                + " stopped=" + ui.stopped());
        return false;
    }

    private static boolean cleanHome(UiSnapshot snap) {
        return snap.complete && snap.startBtn != null && snap.newChatBtn == null
                && !snap.inExistingChat && !snap.inVoice() && !snap.hasConfigTitle && !snap.hasReasoningEffortLabel;
    }

    private static int runMainDisplayFlow(boolean appMode) {
        return runMainDisplayFlow(appMode, () -> sStopRequested, true, 0);
    }

    private static boolean awaitHandoff(long deadline, BooleanSupplier stopped) {
        if (deadline <= 0) return !stopped.getAsBoolean();
        while (!stopped.getAsBoolean()) {
            long left = remainingMillis(deadline);
            if (left == 0) return true;
            try { Thread.sleep(Math.min(left, 40)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    private static int runMainDisplayFlow(boolean appMode, BooleanSupplier externalStop, boolean installHook, long micReadyAt) {
        AtomicBoolean finishing = new AtomicBoolean();
        BooleanSupplier stopped = () -> sStopRequested || finishing.get() || externalStop.getAsBoolean();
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
        Thread uiaThread = null;
        try {
            if (!isMainScreenUnlocked(stopped)) {
                log("MAIN_LOCKED_FALLBACK_VOICE");
                if (!awaitHandoff(micReadyAt, stopped)) return 1;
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
            uiaThread = new Thread(uiaTask, "b2c-main-uia-connect");
            uiaThread.setDaemon(true);
            uiaThread.start();
            if (!appMode && !awaitHandoff(micReadyAt, stopped)) return 1;
            if (!startChatGpt(0, appMode ? NEW_CHAT_URL : VOICE_URL, stopped)) return 1;
            UiaSession automation = uiaTask.get();
            AndroidVoiceUi ui = new AndroidVoiceUi(automation, 0, 0, 0, stopped, Long.MAX_VALUE);
            UiSnapshot[] lastVoice = new UiSnapshot[1];
            FreshDiag diag = new FreshDiag(nowMillis());
            boolean fresh = !appMode || enterFreshChatVoice(ui, 8000, () -> {},
                    () -> awaitHandoff(micReadyAt, stopped) && isMainScreenUnlocked(stopped), null, diag, lastVoice);
            VoiceRun ownedRun = ui.observedVoiceRun;
            EffortResult effort = fresh ? ensureVoiceEffortXhigh(ui, appMode ? 8000 : 10000, lastVoice[0])
                    : diag.sawPro ? EffortResult.UNSAFE : EffortResult.NOT_CONFIRMED;
            if (effort == EffortResult.UNSAFE && appMode && lastVoice[0] != null && !stopped.getAsBoolean()
                    && isMainScreenUnlocked(stopped) && ownedRun != null && ui.probeVoiceService() == VoiceService.ACTIVE
                    && ownedRun.sameRun(ui.observedVoiceRun)) {
                automation.tapLiveEnd(0, lastVoice[0].windowId, nowMillis() + 1200);
            }
            return effort == EffortResult.XHIGH ? 0 : 1;
        } catch (Exception e) {
            log("MAIN_FLOW_ERROR: " + e);
            return 1;
        } finally {
            finishing.set(true);
            if (uiaThread != null) joinUiaConnect(uiaThread);
            try { cleanup.run(); } finally { finished.countDown(); }
        }
    }

    static boolean confirmHangup(Supplier<VoiceService> service, BooleanSupplier tapEnd,
                                 BooleanSupplier expired, long deadline) throws InterruptedException {
        boolean dispatched = false;
        long nextTap = 0;
        while (!expired.getAsBoolean()) {
            if (service.get() == VoiceService.INACTIVE) return !expired.getAsBoolean();
            if (expired.getAsBoolean()) break;
            if (!dispatched && nowMillis() >= nextTap) {
                dispatched = tapEnd.getAsBoolean();
                nextTap = nowMillis() + 200;
            }
            long pause = Math.min(150, remainingMillis(deadline));
            if (pause > 0) Thread.sleep(pause);
        }
        return false;
    }

    static String exitReason(String reason, boolean stopped, boolean signal) {
        if ("HANDOFF_TO_MAIN_DISPLAY".equals(reason) || "DOT_SESSION_REPLACED".equals(reason)
                || "HANGUP_UNCONFIRMED".equals(reason)) return reason;
        if (stopped && !signal) return "STOP_REQUESTED";
        return reason;
    }

    static String hangupReason(String reason, boolean confirmed) {
        return confirmed ? reason : "HANGUP_UNCONFIRMED";
    }

    private static final class VscreenSession {
        final File stateFile, stopMarker;
        final int pid;
        final long startedMs, startedBootSec;
        final long generation;
        final BooleanSupplier stateWriteAllowed;
        final Object stateWriteLock;
        final AtomicBoolean stopRequested = new AtomicBoolean();
        final AtomicLong stopMarkerCheckAfter = new AtomicLong();
        final AtomicBoolean cleanupStarted = new AtomicBoolean();
        final AtomicBoolean abandonUia = new AtomicBoolean();
        final CountDownLatch finished = new CountDownLatch(1);
        final CountDownLatch launchFinished = new CountDownLatch(1);
        final CountDownLatch firstFrame = new CountDownLatch(1);
        Object dm, callback, power, wakeLock, reader, imageThread;
        long boostGen;
        UiaSession uia;
        int display = -1;
        int width, height;
        volatile String state = "STARTING";
        int ownedWindow = -1;
        int launchedTask = -1;
        VoiceRun ownedVoiceRun;
        String serviceName = VOICE_SERVICE;
        boolean voiceAttempted;
        volatile boolean resourcesReleased;
        volatile boolean launchSucceeded;
        volatile boolean monitorStopMarker;
        volatile long firstFrameNanos;
        volatile String reason = "ERROR";

        VscreenSession(String statePath, String stopPath) throws Exception {
            this(statePath, stopPath, 0, () -> true, new Object());
        }

        VscreenSession(String statePath, String stopPath, long generation, BooleanSupplier stateWriteAllowed,
                       Object stateWriteLock) throws Exception {
            stateFile = new File(statePath).getAbsoluteFile();
            stopMarker = new File(stopPath);
            this.generation = generation;
            this.stateWriteAllowed = stateWriteAllowed == null ? () -> true : stateWriteAllowed;
            this.stateWriteLock = stateWriteLock;
            pid = (Integer) Class.forName("android.os.Process").getMethod("myPid").invoke(null);
            startedMs = nowMillis();
            startedBootSec = (Long) Class.forName("android.os.SystemClock").getMethod("elapsedRealtime").invoke(null) / 1000;
        }

        synchronized void attachResources(Object pm, Object wl, long bg) {
            if (pm != null) this.power = pm;
            if (wl != null) this.wakeLock = wl;
            if (bg > 0) this.boostGen = bg;
        }

        void requestStop() {
            stopRequested.set(true);
        }

        boolean isDone() {
            return finished.getCount() == 0;
        }

        boolean inGracePeriod() {
            return "STARTING".equals(state)
                    && (!launchSucceeded || "INITIALIZING".equals(reason) || nowMillis() - startedMs < 12_000L);
        }

        boolean stopped() {
            if (sStopRequested || stopRequested.get()) return true;
            if (!monitorStopMarker) return false;
            long now = nowMillis();
            long checkAfter = stopMarkerCheckAfter.get();
            if (now < checkAfter || !stopMarkerCheckAfter.compareAndSet(checkAfter, now + 150)) return false;
            try {
                String expected = generation == 0 ? Integer.toString(pid) : pid + ":" + display + ":" + startedBootSec;
                if (stopMarker.exists() && new String(Files.readAllBytes(stopMarker.toPath()), StandardCharsets.UTF_8)
                        .trim().equals(expected)) requestStop();
            } catch (IOException ignored) {}
            return sStopRequested || stopRequested.get();
        }

        void publish(String nextState) throws IOException {
            state = nextState;
            synchronized (stateWriteLock) {
                if (!stateWriteAllowed.getAsBoolean()) return;
                File temporary = new File(stateFile + ".tmp." + pid + "." + generation + "." + Thread.currentThread().getId());
                String contents = "STATE=" + nextState + "\nPID=" + pid + "\nDISPLAY=" + Math.max(display, 0)
                        + "\nSTARTED=" + startedBootSec + "\nREASON=" + reason + "\n";
                Files.write(temporary.toPath(), contents.getBytes(StandardCharsets.UTF_8));
                Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            }
        }

        synchronized void open(int w, int h, int dpi, FreshDiag diag) throws Exception {
            if (stopped()) return;
            reason = "INITIALIZING";
            width = w;
            height = h;
            if (power == null) power = getIPowerManager();
            if (wakeLock == null) wakeLock = acquirePartialWakeLock(power);
            if (boostGen <= 0) boostGen = PerfController.engage(power, PERF_BOOST_MAX_MS);
            dm = getIDisplayManager();
            Object cb = createCallback();
            reader = createImageReader(w, h);
            Class<?> ht = Class.forName("android.os.HandlerThread");
            imageThread = ht.getConstructor(String.class).newInstance("b2c-image-drain");
            ((Thread) imageThread).setPriority(Thread.MAX_PRIORITY);
            ht.getMethod("start").invoke(imageThread);
            Class<?> handler = Class.forName("android.os.Handler");
            Object drainHandler = handler.getConstructor(Class.forName("android.os.Looper"))
                    .newInstance(ht.getMethod("getLooper").invoke(imageThread));
            drainImages(reader, drainHandler, this, diag);
            int createdDisplay;
            try {
                createdDisplay = createVirtualDisplay(dm, cb, getSurface(reader), w, h, dpi);
            } catch (Exception e) {
                releaseVirtualDisplay(dm, cb);
                throw e;
            }
            if (createdDisplay <= 0) {
                releaseVirtualDisplay(dm, cb);
                throw new IllegalStateException("CREATE_FAILED display=" + createdDisplay);
            }
            callback = cb;
            display = createdDisplay;
            wakeVirtualDisplay(power, display);
        }

        synchronized boolean publishStarting(BooleanSupplier resetStopMarker) throws IOException {
            if (cleanupStarted.get() || stopped()) return false;
            if (resetStopMarker != null) {
                if (!resetStopMarker.getAsBoolean()) throw new IOException("Failed to reset " + stopMarker);
            }
            monitorStopMarker = true;
            publish("STARTING");
            return true;
        }

        UiaSession openUia() throws Exception {
            if (stopped() || cleanupStarted.get()) throw new InterruptedException("virtual display cancelled");
            UiaSession connected = UiaSession.connect(() -> stopped() || abandonUia.get());
            synchronized (this) {
                if (stopped() || cleanupStarted.get() || abandonUia.get()) {
                    connected.close();
                    throw new InterruptedException("virtual display cancelled");
                }
                uia = connected;
                return connected;
            }
        }

        synchronized boolean activate(EffortResult effort) throws IOException {
            if (effort == EffortResult.UNSAFE || stopped() || cleanupStarted.get()) return false;
            if (effort != EffortResult.XHIGH || ownedWindow < 0) return false;
            reason = "CONNECTED";
            publish("ACTIVE");
            releaseStartupResources();
            return true;
        }

        synchronized boolean activateDot() throws IOException {
            if (stopped() || cleanupStarted.get() || ownedWindow < 0) return false;
            reason = "DOT_CALL_STARTED";
            publish("ACTIVE");
            releaseStartupResources();
            return true;
        }

        synchronized boolean publishDotStatus(String nextReason) throws IOException {
            if (stopped() || cleanupStarted.get()) return false;
            reason = nextReason;
            publish("ACTIVE");
            return true;
        }

        private synchronized boolean releaseStartupResources() {
            if (uia != null && uia.close()) uia = null;
            if (PerfController.release(boostGen)) boostGen = 0;
            if (releasePartialWakeLock(power, wakeLock)) wakeLock = null;
            return uia == null && boostGen == 0 && wakeLock == null;
        }

        int keepUnconfirmed(String why, FreshDiag diag, Consumer<String> diagSink, long[] freshSteps)
                throws IOException, InterruptedException {
            reason = why;
            publish("STARTING");
            releaseStartupResources();
            emitFreshDiag(diag, diagSink, why, freshSteps);
            return keepVscreenAlive(this);
        }

        private boolean hangup() throws InterruptedException {
            long deadline = nowMillis() + HANGUP_BUDGET_MS;
            BooleanSupplier expired = () -> Thread.currentThread().isInterrupted() || remainingMillis(deadline) == 0;
            VoiceRun[] observed = new VoiceRun[1];
            long noEarlierThan = ownedVoiceRun == null ? nowMillis() + 600 : nowMillis();
            return confirmHangup(
                    () -> {
                        observed[0] = null;
                        VoiceService service = voiceService(expired, Math.min(deadline, nowMillis() + 850), true,
                                run -> observed[0] = run, serviceName);
                        return service == VoiceService.INACTIVE && nowMillis() < noEarlierThan ? VoiceService.UNKNOWN : service;
                    },
                    () -> {
                        try {
                            if (ownedWindow < 0 || expired.getAsBoolean()) return false;
                            boolean dot = DOT_SERVICE.equals(serviceName);
                            if (dot && (launchedTask < 0 || (ownedVoiceRun != null && observed[0] == null))) return false;
                            if (ownedVoiceRun != null && observed[0] != null && !ownedVoiceRun.sameRun(observed[0])) return false;
                            if (launchedTask > 0 || dot) {
                                try {
                                    List<Integer> curTasks = taskIds(display, true);
                                    if (dot && !curTasks.equals(List.of(launchedTask))) return false;
                                    if (!curTasks.isEmpty() && !curTasks.contains(launchedTask)) return false;
                                } catch (Exception ignored) { if (dot) return false; }
                            }
                            if (uia == null) uia = UiaSession.connect(expired);
                            if (expired.getAsBoolean()) return false;
                            if (DOT_SERVICE.equals(serviceName)) {
                                AndroidVoiceUi ui = new AndroidVoiceUi(uia, display, width, height, expired, deadline);
                                UiSnapshot live = uia.freshSnapshot(display, ScanMode.DOT, width, height, expired, null);
                                boolean windowMatch = ownedVoiceRun == null || live.windowId == ownedWindow;
                                return live.canHangupDot() && windowMatch && ui.tapNode(live.dotEnd, live.dotEndBox);
                            }
                            return uia.tapLiveEnd(display, ownedWindow, deadline);
                        } catch (Exception e) {
                            log("HANGUP_TAP_FAILED: " + e);
                            return false;
                        }
                    }, expired, deadline);
        }

        synchronized void cleanup(boolean shouldHangup) {
            if (!cleanupStarted.compareAndSet(false, true)) return;
            publishCleanup("STOPPING");
            try {
                if (shouldHangup && display > 0 && voiceAttempted) {
                    reason = hangupReason(reason, hangup());
                }
            } catch (Exception e) {
                reason = "HANGUP_UNCONFIRMED";
                log("HANGUP_ERROR: " + e);
            } finally {
                releaseResources();
            }
        }

        synchronized void releaseResources() {
            if (releaseVirtualDisplay(dm, callback)) callback = null;
            if (closeImageReader(reader)) reader = null;
            if (imageThread != null) {
                try {
                    imageThread.getClass().getMethod("quitSafely").invoke(imageThread);
                    Thread thread = (Thread) imageThread;
                    thread.join(300);
                    if (thread.isAlive()) {
                        try { imageThread.getClass().getMethod("quit").invoke(imageThread); } catch (Throwable ignored) {}
                        thread.join(250);
                    }
                    if (!thread.isAlive()) imageThread = null;
                    else log("IMAGE_THREAD_CLOSE_TIMEOUT");
                } catch (Exception e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    log("IMAGE_THREAD_CLOSE_FAILED: " + e);
                }
            }
            boolean startupReleased = releaseStartupResources();
            resourcesReleased = startupReleased && callback == null && reader == null && imageThread == null;
            if (!resourcesReleased) {
                log("RESOURCE_RELEASE_INCOMPLETE uia=" + (uia == null) + " boost=" + (boostGen == 0)
                        + " wl=" + (wakeLock == null) + " cb=" + (callback == null)
                        + " reader=" + (reader == null) + " img=" + (imageThread == null));
                reason = "HANGUP_UNCONFIRMED";
            }
            if ("HANGUP_UNCONFIRMED".equals(reason)) publishCleanup("STOPPING");
            else if (!publishCleanup("ENDED")) {
                reason = "HANGUP_UNCONFIRMED";
                publishCleanup("STOPPING");
            }
            if (resourcesReleased) log("RELEASED reason=" + reason);
        }

        private boolean publishCleanup(String nextState) {
            try { publish(nextState); return true; }
            catch (IOException e) { log("STATE_WRITE_FAILED: " + e); return false; }
        }
    }

    private static void drainImages(Object reader, Object handler, VscreenSession session, FreshDiag diag) throws Exception {
        Class<?> listener = Class.forName("android.media.ImageReader$OnImageAvailableListener");
        Method acquire = reader.getClass().getMethod("acquireLatestImage");
        Method close = Class.forName("android.media.Image").getMethod("close");
        Object proxy = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, (p, m, args) -> {
            switch (m.getName()) {
                case "equals": return p == args[0];
                case "hashCode": return System.identityHashCode(p);
                case "toString": return "VDisplay ImageReader listener";
                case "onImageAvailable":
                    try {
                        Object image = acquire.invoke(reader);
                        if (image != null) {
                            if (session.firstFrameNanos == 0) {
                                session.firstFrameNanos = System.nanoTime();
                                diag.frame1 = TimeUnit.NANOSECONDS.toMillis(session.firstFrameNanos) - diag.t0;
                                session.firstFrame.countDown();
                            }
                            close.invoke(image);
                        }
                    } catch (ReflectiveOperationException ignored) {
                        // ImageReader can be closed while a callback is queued.
                    }
                    return null;
                default: return null;
            }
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
            log(new FreshDiag(nowMillis()).format());
            return 1;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            try {
                if (!session.finished.await(6600, TimeUnit.MILLISECONDS)) log("VDISPLAY_STOP_UNCONFIRMED");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "b2c-vscreen-cleanup"));
        return executeVscreenSession(session, mode, w, h, dpi, testOnly, true, nowMillis(), !testOnly, 0,
                null, null, null);
    }

    private static int executeVscreenSession(VscreenSession session, String mode, int reqW, int reqH, int reqDpi,
                                             boolean testOnly, boolean ensureAppOps, long triggerStartMs,
                                             boolean stopBreenoAsync, long breenoDelayMs,
                                             Consumer<String> timingSink, Consumer<String> diagSink,
                                             BooleanSupplier resetStopMarker) {
        long t0 = triggerStartMs > 0 ? triggerStartMs : nowMillis();
        FreshDiag diag = new FreshDiag(t0);
        long[] freshSteps = new long[3];
        FutureTask<UiaSession> uiaTask = null;
        Thread uiaThread = null;
        CountDownLatch breenoLatch = null;
        AtomicBoolean breenoOk = new AtomicBoolean();
        try {
            uiaTask = new FutureTask<>(session::openUia);
            uiaThread = new Thread(uiaTask, "b2c-vscreen-uia-connect");
            uiaThread.setDaemon(true);
            uiaThread.setPriority(Thread.MAX_PRIORITY);
            uiaThread.start();
            int[] spec = resolveVirtualDisplaySpec(reqW, reqH, reqDpi);
            session.open(spec[0], spec[1], spec[2], diag);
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
            boolean appMode = !"voice_xhigh".equals(mode);
            List<Integer> previousTasks = taskIds(-1, false);
            if (!appMode) {
                // /voice itself can start the microphone. The handoff has to precede launching it.
                if (stopBreenoAsync) {
                    if (!awaitHandoff(t0 + breenoDelayMs, session::stopped)) return 0;
                    if (!forceStopPackageFast(SPEECH_ASSIST_PKG, session::stopped)) {
                        session.reason = "FRESH_BREENO_STOP_FAILED";
                        return 1;
                    }
                }
                if (voiceService(session::stopped, nowMillis() + 100, false) != VoiceService.INACTIVE) {
                    session.reason = "FRESH_VOICE_BASELINE_UNCONFIRMED";
                    return 1;
                }
                session.voiceAttempted = true;
            }
            boolean dot = "dot_call".equals(mode);
            if (dot) session.serviceName = DOT_SERVICE;
            if (!startChatGpt(display, dot ? "https://chatgpt.com/dots" : appMode ? NEW_CHAT_URL : VOICE_URL, session::stopped)) {
                session.reason = "START_FAILED";
                return 1;
            }
            long tStart = nowMillis() - t0;
            if (appMode && stopBreenoAsync) {
                // 主路径先零阻塞启动 ChatGPT，紧接着并行杀小布，彻底隐藏 500ms FloatSpeechActivity 超时！
                breenoLatch = spawnAsyncStopBreeno(remainingMillis(t0 + breenoDelayMs),
                        () -> session.stopped() || session.abandonUia.get(), breenoOk, diag);
            }
            session.launchedTask = awaitFreshTaskId(previousTasks, display, session::stopped, 250);
            if (session.launchedTask < 0) {
                session.reason = "DISPLAY_TASK_UNCONFIRMED";
                return 1;
            }
            if (!session.publishStarting(resetStopMarker)) return 0;
            session.launchSucceeded = true;
            session.launchFinished.countDown();
            UiaSession automation = uiaTask.get();
            long tUia = nowMillis() - t0;
            AndroidVoiceUi ui = new AndroidVoiceUi(automation, display, spec[0], spec[1], session::stopped, Long.MAX_VALUE);
            ui.freshDiag = diag;
            UiSnapshot[] lastVoice = new UiSnapshot[1];
            final CountDownLatch waitBreeno = breenoLatch;
            BooleanSupplier awaitBreenoBeforeMic = () -> {
                long waitStart = System.nanoTime();
                try {
                    if (!taskIds(display, true).equals(List.of(session.launchedTask))) return false;
                    if (waitBreeno == null) return true;
                    long until = nowMillis() + 1500;
                    while (!session.stopped() && nowMillis() < until) {
                        if (waitBreeno.await(Math.min(40, remainingMillis(until)), TimeUnit.MILLISECONDS)) return breenoOk.get();
                    }
                    return false;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                } catch (Exception e) {
                    log("DISPLAY_TASK_UNCONFIRMED: " + e);
                    return false;
                } finally {
                    diag.breenoWait = Math.max(0, diag.breenoWait) + (System.nanoTime() - waitStart);
                }
            };
            if (dot) return runDot(session, ui, awaitBreenoBeforeMic, testOnly, previousTasks, diag, diagSink);
            if (appMode) {
                if (!session.stopped() && session.firstFrameNanos == 0) session.firstFrame.await(280, TimeUnit.MILLISECONDS);
                boolean fresh = enterFreshChatVoice(ui, 9000, () -> {
                    session.ownedWindow = lastVoice[0].windowId;
                    session.ownedVoiceRun = ui.observedVoiceRun;
                },
                        awaitBreenoBeforeMic, freshSteps, diag, lastVoice);
                if (session.ownedWindow >= 0 && session.ownedVoiceRun == null) session.ownedVoiceRun = ui.observedVoiceRun;
                session.voiceAttempted = diag.tapAttempted;
                if (!fresh) {
                    session.reason = diag.sawPro ? "EFFORT_PRO_UNCONFIRMED" : "FRESH_VOICE_UNCONFIRMED";
                    if (!session.stopped() && session.voiceAttempted && (!diag.sawPro || session.ownedWindow < 0)
                            && !testOnly) return session.keepUnconfirmed(session.reason, diag, diagSink, freshSteps);
                    return 1;
                }
                ui.freshDiag = null;
            } else {
                long voiceDeadline = nowMillis() + 9000;
                while (!session.stopped() && nowMillis() < voiceDeadline) {
                    long seq = ui.eventSeq();
                    UiSnapshot voice = ui.snapshot(ScanMode.FULL);
                    if (voice.complete && voice.inVoice() && voice.startBtn == null && !voice.inExistingChat) {
                        lastVoice[0] = voice;
                        session.ownedWindow = voice.windowId;
                        break;
                    }
                    if (voice.showsPro()) {
                        session.reason = "EFFORT_PRO_UNCONFIRMED";
                        return !session.stopped() && !testOnly ? session.keepUnconfirmed(session.reason, diag, diagSink, freshSteps) : 1;
                    }
                    ui.waitChange(seq, 80);
                }
                if (lastVoice[0] == null) return session.stopped() || testOnly ? 1
                        : session.keepUnconfirmed("VOICE_NOT_STARTED", diag, diagSink, freshSteps);
            }
            long tFresh = nowMillis() - t0;
            EffortResult effort = ensureVoiceEffortXhigh(ui, 9000, lastVoice[0]);
            long tEffort = nowMillis() - t0;
            log("XHIGH_READY=" + (effort == EffortResult.XHIGH));
            if (effort == EffortResult.UNSAFE) {
                session.reason = "EFFORT_PRO_UNCONFIRMED";
                return 1;
            }
            if (session.stopped()) return 0;
            if (effort == EffortResult.NOT_CONFIRMED) {
                session.reason = "EFFORT_XHIGH_UNCONFIRMED";
                return testOnly ? 1 : session.keepUnconfirmed(session.reason, diag, diagSink, freshSteps);
            }
            UiSnapshot effortEvidence = automation.lastSnapshot;
            long connectDeadline = ui.now() + 5000;
            int connectPoll = 0;
            while (!session.stopped() && ui.now() < connectDeadline) {
                connectPoll++;
                if (ui.probeVoiceService() == VoiceService.ACTIVE) {
                    if (ui.stopped() || ui.now() >= connectDeadline) break;
                    VoiceRun observedRun = ui.observedVoiceRun;
                    if (diag.tVoiceSvc == -1) diag.tVoiceSvc = ui.now() - diag.t0;
                    boolean inVoiceNow = connectPoll == 1 && effortEvidence.windowId == session.ownedWindow
                            && confirmedXhigh(effortEvidence) && automation.stillCurrent(effortEvidence, display);
                    if (!inVoiceNow) {
                        UiSnapshot liveVoice = ui.snapshot(ScanMode.VOICE);
                        if (liveVoice.showsPro()) {
                            session.reason = "EFFORT_PRO_UNCONFIRMED";
                            return 1;
                        }
                        inVoiceNow = liveVoice.windowId == session.ownedWindow && confirmedXhigh(liveVoice);
                    }
                    if (inVoiceNow && (session.ownedVoiceRun == null || session.ownedVoiceRun.sameRun(observedRun))) {
                        session.ownedVoiceRun = observedRun;
                        if (!testOnly && !session.activate(effort)) return 0;
                        long tActive = nowMillis() - t0;
                        String timingMsg = formatTiming(spec, t0, tOpen, tStart, tUia, freshSteps, tFresh, tEffort, tActive);
                        log(timingMsg);
                        if (timingSink != null) timingSink.accept(timingMsg);
                        emitFreshDiag(diag, diagSink, testOnly ? "TEST_COMPLETE" : "CONNECTED", freshSteps);
                        if (testOnly) {
                            session.reason = "TEST_COMPLETE";
                            return effort == EffortResult.XHIGH ? 0 : 1;
                        }
                        return keepVscreenAlive(session);
                    }
                }
                ui.pause(80);
            }
            session.reason = "VOICE_NOT_STARTED";
            return session.stopped() || testOnly ? 1 : session.keepUnconfirmed(session.reason, diag, diagSink, freshSteps);
        } catch (Exception e) {
            if (session.stopped()) return 0;
            session.reason = "ERROR";
            log("VSCREEN_ERROR: " + e);
            return 1;
        } finally {
            session.launchFinished.countDown();
            session.voiceAttempted |= diag.tapAttempted;
            session.abandonUia.set(true);
            if (uiaThread != null) joinUiaConnect(uiaThread);
            if (breenoLatch != null) awaitBreenoExit(breenoLatch);
            if (!session.cleanupStarted.get()) session.reason = exitReason(session.reason, session.stopped(), sStopRequested);
            try {
                try {
                    emitFreshDiag(diag, diagSink, session.reason, freshSteps);
                } finally {
                    boolean explicit = session.stopRequested.get() || sStopRequested;
                    session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason) && !"DOT_SESSION_REPLACED".equals(session.reason)
                            && (explicit || testOnly || DOT_SERVICE.equals(session.serviceName)
                                || "EFFORT_PRO_UNCONFIRMED".equals(session.reason)));
                }
            } finally {
                session.finished.countDown();
            }
        }
    }

    private static void joinUiaConnect(Thread thread) {
        boolean interrupted = Thread.interrupted();
        while (thread.isAlive()) {
            try { thread.join(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static void awaitBreenoExit(CountDownLatch finished) {
        boolean interrupted = Thread.interrupted();
        while (finished.getCount() != 0) {
            try { finished.await(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static CountDownLatch spawnAsyncStopBreeno(long delayMs, BooleanSupplier stopped, AtomicBoolean okOut,
                                                      FreshDiag diag) {
        CountDownLatch latch = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try {
                if (delayMs > 0) Thread.sleep(delayMs);
                if (stopped.getAsBoolean()) return;
                diag.breenoStart = nowMillis() - diag.t0;
                try {
                    okOut.set(forceStopPackageFast(SPEECH_ASSIST_PKG, stopped));
                } finally {
                    diag.breenoEnd = nowMillis() - diag.t0;
                }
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

    static final class FreshDiag {
        final long t0;
        int dispStateOpen = -1, dispStateFirstWin = -1;
        volatile long frame1 = -1, breenoStart = -1, breenoEnd = -1;
        int snaps, snapErr, newChatTaps;
        int incomplete;
        // Durations stay in nanoseconds until formatting.
        long snapMax = -1, winMax = -1, rootMax = -1, walkMax = -1, breenoWait = -1;
        long firstWin = -1, firstRoot = -1, firstOld = -1, firstNoStart = -1, firstVoice = -1;
        long firstNewChatTap = -1, oldCleared = -1, tapDone = -1, tVoiceSvc = -1;
        boolean tapAttempted, tapDispatched, sawPro, emitted;

        FreshDiag(long t0) { this.t0 = t0; }

        void recordSnapshot(UiSnapshot snap, boolean walkedRoot, long endedNs, long elapsedNs, long rootNs) {
            snaps++;
            if (!snap.complete) incomplete++;
            snapMax = Math.max(snapMax, elapsedNs);
            rootMax = Math.max(rootMax, rootNs);
            long at = TimeUnit.NANOSECONDS.toMillis(endedNs) - t0;
            boolean old = snap.newChatBtn != null || snap.inExistingChat;
            boolean voice = snap.inVoice();
            if (old && firstOld == -1) firstOld = at;
            if (!old && walkedRoot && snap.complete) {
                if (firstOld != -1 && oldCleared == -1 && cleanHome(snap)) oldCleared = at;
                if (!voice && snap.startBtn == null && firstNoStart == -1) firstNoStart = at;
            }
            if (voice && snap.complete && firstVoice == -1) firstVoice = at;
        }

        private static long ms(long ns) {
            return ns == -1 ? -1 : TimeUnit.NANOSECONDS.toMillis(ns);
        }

        String format() {
            long stopEnd = breenoEnd;
            return "FRESH_DIAG dispState=" + dispStateOpen + "/" + dispStateFirstWin
                    + " frame1=" + frame1 + " snaps=" + snaps + " snapMax=" + ms(snapMax)
                    + " winMax=" + ms(winMax) + " rootMax=" + ms(rootMax) + " walkMax=" + ms(walkMax)
                    + " snapErr=" + snapErr + " firstWin=" + firstWin + " firstRoot=" + firstRoot
                    + " firstOld=" + firstOld + " firstNoStart=" + firstNoStart + " firstVoice=" + firstVoice
                    + " newChatTaps=" + newChatTaps + " firstNewChatTap=" + firstNewChatTap
                    + " oldCleared=" + oldCleared + " tapDone=" + tapDone
                    + " breenoStart=" + breenoStart + " breenoEnd=" + stopEnd + " breenoWait=" + ms(breenoWait)
                    + " tVoiceSvc=" + tVoiceSvc;
        }
    }

    private static void emitFreshDiag(FreshDiag diag, Consumer<String> sink, String result, long[] steps) {
        if (diag.emitted) return;
        diag.emitted = true;
        Consumer<String> output = sink == null ? VDisplayHelper::log : sink;
        output.accept(diag.format());
        output.accept("FRESH_RESULT reason=" + result
                + " firstHome=" + (steps == null || steps[0] == 0 ? -1 : steps[0] - diag.t0)
                + " tapAttempted=" + diag.tapAttempted + " tapDispatched=" + diag.tapDispatched
                + " firstVoice=" + diag.firstVoice + " tVoiceSvc=" + diag.tVoiceSvc + " incomplete=" + diag.incomplete);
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

    private static int awaitFreshTaskId(List<Integer> previousTasks, int display, BooleanSupplier stopped, long maxWaitMs)
            throws Exception {
        long deadline = nowMillis() + Math.max(0, maxWaitMs);
        while (true) {
            int id = freshTaskId(previousTasks, taskIds(display, true));
            if (id >= 0 || stopped.getAsBoolean() || remainingMillis(deadline) == 0) return id;
            Thread.sleep(Math.min(25, remainingMillis(deadline)));
        }
    }

    private static int runDot(VscreenSession session, AndroidVoiceUi ui, BooleanSupplier ready, boolean testOnly,
                              List<Integer> previousTasks, FreshDiag diag, Consumer<String> diagSink)
            throws Exception {
        session.reason = "DOT_BUTTON_UNCONFIRMED";
        long deadline = nowMillis() + 10000;
        while (!session.stopped() && nowMillis() < deadline) {
            long seq = ui.eventSeq();
            UiSnapshot snap = ui.snapshot(ScanMode.DOT);
            if (session.voiceAttempted && snap.dotEnd != null && snap.dotMinimize && diag.firstVoice < 0)
                diag.firstVoice = nowMillis() - diag.t0;
            if (!session.voiceAttempted && snap.canDialDot()) {
                // The deep-link activity can finish and leave a different, newly created task.
                int current = awaitFreshTaskId(previousTasks, session.display, session::stopped, 400);
                if (current < 0) { session.reason = "DOT_TASK_UNCONFIRMED"; return 1; }
                session.launchedTask = current;
                if (!ready.getAsBoolean()) { session.reason = "DOT_HANDOFF_FAILED"; return 1; }
                if (!idleForDot(session::stopped)) {
                    session.reason = "DOT_BASELINE_UNCONFIRMED";
                    return 1;
                }
                UiSnapshot live = ui.uia.freshSnapshot(ui.display, ScanMode.DOT, ui.screenW, ui.screenH, ui::stopped, diag);
                if (!live.canDialDot() || !live.sameWindow(snap)) { ui.waitChange(seq, 80); continue; }
                if (!ready.getAsBoolean()) { session.reason = "DOT_HANDOFF_FAILED"; return 1; }
                long tapSeq = ui.eventSeq();
                TapResult tap = ui.startVoice(live.dotDial, live.dotDialBox);
                if (tap == TapResult.NOT_SUBMITTED) { ui.waitChange(tapSeq, 80); continue; }
                diag.tapAttempted = true;
                diag.tapDispatched = tap == TapResult.SUBMITTED;
                diag.tapDone = nowMillis() - diag.t0;
                session.voiceAttempted = true;
                session.ownedWindow = live.windowId;
                session.reason = "DOT_CALL_UNCONFIRMED";
                deadline = nowMillis() + 12000;
                ui.waitChange(tapSeq, 100);
                continue;
            } else if (session.voiceAttempted && snap.canHangupDot()) {
                session.ownedWindow = snap.windowId;
                VoiceRun[] runOut = new VoiceRun[1];
                if (voiceService(session::stopped, deadline, false, run -> runOut[0] = run, DOT_SERVICE)
                        == VoiceService.ACTIVE) {
                    session.ownedVoiceRun = runOut[0];
                    if (session.stopped()) return 0;
                    if (ready.getAsBoolean()) {
                        diag.tVoiceSvc = nowMillis() - diag.t0;
                        if (testOnly) {
                            session.reason = "TEST_COMPLETE";
                            return 0;
                        }
                        if (!session.activateDot()) return 0;
                        return keepDotAlive(session, diag, diagSink);
                    }
                    if (movedToUnlockedMain(session)) {
                        session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                        return 0;
                    }
                }
                ui.waitChange(seq, 45);
                continue;
            }
            ui.waitChange(seq, 100);
        }
        return 1;
    }

    static boolean noChatGptVoiceServices(String dump) {
        return dump.contains("ACTIVITY MANAGER SERVICES") && !dump.contains("DUMP TIMEOUT")
                && !dump.contains("Permission Denial") && !dump.contains(VOICE_SERVICE) && !dump.contains(DOT_SERVICE);
    }

    static Boolean allChatGptVoiceServicesIdle(List<String> user0Components, int totalCount) {
        if (user0Components == null || user0Components.isEmpty() || totalCount <= 0 || totalCount >= MAX_RUNNING_SERVICES) return null;
        for (String component : user0Components) {
            if (serviceComponent(component, VOICE_SERVICE) || serviceComponent(component, DOT_SERVICE)) {
                return Boolean.FALSE;
            }
        }
        return Boolean.TRUE;
    }

    private static boolean idleForDot(BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) return false;
        // Prefer one consistent Binder snapshot when non-empty and untruncated; fall back to dumpsys otherwise.
        try {
            Object am = getIActivityManager();
            if (sAmGetServices != null) {
                Object list = sAmGetServices.invoke(am, MAX_RUNNING_SERVICES, 0);
                if (list instanceof List) {
                    List<?> items = (List<?>) list;
                    int total = items.size();
                    if (total > 0 && total < MAX_RUNNING_SERVICES) {
                        List<String> user0Components = new ArrayList<>();
                        for (Object item : items) {
                            if (item == null || RunningServiceFields.UID.getInt(item) / 100000 != 0) continue;
                            user0Components.add(String.valueOf(RunningServiceFields.COMPONENT.get(item)));
                        }
                        Boolean idle = allChatGptVoiceServicesIdle(user0Components, total);
                        if (idle != null) return idle;
                    }
                }
            }
        } catch (Throwable ignored) {}
        CommandResult dump = execOut(stopped, nowMillis() + 1500, "dumpsys", "-t", "1", "activity", "services", CHATGPT_PKG);
        return dump.ok() && noChatGptVoiceServices(dump.output);
    }

    static boolean dotMicRunning(String output) {
        for (String line : output.split("\n")) {
            if (line.trim().startsWith("RECORD_AUDIO:") && line.contains("(running)")) return true;
        }
        return false;
    }

    static boolean isSafeDotKwsPayload(File dir, File dex) {
        return dir != null && dex != null && dir.isDirectory() && !Files.isSymbolicLink(dir.toPath())
                && dex.isFile() && dex.length() > 0 && !Files.isSymbolicLink(dex.toPath());
    }

    static boolean consumeListenerReady(InputStream in, boolean alreadyListening) throws IOException {
        if (in == null) return alreadyListening;
        boolean ready = alreadyListening;
        int remaining = Math.min(in.available(), 512);
        while (remaining > 0) {
            int b = in.read();
            if (b < 0) break;
            if (b == 'R') ready = true;
            remaining--;
        }
        return ready;
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) {
            try { c.close(); } catch (Throwable ignored) {}
        }
    }

    static void stopDotListener(Process listener) {
        if (listener == null) return;
        closeQuietly(listener.getOutputStream());
        boolean interrupted = Thread.interrupted();
        try {
            if (listener.isAlive()) {
                try { listener.waitFor(250, TimeUnit.MILLISECONDS); }
                catch (InterruptedException e) { interrupted = true; }
            }
            if (listener.isAlive()) {
                listener.destroyForcibly();
                try { listener.waitFor(500, TimeUnit.MILLISECONDS); }
                catch (InterruptedException e) { interrupted = true; }
            }
        } finally {
            closeQuietly(listener.getInputStream());
            closeQuietly(listener.getErrorStream());
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static void dotStatus(VscreenSession session, String reason) {
        try { session.publishDotStatus(reason); } catch (IOException e) { log("DOT_STATUS_FAILED"); }
    }

    private static int keepDotAlive(VscreenSession session, FreshDiag diag, Consumer<String> sink) throws InterruptedException, IOException {
        File dir = new File("/data/local/tmp/breeno-dot-kws");
        File dex = new File(dir, "classes.dex");
        Process listener = null;
        try {
            if (isSafeDotKwsPayload(dir, dex) && !new File(dir, "disabled").exists()) {
                ProcessBuilder pb = new ProcessBuilder("/system/bin/app_process64", "/system/bin",
                        "DotHangup$Gated", Integer.toString(session.pid)).directory(dir);
                pb.environment().put("CLASSPATH", dex.getPath());
                pb.environment().put("LD_LIBRARY_PATH", dir.getPath());
                pb.redirectError(new File("/dev/null"));
                listener = pb.start();
                boolean authorized = false;
                long ringStart = nowMillis(), until = ringStart + 45000;
                while (!session.stopped() && listener.isAlive() && nowMillis() < until) {
                    VoiceRun[] observed = new VoiceRun[1];
                    VoiceService state = voiceService(session::stopped, until, false, run -> observed[0] = run, DOT_SERVICE);
                    if (state == VoiceService.INACTIVE) {
                        observed[0] = null;
                        VoiceService verified = voiceService(session::stopped, Math.min(until, nowMillis() + 850), true,
                                run -> observed[0] = run, DOT_SERVICE);
                        if (verified == VoiceService.INACTIVE) {
                            session.reason = "VOICE_ENDED";
                            return 0;
                        }
                        if (verified == VoiceService.ACTIVE && !session.ownedVoiceRun.sameRun(observed[0])) {
                            session.reason = "DOT_SESSION_REPLACED";
                            return 0;
                        }
                        state = verified;
                    }
                    if (state == VoiceService.ACTIVE && !session.ownedVoiceRun.sameRun(observed[0])) {
                        session.reason = "DOT_SESSION_REPLACED";
                        return 0;
                    }
                    if (movedToUnlockedMain(session)) {
                        session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                        return 0;
                    }
                    CommandResult mic = execOut(session::stopped, Math.min(until, nowMillis() + 850),
                            "cmd", "appops", "get", CHATGPT_PKG, "RECORD_AUDIO");
                    if (mic.ok() && dotMicRunning(mic.output)) {
                        if (movedToUnlockedMain(session)) {
                            session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                            return 0;
                        }
                        observed[0] = null;
                        VoiceService recheck = voiceService(session::stopped, Math.min(until, nowMillis() + 850), false,
                                run -> observed[0] = run, DOT_SERVICE);
                        if (session.stopped()) return 0;
                        if (recheck == VoiceService.ACTIVE && !session.ownedVoiceRun.sameRun(observed[0])) {
                            session.reason = "DOT_SESSION_REPLACED";
                            return 0;
                        }
                        if (recheck == VoiceService.INACTIVE) {
                            observed[0] = null;
                            VoiceService verified = voiceService(session::stopped, Math.min(until, nowMillis() + 850), true,
                                    run -> observed[0] = run, DOT_SERVICE);
                            if (verified == VoiceService.INACTIVE) {
                                session.reason = "VOICE_ENDED";
                                return 0;
                            }
                            if (verified == VoiceService.ACTIVE && !session.ownedVoiceRun.sameRun(observed[0])) {
                                session.reason = "DOT_SESSION_REPLACED";
                                return 0;
                            }
                            recheck = verified;
                        }
                        if (recheck == VoiceService.ACTIVE && session.ownedVoiceRun.sameRun(observed[0]) && !session.stopped()) {
                            listener.getOutputStream().write('M');
                            listener.getOutputStream().flush();
                            authorized = true;
                            if (sink != null) sink.accept("DOT_TIMING tap=" + diag.tapDone + " service=" + diag.tVoiceSvc
                                    + " micObserved=" + (nowMillis() - diag.t0) + "ms");
                            break;
                        }
                        // An inconclusive probe uses the same bounded retry as a pending microphone.
                    }
                    long elapsed = nowMillis() - ringStart;
                    if (elapsed > 12000 && "DOT_CALL_STARTED".equals(session.reason))
                        dotStatus(session, "DOT_WAITING_MIC");
                    long retryAt = nowMillis() + (elapsed < 8000 ? 180 : 800);
                    while (!session.stopped() && listener.isAlive() && nowMillis() < retryAt) {
                        Thread.sleep(Math.min(100, remainingMillis(retryAt)));
                    }
                }
                if (session.stopped()) return 0;
                if (!authorized) {
                    stopDotListener(listener);
                    listener = null;
                }
            }
            if (listener == null && !session.stopped()) dotStatus(session, "DOT_MANUAL_ONLY");
            return keepVscreenAlive(session, listener);
        } catch (IOException | RuntimeException failure) {
            log("DOT_LISTENER_UNAVAILABLE: " + failure.getClass().getSimpleName());
            stopDotListener(listener);
            listener = null;
            if (!session.stopped()) dotStatus(session, "DOT_MANUAL_ONLY");
            return keepVscreenAlive(session);
        } finally {
            stopDotListener(listener);
        }
    }

    private static int keepVscreenAlive(VscreenSession session) throws InterruptedException, IOException {
        return keepVscreenAlive(session, null);
    }

    private static int keepVscreenAlive(VscreenSession session, Process listener) throws InterruptedException, IOException {
        int inactive = 0;
        boolean listening = false;
        for (int ticks = 0; !session.stopped(); ticks++) {
            int checkTicks = listener != null ? 5 : 10;
            if (listener != null) {
                boolean nextListening = consumeListenerReady(listener.getInputStream(), listening);
                if (!listening && nextListening) {
                    listening = true;
                    dotStatus(session, "DOT_LISTENING");
                }
                if (!listener.isAlive()) {
                    int exitCode = listener.exitValue();
                    stopDotListener(listener);
                    listener = null;
                    if (session.stopped()) return 0;
                    if (session.ownedVoiceRun != null && movedToUnlockedMain(session)) {
                        session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                        return 0;
                    }
                    if (session.ownedVoiceRun != null && DOT_SERVICE.equals(session.serviceName)) {
                        VoiceRun[] current = new VoiceRun[1];
                        VoiceService state = voiceService(session::stopped, nowMillis() + 850, true,
                                run -> current[0] = run, session.serviceName);
                        if (state == VoiceService.ACTIVE && !session.ownedVoiceRun.sameRun(current[0])) {
                            session.reason = "DOT_SESSION_REPLACED";
                            return 0;
                        }
                        if (state == VoiceService.INACTIVE) {
                            session.reason = "VOICE_ENDED";
                            return 0;
                        }
                    }
                    if (exitCode == 42 && session.ownedVoiceRun != null) {
                        session.reason = "DOT_VOICE_HANGUP";
                        return 0;
                    }
                    dotStatus(session, "DOT_MANUAL_ONLY");
                    checkTicks = 10;
                }
            }
            if (ticks >= checkTicks) {
                ticks = 0;
                if (session.ownedVoiceRun != null && movedToUnlockedMain(session)) {
                    session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                    return 0;
                }
                VoiceRun[] current = new VoiceRun[1];
                VoiceService state = voiceService(session::stopped, nowMillis() + 1500, true, run -> current[0] = run, session.serviceName);
                if (state == VoiceService.ACTIVE && DOT_SERVICE.equals(session.serviceName)
                        && session.ownedVoiceRun != null && !session.ownedVoiceRun.sameRun(current[0])) {
                    session.reason = "DOT_SESSION_REPLACED";
                    return 0;
                }
                if (state == VoiceService.INACTIVE) {
                    if (++inactive >= 2) {
                        session.reason = "VOICE_ENDED";
                        return 0;
                    }
                    // Recheck quickly (600 ms) so a dead call stops mic capture promptly without waiting a full cycle.
                    ticks = Math.max(0, checkTicks - 3);
                } else {
                    inactive = 0;
                }
            }
            Thread.sleep(200);
        }
        return 0;
    }

    private static boolean movedToUnlockedMain(VscreenSession session) {
        try {
            if (displayState(0) != 2 || !ownedTaskMovedToMain(session.launchedTask, taskIds(0, true),
                    taskIds(session.display, true)) || !isMainScreenUnlocked(session::stopped)) return false;
            VoiceRun[] running = new VoiceRun[1];
            return voiceService(session::stopped, nowMillis() + 850, false, run -> running[0] = run, session.serviceName) == VoiceService.ACTIVE
                    && session.ownedVoiceRun.sameRun(running[0]) && !session.stopped();
        } catch (Exception e) {
            return false;
        }
    }

    static boolean ownedTaskMovedToMain(int task, List<Integer> main, List<Integer> virtual) {
        return task >= 0 && main.contains(task) && !virtual.contains(task);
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
                case "dot_call":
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

    static final class RouteConfigFile {
        private final File file;
        private BasicFileAttributes previous;
        private RouteConfig config = new RouteConfig();

        RouteConfigFile(File file) { this.file = file; }

        RouteConfig current() throws IOException {
            try {
                BasicFileAttributes attrs = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
                if (previous == null || attrs.fileKey() == null || !attrs.fileKey().equals(previous.fileKey())
                        || !attrs.lastModifiedTime().equals(previous.lastModifiedTime()) || attrs.size() != previous.size()) {
                    config = RouteConfig.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                    previous = attrs;
                }
            } catch (NoSuchFileException e) {
                previous = null;
                config = new RouteConfig();
            }
            return config;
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
        private final Pattern wakeupUidField;
        private final String logcatSince;
        long lastWakeMarker = 0;
        long powerPassthroughUntil = 0;

        LogMatcher(String wakeupUid, String logcatSince) {
            this.wakeupUid = wakeupUid == null ? "" : wakeupUid.trim();
            wakeupUidField = Pattern.compile("(?:^|[(,\\s])uid=" + Pattern.quote(this.wakeupUid) + "(?=[,)\\s]|$)");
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
                    && msg.contains("Waking up") && msg.contains("WakeupService") && wakeupUidField.matcher(msg).find()) {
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
            if (matched.equals("voice_pms_wakeup") || matched.equals("voice_atm_theme") || matched.equals("voice_atm_uid")) {
                lastWakeMarker = nowSec;
            } else {
                lastWakeMarker = 0;
            }
            return new LogMatch(matched, matched.startsWith("voice_") ? "voice" : "power");
        }
    }

    private static final class DaemonServer {
        final File logFile, pidFile, stateDir, vdisplayStateFile, vdisplayStopFile;
        final int myPid, myUid;
        final Object dispatchLock = new Object();
        final Object logLock = new Object();
        final AtomicLong sessionGenSeq = new AtomicLong(0);
        final AtomicReference<VscreenSession> activeVscreen = new AtomicReference<>();
        final AtomicReference<AtomicBoolean> activeMainFlowCancel = new AtomicReference<>();
        final AtomicReference<Thread> activeMainFlowThread = new AtomicReference<>();
        final CountDownLatch ctrlShutdownDone = new CountDownLatch(1);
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
        final RouteConfigFile routes;
        volatile Process logcatProcess;
        volatile Object ctrlServerSocket;
        volatile boolean ctrlShuttingDown;
        int logWriteCount = 0;
        volatile long lastVoiceTriggerSec = -10;
        volatile long lastPowerTriggerSec = -10;

        DaemonServer(String confPath, String logPath, String pidPath, String stateDirPath, String wakeupUid) throws Exception {
            this.routes = new RouteConfigFile(new File(confPath));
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

        private boolean atomicWriteFile(File file, String content) {
            try {
                File parent = file.getParentFile();
                if (parent != null) parent.mkdirs();
                File tmp = new File(file.getAbsolutePath() + ".tmp." + myPid + "." + Thread.currentThread().getId());
                Files.write(tmp.toPath(), content.getBytes(StandardCharsets.UTF_8));
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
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

        private boolean invokeVoiceSessionFast(String targetPkg, long micReadyAt) {
            boolean roleReady = ensureAssistantRoleFast(targetPkg);
            if (!awaitHandoff(micReadyAt, () -> sStopRequested) || !roleReady) return false;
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

        private boolean cancelMainFlow() {
            AtomicBoolean prev = activeMainFlowCancel.get();
            if (prev != null) prev.set(true);
            Thread prevThread = activeMainFlowThread.get();
            if (prevThread != null && prevThread.isAlive()) {
                try { prevThread.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                if (prevThread.isAlive()) return false;
            }
            activeMainFlowCancel.compareAndSet(prev, null);
            activeMainFlowThread.compareAndSet(prevThread, null);
            return true;
        }

        private String stopActiveVscreen() {
            VscreenSession cur = activeVscreen.get();
            if (cur == null) return "VDISPLAY_IDLE";
            if (cur.isDone()) {
                synchronized (cur) {
                    if (!"HANGUP_UNCONFIRMED".equals(cur.reason)) return "VDISPLAY_IDLE";
                    if (!cur.resourcesReleased) cur.releaseResources();
                    if (!cur.resourcesReleased) return "VDISPLAY_STOP_UNCONFIRMED";
                    if (sStopRequested || voiceService(NEVER_STOP, nowMillis() + 850, true, null, cur.serviceName) != VoiceService.INACTIVE) {
                        return "VDISPLAY_STOP_UNCONFIRMED";
                    }
                    cur.reason = "STOP_REQUESTED";
                    if (!cur.publishCleanup("ENDED")) {
                        cur.reason = "HANGUP_UNCONFIRMED";
                        return "VDISPLAY_STOP_UNCONFIRMED";
                    }
                    activeVscreen.compareAndSet(cur, null);
                    return "VDISPLAY_STOPPED";
                }
            }
            cur.requestStop();
            boolean done = false;
            try {
                done = cur.finished.await(6600, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!done) return "VDISPLAY_STOP_UNCONFIRMED";
            if ("HANGUP_UNCONFIRMED".equals(cur.reason)) return "VDISPLAY_STOP_UNCONFIRMED";
            activeVscreen.compareAndSet(cur, null);
            return "VDISPLAY_STOPPED";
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
                    if (sStopRequested || ctrlShuttingDown) return false;
                    RouteConfig cfg = routes.current();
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

                    boolean earlyPmsWakeup = "voice_pms_wakeup".equals(reasonTag);
                    long breenoDelayMs = earlyPmsWakeup ? 100L : 0L;
                    boolean vscreenTarget = "chatgpt_vscreen".equals(target) || "dot_call".equals(target);
                    String triggerLog = "命中 [" + reasonTag + ":" + screenState + "] -> 停止小布并拉起 "
                            + target + " (delay=" + cfg.handoffDelay + "s)";
                    if (!vscreenTarget) logMain(triggerLog);
                    if (!cancelMainFlow()) return false;
                    if (vscreenTarget) {
                        VscreenSession cur = activeVscreen.get();
                        if (cur != null && cur.isDone() && "HANGUP_UNCONFIRMED".equals(cur.reason)) {
                            if ("VDISPLAY_STOP_UNCONFIRMED".equals(stopActiveVscreen())) {
                                logMain("转发失败 (" + target + ": 上一轮挂断未确认)");
                                return false;
                            }
                            cur = null;
                        }
                        if (cur != null && !cur.isDone()) {
                            if (cur.cleanupStarted.get() || cur.stopRequested.get()) {
                                // 上一轮正在清理或已被请求停止，必须先确认结束，绝不重叠启动新虚拟屏
                                if ("VDISPLAY_STOP_UNCONFIRMED".equals(stopActiveVscreen())) {
                                    logMain("转发失败 (" + target + ": 上一轮挂断未确认)");
                                    return false;
                                }
                            } else if (cur.inGracePeriod()) {
                                forceStopPackageFast(SPEECH_ASSIST_PKG, () -> sStopRequested);
                                logMain("虚拟屏建连中，忽略 12 秒保护期内的重复触发");
                                return true;
                            } else {
                                forceStopPackageFast(SPEECH_ASSIST_PKG, () -> sStopRequested);
                                logMain("再次触发 -> 结束虚拟屏（" + cur.state + "）");
                                String stopRes = stopActiveVscreen();
                                boolean stoppedOk = !"VDISPLAY_STOP_UNCONFIRMED".equals(stopRes);
                                logMain((stoppedOk ? "转发完成 (" : "转发失败 (") + target + ")");
                                return stoppedOk;
                            }
                        }
                    }
                    // 重复触发和挂断沿用已有会话的资源，启动新会话才接管 Boost。
                    try {
                        pm = getIPowerManager();
                        wl = acquirePartialWakeLock(pm);
                        boostGen = PerfController.engage(pm, PERF_BOOST_MAX_MS);
                    } catch (Throwable ignored) {}

                    if (vscreenTarget) {
                        final String vmode = "dot_call".equals(target) ? target :
                                "voice_xhigh".equals(cfg.voiceXhighMode) ? "voice_xhigh" : "app_xhigh";
                        int[] spec = resolveVirtualDisplaySpec(0, 0, 0);
                        final long gen;
                        synchronized (sessionGenSeq) { gen = sessionGenSeq.incrementAndGet(); }
                        final VscreenSession next;
                        try {
                            next = new VscreenSession(vdisplayStateFile.getAbsolutePath(),
                                    vdisplayStopFile.getAbsolutePath(), gen, () -> sessionGenSeq.get() == gen, sessionGenSeq);
                        } catch (Exception initErr) {
                            logMain(new FreshDiag(triggerStartMs).format());
                            throw initErr;
                        }
                        // 发布会话前先交付 WakeLock 与 Boost 所有权，杜绝快速取消时的泄漏空档！
                        next.attachResources(pm, wl, boostGen);
                        activeVscreen.set(next);
                        Thread worker = new Thread(() -> {
                            int rc = 1;
                            try {
                                rc = executeVscreenSession(next, vmode, spec[0], spec[1], spec[2], false, false,
                                        triggerStartMs, true, breenoDelayMs,
                                        tMsg -> logMain("虚拟屏就绪（" + tMsg + "）"), this::logMain,
                                        () -> atomicWriteFile(vdisplayStopFile, ""));
                            } finally {
                                if (!"HANGUP_UNCONFIRMED".equals(next.reason)) activeVscreen.compareAndSet(next, null);
                                if (rc != 0 && !"STOP_REQUESTED".equals(next.reason)
                                        && !"HANDOFF_TO_MAIN_DISPLAY".equals(next.reason)
                                        && !"VOICE_ENDED".equals(next.reason)) {
                                    logMain("虚拟屏异常结束（reason=" + next.reason + "）");
                                }
                            }
                        }, "b2c-vscreen-worker");
                        try {
                            worker.setDaemon(true);
                            worker.setPriority(Thread.MAX_PRIORITY);
                            worker.start();
                            transferredLocks = true;
                        } catch (Throwable startErr) {
                            logMain(new FreshDiag(triggerStartMs).format());
                            activeVscreen.compareAndSet(next, null);
                            next.cleanup(false);
                            transferredLocks = true;
                            throw startErr;
                        }
                        boolean launchFinished = next.launchFinished.await(2500, TimeUnit.MILLISECONDS);
                        if (launchFinished) logMain(triggerLog);
                        if (!launchFinished || !next.launchSucceeded) {
                            next.requestStop();
                            logMain("转发失败 (" + target + ")");
                            return false;
                        }
                        logMain("转发完成 (" + target + ")");
                        return true;
                    }

                    // 切向非虚拟屏目标时先释放已有虚拟屏
                    if ("VDISPLAY_STOP_UNCONFIRMED".equals(stopActiveVscreen())) {
                        logMain("转发失败 (" + target + ")");
                        return false;
                    }
                    if (!awaitHandoff(triggerStartMs + breenoDelayMs, () -> sStopRequested)) return false;
                    if (!forceStopPackageFast(SPEECH_ASSIST_PKG, () -> sStopRequested)) {
                        logMain("转发失败 (" + target + ": 停止小布失败)");
                        return false;
                    }
                    long micReadyAt = nowMillis() + Math.round(cfg.handoffDelay * 1000.0);

                    boolean ok = true;
                    if ("chatgpt_session".equals(target)) {
                        if (!invokeVoiceSessionFast(CHATGPT_PKG, micReadyAt)) {
                            if (sStopRequested || Thread.currentThread().isInterrupted()) return false;
                            ok = startChatGpt(0, VOICE_URL, () -> sStopRequested);
                        }
                    } else if ("gemini_session".equals(target)) {
                        if (!invokeVoiceSessionFast(GOOGLE_ASSIST_PKG, micReadyAt)) {
                            if (sStopRequested || Thread.currentThread().isInterrupted()) return false;
                            ok = startActivityDirect(0, "com.google.android.apps.bard",
                                    "com.google.android.apps.bard.shellapp.BardEntryPointActivity", null)
                                    || execOut(() -> sStopRequested, "cmd", "activity", "start-activity", "-n", GEMINI_ENTRY_COMPONENT).ok();
                        }
                    } else if ("chatgpt_voice".equals(target)) {
                        if ("off".equals(cfg.voiceXhighMode)) {
                            if (!awaitHandoff(micReadyAt, () -> sStopRequested)) return false;
                            ok = startChatGpt(0, VOICE_URL, () -> sStopRequested);
                        } else {
                            final boolean appMode = "app_xhigh".equals(cfg.voiceXhighMode);
                            final AtomicBoolean flowCancel = new AtomicBoolean(false);
                            activeMainFlowCancel.set(flowCancel);
                            Thread worker = new Thread(() -> {
                                int rc = runMainDisplayFlow(appMode, flowCancel::get, false, micReadyAt);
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
                                ctrlShuttingDown = true;
                                String stopResult;
                                synchronized (dispatchLock) {
                                    stopResult = stopActiveVscreen();
                                    if (!cancelMainFlow()) stopResult = "VDISPLAY_STOP_UNCONFIRMED";
                                    if (!"VDISPLAY_STOP_UNCONFIRMED".equals(stopResult) && !PerfController.forceReleaseAll()) {
                                        stopResult = "VDISPLAY_STOP_UNCONFIRMED";
                                    }
                                }
                                if ("VDISPLAY_STOP_UNCONFIRMED".equals(stopResult)) {
                                    ctrlShuttingDown = false;
                                    logMain(stopResult);
                                    pw.println(stopResult);
                                    continue;
                                }
                                try {
                                    sStopRequested = true;
                                    dispatchExecutor.shutdownNow();
                                    Process lp = logcatProcess;
                                    if (lp != null) lp.destroyForcibly();
                                    closeCtrlSocket();
                                    removeOwnedPidFile();
                                    pw.println("SHUTDOWN_OK");
                                } finally {
                                    ctrlShutdownDone.countDown();
                                }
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
                if (buf.size() == maxBytes) throw new IOException("Control command is too long");
                buf.write(b);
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
            lastVoiceTriggerSec = readTriggerTs("voice");
            lastPowerTriggerSec = readTriggerTs("power");

            while (!sStopRequested) {
                readWakeupUidIfNeeded();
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
                            final long eventStartMs = nowMillis();
                            final String matchReason = m.reason;
                            final String matchKind = m.sourceKind;
                            dispatchExecutor.execute(() -> {
                                if (sStopRequested || nowMillis() - eventStartMs > 2500) return;
                                boolean handled = handleTrigger(matchReason, matchKind, null, eventStartMs);
                                if (handled) writeTriggerTs(matchKind, nowSec);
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
            if (ctrlShuttingDown) {
                try { ctrlShutdownDone.await(); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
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
            connected = true;
            os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            BufferedReader br = new BufferedReader(new InputStreamReader(
                    (InputStream) lsCls.getMethod("getInputStream").invoke(sock), StandardCharsets.UTF_8));
            String resp = br.readLine();
            if (resp != null) System.out.println(resp);
            return resp != null && !resp.startsWith("ERR") && !"VDISPLAY_STOP_UNCONFIRMED".equals(resp) ? 0 : 1;
        } catch (Throwable e) {
            return connected ? 1 : 2;
        } finally {
            if (sock != null) {
                try { sock.getClass().getMethod("close").invoke(sock); } catch (Throwable ignored) {}
            }
        }
    }
}
