import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
    private static final int SOURCE_TOUCHSCREEN = 0x00001002;
    private static final int ACTION_DOWN = 0;
    private static final int ACTION_UP = 1;
    private static final int ACTION_CANCEL = 3;
    private static final int TYPE_APPLICATION = 1;
    private static final long HANGUP_BUDGET_MS = 4400;
    private static final long EFFORT_RECOVERY_MS = 1200;
    private static final int INJECT_MODE_WAIT_FOR_FINISH = 2;

    private static final String CHATGPT_PKG = "com.openai.chatgpt";
    private static final String CHATGPT_MAIN_COMPONENT = CHATGPT_PKG + "/.MainActivity";
    private static final String NEW_CHAT_URL = "https://chatgpt.com/";
    private static final String VOICE_URL = "https://chatgpt.com/voice";

    private static final String VOICE_SERVICE = "com.openai.voice.webrtc.VoiceModeForegroundService";
    private static final BooleanSupplier NEVER_STOP = () -> false;

    private static volatile boolean sStopRequested = false;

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
        Box newChatBtn;
        Box effortBtn;
        String effortLevel = "unknown";
        Box sliderBar;
        Box closeBtn;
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
        Method mPerformAction;
        Method mGetChildCount;
        Method mGetChild;
        Method mGetBounds;
        Constructor<?> rectCtor;
        Field fLeft, fTop, fRight, fBottom;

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
            try {
                Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
            } catch (Throwable ignored) {}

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
                for (Object window : wins) {
                    try {
                        Object root = mWinGetRoot.invoke(window);
                        if (chatGptRoot(root)) walkNode(root, snap, labelBoxes, labelLevels, 0);
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
            snap.resolveSliderLabel(labelBoxes, labelLevels);
            return snap;
        }

        void walkNode(Object node, UiSnapshot snap, List<Box> labelBoxes, List<String> labelLevels, int depth) throws Exception {
            if (node == null || depth > 128) return;
            CharSequence pkgCs = (CharSequence) mGetPkg.invoke(node);
            if (pkgCs != null && CHATGPT_PKG.equals(pkgCs.toString())) {
                if ((Boolean) mIsVisibleToUser.invoke(node) && (Boolean) mIsEnabled.invoke(node)) {
                    CharSequence descCs = (CharSequence) mGetDesc.invoke(node);
                    CharSequence txtCs = (CharSequence) mGetText.invoke(node);
                    String desc = descCs == null ? "" : descCs.toString().trim();
                    String txt = txtCs == null ? "" : txtCs.toString().trim();
                    if (!desc.isEmpty() || !txt.isEmpty()) {
                        Box box = readBox(node);
                        if (box.valid()) {
                            String dl = desc.toLowerCase(Locale.ROOT);
                            String tl = txt.toLowerCase(Locale.ROOT);
                            if (dl.startsWith("调整强度") || dl.startsWith("adjust effort") || dl.startsWith("effort")) {
                                snap.effortBtn = box;
                                snap.effortLevel = parseLevel(dl);
                            } else if (dl.equals("开始语音对话") || dl.equals("start voice")
                                    || dl.equals("start voice conversation") || dl.equals("start voice mode")
                                    || dl.equals("voice")) {
                                snap.startBtn = box;
                            } else if (dl.equals("新聊天") || dl.equals("新建聊天") || dl.equals("new chat")) {
                                snap.newChatBtn = box;
                                snap.inExistingChat = true;
                            } else if (dl.startsWith("调整智能级别") || dl.startsWith("adjust intelligence")) {
                                snap.sliderBar = box;
                            } else if (dl.equals("关闭") || dl.equals("close")) {
                                snap.closeBtn = box;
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
            Object r = rectCtor.newInstance();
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
            System.err.println("Usage: VDisplayHelper <app_xhigh|voice_xhigh|vscreen|vscreen_test> [args...]");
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
            int w = args.length > 2 ? Integer.parseInt(args[2]) : 720;
            int h = args.length > 3 ? Integer.parseInt(args[3]) : 1600;
            int dpi = args.length > 4 ? Integer.parseInt(args[4]) : 320;
            String stateDir = "/data/local/tmp/breeno2chatgpt.state/";
            String stateFile = args.length > 5 ? args[5] : stateDir + "vdisplay.state";
            String stopFile = args.length > 6 ? args[6] : stateDir + "vdisplay.stop";
            int rc = runVscreenSession(subMode, w, h, dpi, stateFile, stopFile, testOnly);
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

    private static Object getIDisplayManager() throws Exception {
        Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
        Object dmg = dmgCls.getMethod("getInstance").invoke(null);
        Field f = dmgCls.getDeclaredField("mDm");
        f.setAccessible(true);
        return f.get(dmg);
    }

    private static volatile Object sCachedPm;
    private static volatile Object sCachedWm;

    private static Object getIPowerManager() throws Exception {
        if (sCachedPm != null) return sCachedPm;
        Class<?> smCls = Class.forName("android.os.ServiceManager");
        Object binder = smCls.getMethod("getService", String.class).invoke(null, "power");
        Class<?> stubCls = Class.forName("android.os.IPowerManager$Stub");
        sCachedPm = stubCls.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        return sCachedPm;
    }

    private static Object getIWindowManager() throws Exception {
        if (sCachedWm != null) return sCachedWm;
        Class<?> smCls = Class.forName("android.os.ServiceManager");
        Object binder = smCls.getMethod("getService", String.class).invoke(null, "window");
        Class<?> stubCls = Class.forName("android.view.IWindowManager$Stub");
        sCachedWm = stubCls.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        return sCachedWm;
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
                | FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS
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
            Thread.sleep(45);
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

    private static VoiceService voiceService(BooleanSupplier stopped) {
        return voiceService(stopped, nowMillis() + 1500);
    }

    private static VoiceService voiceService(BooleanSupplier stopped, long deadline) {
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
            Class<?> manager = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object global = manager.getMethod("getInstance").invoke(null);
            Object info = manager.getMethod("getDisplayInfo", int.class).invoke(global, 0);
            // android.view.Display.STATE_ON
            on = info.getClass().getField("state").getInt(info) == 2;
        } catch (Exception ignored) {
            CommandResult display = execOut(stopped, deadline, "dumpsys", "-t", "1", "display");
            on = display.ok() && mainDisplayOn(display.output);
        }
        if (!on || stopped.getAsBoolean() || remainingMillis(deadline) == 0) return false;
        try {
            Object wm = getIWindowManager();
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
        boolean stopped();
        long now();
        void pause(long milliseconds) throws InterruptedException;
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
        public void pause(long ms) throws InterruptedException {
            while (ms > 0 && !stopped()) {
                long step = Math.min(Math.min(200, ms), remainingMillis(deadline));
                if (step == 0) return;
                Thread.sleep(step);
                ms -= step;
            }
        }

        public boolean tap(int x, int y) {
            synchronized (uia) {
                if (stopped()) return false;
                if (display > 0) wakeVirtualDisplay(power, display);
                long tapDeadline = Math.min(deadline, now() + 2500);
                return injectTap(display, x, y, () -> !stopped() && (display > 0
                        || (isMainScreenUnlocked(stop, tapDeadline) && uia.chatGptFocusedOnMain())), tapDeadline);
            }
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
        if (snap.closeBtn != null) return tap(ui, snap.closeBtn);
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
                if (!tap(ui, snap.effortBtn)) break;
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

    private static boolean startChatGpt(int display, String url, BooleanSupplier stopped) {
        if (NEW_CHAT_URL.equals(url)) {
            List<String> direct = new ArrayList<>(java.util.Arrays.asList("cmd", "activity", "start-activity"));
            if (display > 0) {
                direct.add("--display");
                direct.add(Integer.toString(display));
            }
            java.util.Collections.addAll(direct, "-n", CHATGPT_MAIN_COMPONENT);
            CommandResult directResult = execOut(stopped, direct.toArray(new String[0]));
            if (directResult.ok()) return true;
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

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice) throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        ui.pause(80);
        boolean clickedStart = false;
        long retryAt = 0;
        long homeSince = -1;
        int homeFrames = 0;
        while (!ui.stopped() && ui.now() < deadline) {
            UiSnapshot snap = ui.snapshot();
            if (snap.newChatBtn != null || snap.inExistingChat) {
                clickedStart = false;
                homeSince = -1;
                homeFrames = 0;
                if (!snap.inVoice() && ui.now() >= retryAt && tap(ui, snap.newChatBtn)) {
                    retryAt = ui.now() + 600;
                    ui.pause(140);
                    continue;
                }
            } else if (snap.inVoice()) {
                homeSince = -1;
                homeFrames = 0;
                if (clickedStart && snap.hasEffortControls()) return true;
            } else {
                if (snap.startBtn == null) {
                    homeSince = -1;
                    homeFrames = 0;
                } else {
                    if (homeSince < 0) homeSince = ui.now();
                    homeFrames++;
                    if (ui.now() >= retryAt && homeFrames >= 2 && ui.now() - homeSince >= 160) {
                        startingVoice.run();
                        if (tap(ui, snap.startBtn)) {
                            clickedStart = true;
                            homeSince = -1;
                            homeFrames = 0;
                            retryAt = ui.now() + 1400;
                        }
                    }
                }
            }
            ui.pause(80);
        }
        if (!ui.stopped()) log("FRESH_VOICE_UNCONFIRMED: no verified new chat voice UI");
        return false;
    }

    private static int runMainDisplayFlow(boolean appMode) {
        BooleanSupplier stopped = () -> sStopRequested;
        AtomicBoolean cleaned = new AtomicBoolean();
        CountDownLatch finished = new CountDownLatch(1);
        UiaSession[] session = new UiaSession[1];
        Runnable cleanup = () -> {
            synchronized (session) {
                if (cleaned.compareAndSet(false, true) && session[0] != null) session[0].close();
            }
        };
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            try { finished.await(1400, TimeUnit.MILLISECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }, "b2c-main-cleanup"));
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
        final AtomicBoolean cleaned = new AtomicBoolean();
        final CountDownLatch finished = new CountDownLatch(1);
        Object dm, callback, power, wakeLock, reader, imageThread;
        UiaSession uia;
        int display = -1;
        volatile boolean mayOwnVoice;
        volatile String reason = "ERROR";

        VscreenSession(String statePath, String stopPath) throws Exception {
            stateFile = new File(statePath).getAbsoluteFile();
            stopMarker = new File(stopPath);
            pid = (Integer) Class.forName("android.os.Process").getMethod("myPid").invoke(null);
            started = (Long) Class.forName("android.os.SystemClock").getMethod("elapsedRealtime").invoke(null) / 1000;
        }

        boolean stopped() {
            if (sStopRequested) return true;
            try {
                return stopMarker.exists() && new String(Files.readAllBytes(stopMarker.toPath()), StandardCharsets.UTF_8)
                        .trim().equals(Integer.toString(pid));
            } catch (IOException ignored) {
                return false;
            }
        }

        void publish(String state) throws IOException {
            File temporary = new File(stateFile + ".tmp." + pid);
            String contents = "STATE=" + state + "\nPID=" + pid + "\nDISPLAY=" + Math.max(display, 0)
                    + "\nSTARTED=" + started + "\nREASON=" + reason + "\n";
            Files.write(temporary.toPath(), contents.getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }

        synchronized void open(int w, int h, int dpi) throws Exception {
            if (stopped()) return;
            reason = "INITIALIZING";
            // 先接过 CPU PARTIAL_WAKE_LOCK 再发布 STARTING，通知 Shell 可立即停小布且不触发休眠。
            power = getIPowerManager();
            wakeLock = acquirePartialWakeLock(power);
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
        }

        UiaSession openUia() throws Exception {
            if (stopped() || cleaned.get()) throw new InterruptedException("virtual display cancelled");
            UiaSession connected = UiaSession.connect(this::stopped);
            synchronized (this) {
                if (stopped() || cleaned.get()) {
                    connected.close();
                    throw new InterruptedException("virtual display cancelled");
                }
                uia = connected;
                return connected;
            }
        }

        synchronized boolean activate(EffortResult effort) throws IOException {
            if (stopped() || cleaned.get()) return false;
            reason = effort == EffortResult.XHIGH ? "CONNECTED" : "EFFORT_XHIGH_UNCONFIRMED";
            publish("ACTIVE");
            uia.close();
            uia = null;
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
                            wakeVirtualDisplay(power, display);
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
                        // A slow disconnect cannot change a confirmed service result.
                        if (automation[0] != null) automation[0].close();
                    }
                }
            };
            return awaitBounded(task, remainingMillis(deadline), "b2c-hangup");
        }

        synchronized void cleanup(boolean shouldHangup) {
            if (!cleaned.compareAndSet(false, true)) return;
            publishCleanup("STOPPING");
            try {
                if (shouldHangup && display > 0 && mayOwnVoice) reason = hangupReason(reason, hangup());
            } catch (Exception e) {
                reason = "HANGUP_UNCONFIRMED";
                log("HANGUP_ERROR: " + e);
            } finally {
                if (uia != null) uia.close();
                releaseVirtualDisplay(dm, callback);
                closeImageReader(reader);
                if (imageThread != null) {
                    try { imageThread.getClass().getMethod("quitSafely").invoke(imageThread); }
                    catch (Exception e) { log("IMAGE_THREAD_CLOSE_FAILED: " + e); }
                }
                releasePartialWakeLock(power, wakeLock);
                wakeLock = null;
                publishCleanup("ENDED");
                log("RELEASED reason=" + reason);
            }
        }

        private void publishCleanup(String state) {
            try { publish(state); } catch (IOException e) { log("STATE_WRITE_FAILED: " + e); }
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
            if (!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason) && !session.cleaned.get()) session.reason = "SIGNAL";
            session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason));
        }, "b2c-vscreen-cleanup"));

        FutureTask<UiaSession> uiaTask = null;
        try {
            session.open(w, h, dpi);
            if (session.stopped()) return 0;
            int display = session.display;
            // 建屏后立即并行连接 UiAutomation 与放行 PLAY_AUDIO，主线程第一时间拉起 ChatGPT。
            Thread appOpsThread = new Thread(
                    () -> execOut(session::stopped, "cmd", "appops", "set", CHATGPT_PKG, "PLAY_AUDIO", "allow"),
                    "b2c-appops");
            appOpsThread.setDaemon(true);
            appOpsThread.start();
            uiaTask = new FutureTask<>(session::openUia);
            Thread uiaThread = new Thread(uiaTask, "b2c-vscreen-uia-connect");
            uiaThread.setDaemon(true);
            uiaThread.start();
            boolean appMode = !"voice_xhigh".equals(mode);
            // /voice can start the service asynchronously, even during a stop request.
            session.mayOwnVoice = !appMode;
            if (!startChatGpt(display, appMode ? NEW_CHAT_URL : VOICE_URL, session::stopped)) {
                session.reason = "START_FAILED";
                return 1;
            }
            UiaSession automation = uiaTask.get();
            VoiceUi ui = new AndroidVoiceUi(automation, display, session.power, session::stopped);
            if (appMode && !enterFreshChatVoice(ui, 9000, () -> session.mayOwnVoice = true)) {
                session.reason = "FRESH_VOICE_UNCONFIRMED";
                return 1;
            }
            EffortResult effort = ensureVoiceEffortXhigh(ui, 9000);
            log("XHIGH_READY=" + (effort == EffortResult.XHIGH));
            if (effort == EffortResult.UNSAFE) {
                session.reason = "EFFORT_PRO_UNCONFIRMED";
                return 1;
            }
            if (session.stopped()) return 0;
            long connectDeadline = ui.now() + 5000;
            while (!session.stopped() && ui.now() < connectDeadline) {
                if (voiceService(session::stopped, Math.min(connectDeadline, ui.now() + 1500)) == VoiceService.ACTIVE
                        && ui.snapshot().inVoice()) {
                    if (testOnly) {
                        session.reason = "TEST_COMPLETE";
                        return effort == EffortResult.XHIGH ? 0 : 1;
                    }
                    return session.activate(effort) ? keepVscreenAlive(session) : 0;
                }
                ui.pause(120);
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
            if (!session.cleaned.get()) session.reason = exitReason(session.reason, session.stopped(), sStopRequested);
            try {
                session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason));
            } finally {
                session.finished.countDown();
            }
        }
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
}
